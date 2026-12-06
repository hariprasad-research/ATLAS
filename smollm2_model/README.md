# ATLAS Play Asset Delivery Pack (`smollm2_model`)

This module provides **Google Play Asset Delivery (PAD)** `install-time` packaging for the verified ATLAS Core model when building an Android App Bundle (`.aab`).

## Verified Model Identity
- Canonical manifest: `../config/atlas-model-manifest.json`
- Model: `SmolLM2 360M Instruct` (`Q4_K_M`, GGUF v3, `Llama`, context length `8192`)
- Target path inside this module: `smollm2_model/src/main/assets/models/smollm2_360m.gguf`
- Expected size: `270590880` bytes
- Expected SHA-256: `2fa3f013dcdd7b99f9b237717fa0b12d75bbb89984cc1274be1471a465bac9c2`

## Standalone APK vs Play App Bundle Separation
- Standalone APK builds (`assembleDebug`, `assembleRelease`) remain independent and resolve the bundled asset from `app/src/main/assets/models/smollm2_360m.gguf` when placed there locally or in CI.
- Play App Bundle builds can enable this `install-time` asset pack via `-PenablePlayAssetDelivery=true` (`settings.gradle.kts` + `app/build.gradle.kts`), keeping the binary out of Git history (`*.gguf` is gitignored).
