#!/usr/bin/env python3
"""Reproducible build-time / developer provisioning for ATLAS Core SmolLM2 360M.

Reads the canonical pinned identity from config/atlas-model-manifest.json,
verifies immutable commit + Git LFS pointer metadata, fetches or reuses a cached
GGUF binary outside Git history, enforces size + SHA-256 + GGUF v3 checks,
and optionally stages the verified model into local/CI asset directories.
"""

import argparse
import hashlib
import http.client
import json
import os
import re
import shutil
import socket
import struct
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

DEFAULT_CACHE_DIR = os.path.join(os.path.expanduser("~"), ".cache", "atlas", "models")
TRANSIENT_HTTP_CODES = {408, 425, 429, 500, 502, 503, 504}
GGUF_MAGIC = b"GGUF"
GGUF_SCALARS = {
    0: ("B", 1),
    1: ("b", 1),
    2: ("H", 2),
    3: ("h", 2),
    4: ("I", 4),
    5: ("i", 4),
    6: ("f", 4),
    7: ("B", 1),
    10: ("Q", 8),
    11: ("q", 8),
    12: ("d", 8),
}


class ProvisioningError(Exception):
    pass


class TransientDownloadError(Exception):
    pass


class HttpsOnlyRedirectHandler(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        parsed = urllib.parse.urlparse(newurl)
        if parsed.scheme.lower() != "https":
            raise ProvisioningError(f"Rejected non-HTTPS redirect: {newurl}")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def load_manifest(repo_root: str) -> dict:
    manifest_path = os.path.join(repo_root, "config", "atlas-model-manifest.json")
    if not os.path.isfile(manifest_path):
        raise ProvisioningError(f"Missing canonical manifest: {manifest_path}")
    with open(manifest_path, "r", encoding="utf-8") as f:
        return json.load(f)


def compute_sha256(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest().lower()


def verify_gguf_binary(path: str, manifest: dict) -> dict:
    if not os.path.isfile(path):
        raise ProvisioningError(f"Model file not found: {path}")

    expected_size = int(manifest["fileSizeBytes"])
    expected_sha256 = str(manifest["sha256"]).strip().lower()
    expected_gguf_ver = int(manifest["ggufVersion"])
    expected_arch = str(manifest["architecture"]).strip().lower()

    actual_size = os.path.getsize(path)
    if actual_size != expected_size:
        raise ProvisioningError(f"Size mismatch for {path}: got {actual_size}, expected {expected_size}")

    actual_sha = compute_sha256(path)
    if actual_sha != expected_sha256:
        raise ProvisioningError(f"SHA-256 mismatch for {path}: got {actual_sha}, expected {expected_sha256}")

    with open(path, "rb") as f:
        header = f.read(24)
        if len(header) < 24 or header[:4] != GGUF_MAGIC:
            raise ProvisioningError(f"Invalid GGUF magic bytes in {path}")
        (version,) = struct.unpack("<I", header[4:8])
        if version != expected_gguf_ver:
            raise ProvisioningError(f"Unsupported GGUF version {version} (expected {expected_gguf_ver})")
        tensor_count, kv_count = struct.unpack("<QQ", header[8:24])
        if tensor_count <= 0 or kv_count <= 0:
            raise ProvisioningError(f"Invalid GGUF counts: tensors={tensor_count}, kv={kv_count}")

        arch_found = None
        for _ in range(min(kv_count, 512)):
            (klen,) = struct.unpack("<Q", f.read(8))
            key = f.read(klen).decode("utf-8", errors="replace")
            (vtype,) = struct.unpack("<I", f.read(4))
            if vtype in GGUF_SCALARS:
                fmt, sz = GGUF_SCALARS[vtype]
                f.read(sz)
            elif vtype == 8:
                (slen,) = struct.unpack("<Q", f.read(8))
                val = f.read(slen).decode("utf-8", errors="replace")
                if key == "general.architecture":
                    arch_found = val.strip().lower()
                    break
            elif vtype == 9:
                etype, count = struct.unpack("<IQ", f.read(12))
                if etype in GGUF_SCALARS:
                    f.seek(count * GGUF_SCALARS[etype][1], os.SEEK_CUR)
                elif etype == 8:
                    for _ in range(count):
                        (slen,) = struct.unpack("<Q", f.read(8))
                        f.seek(slen, os.SEEK_CUR)
                else:
                    break
            else:
                break

        if arch_found is not None and arch_found != expected_arch:
            raise ProvisioningError(f"Architecture mismatch: got {arch_found!r}, expected {expected_arch!r}")

    return {
        "path": os.path.abspath(path),
        "size": actual_size,
        "sha256": actual_sha,
        "gguf_version": version,
        "tensor_count": tensor_count,
        "kv_count": kv_count,
        "architecture": arch_found or expected_arch,
    }


def verify_git_lfs_pointer(manifest: dict) -> dict:
    repo = str(manifest["sourceRepository"]).strip()
    commit = str(manifest["immutableCommit"]).strip()
    orig_file = str(manifest["originalFilename"]).strip()
    expected_sha = str(manifest["sha256"]).strip().lower()
    expected_size = int(manifest["fileSizeBytes"])

    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        raise ProvisioningError(f"Non-immutable commit ref in manifest: {commit!r}")

    remote_url = f"https://huggingface.co/{repo}.git"
    with tempfile.TemporaryDirectory(prefix="atlas-lfs-pointer-") as tmp_repo:
        env = os.environ.copy()
        env["GIT_LFS_SKIP_SMUDGE"] = "1"
        init = subprocess.run(["git", "init", "-q"], cwd=tmp_repo, env=env, capture_output=True, text=True)
        if init.returncode != 0:
            raise ProvisioningError(f"git init failed: {init.stderr}")
        subprocess.run(["git", "remote", "add", "origin", remote_url], cwd=tmp_repo, env=env, check=True)
        fetch = subprocess.run(
            ["git", "fetch", "--depth", "1", "origin", commit],
            cwd=tmp_repo,
            env=env,
            capture_output=True,
            text=True,
        )
        if fetch.returncode != 0:
            raise ProvisioningError(f"git fetch failed for commit {commit}: {fetch.stderr.strip()}")
        subprocess.run(["git", "checkout", "-q", "FETCH_HEAD"], cwd=tmp_repo, env=env, check=True)

        pointer_path = os.path.join(tmp_repo, orig_file)
        if not os.path.isfile(pointer_path):
            raise ProvisioningError(f"Model file {orig_file} not present at pinned commit {commit}")
        with open(pointer_path, "r", encoding="utf-8") as f:
            pointer_text = f.read(512)

        oid_match = re.search(r"^oid\s+sha256:([0-9a-f]{64})$", pointer_text, re.MULTILINE)
        size_match = re.search(r"^size\s+(\d+)$", pointer_text, re.MULTILINE)
        if not oid_match or not size_match:
            raise ProvisioningError(f"Invalid Git LFS pointer at {commit}:{orig_file}")
        pointer_sha = oid_match.group(1).lower()
        pointer_size = int(size_match.group(1))
        if pointer_sha != expected_sha or pointer_size != expected_size:
            raise ProvisioningError(
                f"Git LFS pointer mismatch: oid={pointer_sha}, size={pointer_size} != expected ({expected_sha}, {expected_size})"
            )

        return {"commit": commit, "oid_sha256": pointer_sha, "size": pointer_size}


def stream_pinned_download(manifest: dict, dest_path: str, max_retries: int = 3) -> None:
    pinned_url = str(manifest["pinnedUrl"]).strip()
    parsed = urllib.parse.urlparse(pinned_url)
    if parsed.scheme.lower() != "https" or parsed.netloc.lower() != "huggingface.co":
        raise ProvisioningError(f"Disallowed pinned URL: {pinned_url}")

    os.makedirs(os.path.dirname(dest_path), exist_ok=True)
    part_path = dest_path + ".part"
    opener = urllib.request.build_opener(HttpsOnlyRedirectHandler())

    for attempt in range(1, max_retries + 1):
        if os.path.exists(part_path):
            os.remove(part_path)
        try:
            req = urllib.request.Request(pinned_url, headers={"User-Agent": "ATLAS-Provisioner/1.0"})
            with opener.open(req, timeout=240) as resp:
                status = getattr(resp, "status", 200)
                if status in TRANSIENT_HTTP_CODES:
                    raise TransientDownloadError(f"HTTP {status}")
                if status != 200:
                    raise ProvisioningError(f"Download failed with HTTP {status}")
                with open(part_path, "wb") as out_f:
                    while True:
                        buf = resp.read(1024 * 1024)
                        if not buf:
                            break
                        out_f.write(buf)
            verify_gguf_binary(part_path, manifest)
            os.replace(part_path, dest_path)
            return
        except urllib.error.HTTPError as exc:
            if exc.code in TRANSIENT_HTTP_CODES and attempt < max_retries:
                time.sleep(attempt * 3)
                continue
            raise ProvisioningError(f"HTTP error {exc.code}: {exc.reason}") from exc
        except (urllib.error.URLError, TimeoutError, socket.timeout, ConnectionError, http.client.HTTPException, TransientDownloadError) as exc:
            if attempt < max_retries:
                time.sleep(attempt * 3)
                continue
            raise ProvisioningError(f"Download failed after {max_retries} attempts: {exc}") from exc
        finally:
            if os.path.exists(part_path):
                os.remove(part_path)


def atomic_stage_verified(src_path: str, dest_path: str, manifest: dict) -> dict:
    if os.path.isfile(dest_path):
        try:
            return verify_gguf_binary(dest_path, manifest)
        except ProvisioningError:
            os.remove(dest_path)

    os.makedirs(os.path.dirname(dest_path), exist_ok=True)
    part_path = dest_path + ".part"
    if os.path.exists(part_path):
        os.remove(part_path)
    try:
        shutil.copyfile(src_path, part_path)
        info = verify_gguf_binary(part_path, manifest)
        os.replace(part_path, dest_path)
        return info
    finally:
        if os.path.exists(part_path):
            os.remove(part_path)


def main() -> int:
    parser = argparse.ArgumentParser(description="Provision and verify ATLAS Core SmolLM2 360M GGUF artifact")
    parser.add_argument("--repo-root", default=os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))
    parser.add_argument("--cache-dir", default=DEFAULT_CACHE_DIR)
    parser.add_argument("--extra-cache-dir", action="append", default=[], help="Optional extra local cache directories to check before network download")
    parser.add_argument("--verify-lfs-pointer", action="store_true", help="Also verify Hugging Face Git LFS pointer at pinned commit")
    parser.add_argument("--verify-only", action="store_true", help="Only verify existing cached artifact; do not download")
    parser.add_argument("--stage-assets", action="store_true", help="Copy verified binary into app/src/main/assets/<assetPath>")
    parser.add_argument("--stage-pad", action="store_true", help="Copy verified binary into <playAssetPackName>/src/main/assets/<assetPath>")
    parser.add_argument("--clean-staged", action="store_true", help="Remove staged binary from app/src/main/assets and PAD pack assets")
    args = parser.parse_args()

    manifest = load_manifest(args.repo_root)
    cached_path = os.path.join(args.cache_dir, manifest["filename"])
    staged_apk_path = os.path.join(args.repo_root, "app", "src", "main", "assets", manifest["assetPath"])
    staged_pad_path = os.path.join(
        args.repo_root, manifest["playAssetPackName"], "src", "main", "assets", manifest["assetPath"]
    )

    if args.clean_staged:
        removed_any = False
        for candidate in (staged_apk_path, staged_pad_path):
            if os.path.exists(candidate):
                os.remove(candidate)
                print(f"Removed staged GGUF asset at {candidate}")
                removed_any = True
        if not removed_any:
            print("No staged GGUF asset present.")
        return 0

    if args.verify_lfs_pointer:
        pointer_info = verify_git_lfs_pointer(manifest)
        print(f"Verified Git LFS pointer @ {pointer_info['commit']}: oid=sha256:{pointer_info['oid_sha256']} ({pointer_info['size']} bytes)")

    requested_stage_path = staged_pad_path if args.stage_pad else (staged_apk_path if args.stage_assets else None)
    if requested_stage_path and os.path.isfile(requested_stage_path):
        try:
            staged_info = verify_gguf_binary(requested_stage_path, manifest)
            print(
                f"Reusing already-staged verified GGUF: {staged_info['path']} "
                f"({staged_info['size']} B, SHA-256={staged_info['sha256']}, GGUFv{staged_info['gguf_version']}, tensors={staged_info['tensor_count']})"
            )
            if not os.path.isfile(cached_path) and not args.verify_only:
                atomic_stage_verified(requested_stage_path, cached_path, manifest)
            return 0
        except ProvisioningError as exc:
            print(f"Existing staged asset invalid ({exc}); removing and re-provisioning...")
            os.remove(requested_stage_path)

    needs_download = True
    if os.path.isfile(cached_path):
        try:
            info = verify_gguf_binary(cached_path, manifest)
            print(f"Reusing verified cached GGUF: {info['path']} ({info['size']} B, GGUFv{info['gguf_version']}, tensors={info['tensor_count']})")
            needs_download = False
        except ProvisioningError as exc:
            if args.verify_only:
                print(f"Cached model failed verification: {exc}", file=sys.stderr)
                return 1
            print(f"Existing cached artifact invalid ({exc}); removing...")
            os.remove(cached_path)

    if needs_download:
        for extra_dir in args.extra_cache_dir:
            if not extra_dir:
                continue
            extra_candidate = os.path.join(extra_dir, manifest["filename"])
            if os.path.isfile(extra_candidate):
                try:
                    verify_gguf_binary(extra_candidate, manifest)
                    if not args.verify_only:
                        atomic_stage_verified(extra_candidate, cached_path, manifest)
                        print(f"Promoted verified cached GGUF from {extra_candidate} -> {cached_path}")
                    needs_download = False
                    break
                except ProvisioningError:
                    continue

    if needs_download:
        if args.verify_only:
            print(f"Cached model not found at {cached_path}", file=sys.stderr)
            return 1
        stream_pinned_download(manifest, cached_path)
        info = verify_gguf_binary(cached_path, manifest)
        print(f"Downloaded and verified GGUF: {info['path']} ({info['size']} B, SHA-256={info['sha256']})")

    if requested_stage_path:
        staged_info = atomic_stage_verified(cached_path, requested_stage_path, manifest)
        print(f"Staged verified asset copy at {staged_info['path']} ({staged_info['size']} B, SHA-256={staged_info['sha256']})")

    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except ProvisioningError as err:
        print(f"ERROR: {err}", file=sys.stderr)
        sys.exit(1)
