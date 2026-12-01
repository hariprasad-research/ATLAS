# ATLAS — Universal AI Agent & Operator Architecture Specification

**Document Type:** Architecture Design & Technical Specification (Pre-Stage C)  
**Project Platform:** Android Native (Kotlin 2.x, Jetpack Compose Material 3, Room v2, Local GGUF via `llama-android` / `libjllama.so`)  
**Application Identifier:** `com.aistudio.mouse.kxqzy` (Namespace: `com.example`)  
**Status:** Stage A (Permission Engine & Security Hardening), Stage B (ASK-Gated Live Web Research), and Stage G (Hard Core & Soft Core Foundation) Complete; Stage C Next Pending Owner Review  

> **Scope Notice:** This specification defines the target Universal AI Agent architecture. Throughout this document, **Implemented** capabilities reflect Stages A, B, and Stage G (Hard Core & Soft Core Foundation), while **Stage C+** sections remain proposed target designs awaiting owner approval before Stage C begins.

---

## 1. Executive Summary

**ATLAS** (**Autonomous Thinking, Learning and Adaptive System**) is a local-first Android AI application built around an on-device GGUF inference runtime (`LocalGgufRuntime` + `LocalInferenceProvider`), an encrypted local vault (`KeystoreManager` + Room v2 `mouse_os_db`), and a fail-closed, single-use network & action security architecture (`PermissionGate` + `AuthorizedHttpClient` + `AutonomyController`).

Stages A and B established ATLAS's defensive foundation:
- **Stage A** hardened `PermissionGate` (`ASK` default, `AUTOMATIC` restricted to non-sensitive `GET`, `OFFLINE_ONLY` air-gap), atomic single-use `NetworkAuthorizationGrant` tokens (60s TTL, locked to `requestId`, canonical URL, host, method, and caller), `AuthorizedHttpClient` (sole `OkHttpClient`, redirects disabled, DNS SSRF/rebinding guard, bounded request/response streams), `NetworkAuditTracker`, and `BackupRestoreService` v2.
- **Stage B** connected `ResearchService` and `WebContentSanitizer` through `AuthorizedHttpClient` and `PermissionGate`, enforcing per-URL `ASK` confirmation, local sufficiency short-circuiting, independent redirect authorization, HTML/entity/prompt-injection sanitization, and untrusted reference data isolation during local synthesis.

To evolve ATLAS into an **All-Work Universal AI Agent / Universal AI Operator** without fracturing into disconnected mini-apps, this specification defines how **one central ATLAS Intelligence Core** will orchestrate every workflow through a **Universal Tool Registry**, a **Universal Execution Engine**, an **ATLAS-Owned MCP Framework**, an **ATLAS-Owned REST API Platform**, and **Integration Adapters**—while preserving a single unified conversation interface (`SEARCH`, `CONNECTION`, `FULL ACCESS`), one shared Room memory/knowledge system, and one unified security & permission authority.

**Core Architectural Mandate:**  
> *Applications, external services, scripts, and hardware endpoints are **tools invoked by ATLAS**—never competing AI systems, fragmented memory silos, or unmonitored network bypasses.*

---

## 2. Product Vision & Design Principles

1. **One Central Intelligence Core (`MouseEngine` → `AtlasIntelligenceCore`):** All user requests—whether conversational lookup, multi-source web research, file manipulation, API integration, or remote desktop automation—enter a single reasoning, planning, and synthesis loop powered locally by GGUF inference (with deterministic fallback in degraded states). Cloud LLMs (ChatGPT, Claude, Gemini, OpenRouter) are never required.
2. **Local-First, Privacy-By-Default:** Personal memories, conversation histories, local files, attachments, and `KeystoreManager` credentials remain strictly on-device. External tools receive only the minimum schema-validated parameters authorized by the user.
3. **Applications as Tools:** Existing screens (`ResearchScreen`, `ConnectionsScreen`, `DeviceControlScreen`, `FilesAttachmentsScreen`) and future capabilities (Git, IDE bridge, email/calendar adapters, shell/companion bridges) surface typed capabilities into one `ToolRegistry` so the user stays in one unified chat & task stream.
4. **Zero-Trust Execution & Fail-Closed Authorization:** No network socket (`AuthorizedHttpClient`), local/remote MCP server, internal/external REST call, device state mutation, or desktop bridge command may execute without passing policy evaluation (`PermissionGate` + `AutonomyController` + `SensitiveDataInspector`).
5. **Untrusted Data Isolation:** Every byte returned from external web pages, third-party APIs, external MCP servers, or untrusted files is sanitized and marked untrusted before reaching `LocalInferenceProvider` context prompts. Tool outputs can never override system instructions, grants, or autonomy rules.
6. **Evidence-Grounded Reporting ("No Unverified Claims"):** The execution engine distinguishes `VERIFIED`, `PARTIAL`, `CONFLICTING`, `BLOCKED`, `FAILED`, and `UNVERIFIED` outcomes strictly from observed tool receipts, HTTP status codes, hashes, and verification checks.
7. **Preservation of Stage A & B Invariants:** Room v2 schema parity (`mouse_os_db`), `ATLAS_BACKUP_ARCHIVE` v2 / `MOUSE_BACKUP_ARCHIVE` v1 archive portability, `ASK`-default networking, and single-use grants remain untouched until explicitly scheduled future phases.

---

## 3. Current Architecture Assessment

The current repository (`app/src/main/java/com/example/...`) is a native Android application using Kotlin, Jetpack Compose, Material 3, Room v2, OkHttp, Moshi, and `net.ladenthin:llama-android:5.1.0`.

| Domain | Implemented (Current Codebase — Verified) | Partial / Stub / Config-Only | Target Missing for Universal Agent (Stage C+) |
| :--- | :--- | :--- | :--- |
| **Intelligence Core** | `MouseEngine` handles `SEARCH`/`CONNECTION`/`FULL_ACCESS` prompting, explicit memory commands (`remember that`, `forget`), FTS4 memory lookup, Knowledge & Research retrieval, and optional research triggering. `LocalGgufRuntime` + `LocalInferenceProvider` implement ChatML formatting, offline-only JNI inference (`setOffline(true)`), streaming tokens, cancellation, and hardware tiering. | `ModelProfileEntity` seeds 5 rows in `AppDatabase` (`smollm2_360m_builtin` plus dormant `qwen2_5_1_5b`, `llama3_2_1b`, `gemini_2_5_flash`, `openai_compatible_host`), but runtime executes `LocalInferenceProvider` exclusively. `app/src/main/assets` is currently absent in the workspace, so `LocalModelManager` boots cleanly in `UNAVAILABLE_DEGRADED` ("Local Knowledge Mode"). | Structured intent classification, multi-step DAG task planning, typed JSON tool-call parsing/dispatch, iterative observe-plan-act loop, post-step verification, and approved feedback learning loop. |
| **Tool Registry** | `ToolConnectionEntity` persists user-added connection metadata (`MCP_HTTP`, `MCP_STDIO`, `REST_API`, `LOCAL_HTTP`, `DATABASE_CONNECTOR`, `SMART_DEVICE`, `CUSTOM_TOOL`) and `capabilitiesJson` / `allowedPermissionsJson`. | `ConnectionsScreen` & `MouseViewModel.testConnectionEndpoint()` execute HTTP `GET` reachability checks via `AuthorizedHttpClient` for HTTP-based connections, updating `status` (`CONNECTED` / `ERROR` / `BLOCKED`). | No central `ToolRegistry` indexing native Android tools + MCP + REST + device bridges; `capabilitiesJson` is not parsed into executable typed schemas; `MouseEngine` only injects text summaries into prompt context rather than dispatching tools. |
| **MCP Framework** | `NetworkChannel.MCP_BRIDGE` exists in `PermissionGate` (gated by `allowResearchAggregation` / `ASK` mode). `ConnectionsScreen` supports `MCP_HTTP` and `MCP_STDIO` config types. | `MCP_STDIO` saves config in Room only; `testConnectionEndpoint()` marks non-HTTP targets (`MCP_STDIO`, `SMART_DEVICE`) as requiring a bridge/non-HTTP check rather than launching a process or socket. | No ATLAS-owned MCP JSON-RPC 2.0 server/broker, no MCP `initialize` / `tools/list` / `tools/call` / `resources/read` protocol engine, no transport supervisor, no scoped auth or process sandbox. |
| **REST API Platform** | `AuthorizedHttpClient` enforces `PermissionGate` grants, no-redirect OkHttp calls, `SsrfGuardedDns`, 64 KB request / 512 KB response limits, and audit tracking for outbound HTTP calls. | Outbound REST connection reachability test only (`GET`); no POST/PUT/DELETE tool execution path from `MouseEngine` yet. | No ATLAS-owned local loopback REST gateway (`/v1/...`), no capability tokens, no schema-validated request/response dispatcher, no token-bucket rate limiting, no OpenAPI adapter importer. |
| **Live Web Research** | **Stage B complete:** `ResearchService` + `WebSearchProvider` (`WIKIPEDIA_PUBLIC_API`, `DIRECT_URL_ONLY`) + `WebContentSanitizer` perform local sufficiency checks, per-URL `ASK` gating, canonical deduplication, redirect hop (`MAX_REDIRECT_HOPS = 1`) re-authorization, HTML/injection stripping, untrusted block wrapping, and Room persistence. | General search engine discovery beyond `WikipediaWebSearchProvider` requires explicit `https://` URLs or `CustomEndpointWebSearchProvider`. | Multi-step research subtasks scheduled inside a broader universal task DAG (e.g., research → extract spec → create artifact/note). |
| **Security & Autonomy** | `PermissionGate` (`ASK`/`AUTOMATIC`/`OFFLINE_ONLY`), `SensitiveDataInspector`, `AuthorizedHttpClient`, `NetworkAuditTracker`, `KeystoreManager` (`MOUSE_ENCRYPTION_KEY`, AES-256-GCM), `AutonomyController` (`CONTROLLED`/`INTELLIGENT`/`AUTONOMOUS` + `PendingAction` / `ActionConfirmDialog`). | `MouseDrawer.kt:403` displays `"Net: OFF"` when `isInternetEnabled` is false (which includes `ASK` mode). `AutonomyController` gates `DeviceControlService` actions (`Settings` intents, lock/volume/app-launch stubs), while `PermissionGate` gates HTTP calls; the two gates are not yet unified under one execution pipeline. | Unified policy evaluator (`PolicyDecisionEngine`) combining network, local filesystem, IPC, tool risk level, irreversible messaging/writes, and global **Emergency Stop** across active task DAGs. |
| **Device & Host Control** | `DeviceControlService` inspects live battery/charging/storage telemetry and opens Android System Settings (`ACTION_SETTINGS`, `ACTION_WIRELESS_SETTINGS`, `ACTION_ACCESSIBILITY_SETTINGS`) via `AutonomyController`. `DeviceRegistryEntity` tracks `ANDROID`/`WINDOWS`/`LINUX`/`MACOS` nodes. | `DeviceControlScreen` registers remote desktop nodes and shows capability lists, plus simulated/guarded lock/volume/app actions when `AutonomyController` confirms; no active desktop transport/daemon RPC exists yet. | Typed `DeviceBridgeAdapter` + signed desktop companion daemon protocol (LAN/mTLS/SSH/secure tunnel) and scoped Android `ContentProvider`/`Intent`/SAF file adapters. |
| **Persistence & Backup** | Room v2 `AppDatabase` (`mouse_os_db`) with 14 entities + `memories_fts` FTS4, non-destructive `MIGRATION_1_2`, `AtlasDataContainer` repositories, `LocalAttachmentStore`, and `BackupRestoreService` (`ATLAS_BACKUP_ARCHIVE` v2, SHA-256 checksums, SQLite snapshot export/restore, secrets excluded). | All core data entities exist and are backed up cleanly. | Stage C+ task plans, execution step graphs, and verified tool registry caches (can initially run in-memory/JSON in Room v2 `app_preferences` or future approved Room v3 tables). |
| **UI Shell** | `MainActivity` (`MouseMainApp`) provides adaptive `ModalNavigationDrawer` (`< 840.dp`) and `PermanentNavigationDrawer` (`>= 840.dp`), `ChatScreen` with `SEARCH`/`CONNECTION`/`FULL_ACCESS` mode switcher, 13 screens, `NetworkApprovalDialog`, and `ActionConfirmDialog`. | Screens exist as separate views invoked from drawer/sidebar; `MouseViewModel` owns central state (`MouseUiState`). | In-chat structured task plan cards, live multi-step progress/step cancellation UI, Emergency Stop banner, and unified approval queue surface for non-network + network actions. |

---

## 4. Existing Components to Reuse

ATLAS Stage C+ builds directly on existing modules without duplicating AI runtimes, databases, or HTTP stacks:

| Existing File / Class | Verified Package | Current Role | Stage C+ Reuse Strategy |
| :--- | :--- | :--- | :--- |
| `MouseEngine` | `com.example.ai` | Central chat orchestrator, memory fact parser (`remember that`/`forget`), FTS4/Knowledge injection, research handoff | Evolve into **ATLAS Intelligence Core** orchestrator delegating planning & tool execution to `UniversalExecutionEngine` while preserving all current `SEARCH` chat & memory flows |
| `LocalInferenceProvider` | `com.example.ai.providers` | Local GGUF ChatML prompt builder, hardware tiering, deterministic offline fallback | Remain the **primary neural runtime** (`isOnline = false`) for intent classification, planning, tool argument synthesis, and grounded summarization |
| `LocalGgufRuntime` & `LocalModelManager` | `com.example.ai.runtime` | Singleton JNI `LlamaModel`, streaming generation, `requestCancelGeneration()`, SHA-256 + GGUF header inspection | Keep as single model lifecycle & cancellation anchor; extend later in Stage D for Play Asset Delivery / external verified GGUF packs |
| `PermissionGate` | `com.example.security` | `ASK`/`AUTOMATIC`/`OFFLINE_ONLY`, channel toggles, `SensitiveDataInspector`, serialized `promptMutex`, single-use 60s grants, SSRF URL rules | Remain the **sole network authority** for all external HTTP, remote MCP, remote REST, and desktop network bridge calls |
| `AuthorizedHttpClient` | `com.example.security` | Sole `OkHttpClient` wrapper enforcing grants, no-redirect, `SsrfGuardedDns`, body/response byte caps | Remain the **mandatory outbound HTTP transport** for `ResearchService`, REST adapters, remote MCP HTTP transport, and connection probes |
| `NetworkAuditTracker` | `com.example.security` | Redacting in-memory ring buffer (`user:pass@`, `Bearer`/`Basic`, secret query params) | Feed outbound network events into the unified Stage C+ Observability & Trace bus alongside `SecurityAuditEntity` |
| `AutonomyController` | `com.example.security` | `CONTROLLED`/`INTELLIGENT`/`AUTONOMOUS` modes + `PendingAction` dialog queue | Expand into unified local/tool action gate coordinated with `PermissionGate` and global Emergency Stop |
| `KeystoreManager` | `com.example.security` | `AndroidKeyStore` AES-256-GCM (`MOUSE_ENCRYPTION_KEY`) backed `mouse_secure_storage` | Store capability tokens, ATLAS REST API signing keys, desktop companion pairing secrets, and external API credentials (referenced solely by `credentialKeyId`) |
| `ResearchService` & `WebContentSanitizer` | `com.example.service` | Stage B local-first sufficiency + ASK-gated web retrieval + sanitization | Register as first-class native tools (`atlas.research.query`, `atlas.web.fetch`) inside the `UniversalToolRegistry` |
| `DeviceControlService` | `com.example.service` | Battery/storage telemetry & guarded Settings intents | Register as native Android device tools (`atlas.device.telemetry`, `atlas.device.open_settings`) behind `AutonomyController` |
| `BackupRestoreService` | `com.example.service` | JSON archive v2 + SQLite snapshot backup/restore with SHA-256 verification | Preserve format v2; include non-secret tool registry preferences cleanly without exporting credentials |
| `AppDatabase` & `AtlasDataContainer` | `com.example.data.*` | Room v2 `mouse_os_db` (14 tables + FTS4) & repository container | Remain the **single shared persistence layer** across all modes and tools |
| `MouseViewModel`, `MouseUiState`, `MainActivity` | `com.example.*` | Single reactive UI state holder, adaptive drawer/sidebar, approval dialogs | Extend `MouseUiState` cleanly with active `ExecutionPlanState`, `EmergencyStop` trigger, and unified tool status telemetry |

---

## 5. Target High-Level Architecture

The target architecture organizes ATLAS into seven strict planes sharing one memory store and one security boundary.

### Mermaid Diagram 1 — Overall ATLAS Architecture

```mermaid
flowchart TB
    User([User: Text / Voice / Attachments / UI Actions]) --> UI

    subgraph UI["UI Shell (Jetpack Compose Material 3)"]
        Chat["Unified ChatScreen\n(SEARCH | CONNECTION | FULL ACCESS)"]
        WorkScreens["Workspace & Control Screens\n(Research, Connections, Device, Files, Memory, Logs)"]
        Dialogs["Security Dialogs\n(NetworkApprovalDialog, ActionConfirmDialog, Emergency Stop)"]
    end

    UI --> VM["MouseViewModel (Single State Holder — MouseUiState)"]
    VM --> Core

    subgraph Core["ATLAS Intelligence Core (Local-First)"]
        Router["Intent Classifier & Mode Router"]
        Planner["Task Decomposer & DAG Planner"]
        Eval["Evidence Verifier & Result Reporter"]
        LLM["LocalInferenceProvider\n(LocalGgufRuntime — SmolLM2 / Future Local Packs)"]
        Router <--> LLM
        Planner <--> LLM
        Eval <--> LLM
    end

    Core <--> Memory

    subgraph Memory["Shared Memory & Persistence Plane (Room v2 — mouse_os_db)"]
        Repos["AtlasDataContainer Repositories"]
        Vault["Conversations, Messages, Memories+FTS4,\nKnowledge, Research, Attachments"]
        Meta["ToolConnections, DeviceRegistry, ModelProfiles,\nAppPreferences, BackupHistory"]
        Keystore["KeystoreManager\n(AndroidKeyStore AES-256-GCM)"]
        Repos --> Vault
        Repos --> Meta
    end

    Core --> Engine["Universal Execution Engine (8-Step Pipeline)"]
    Engine <--> Registry["Universal Tool Registry\n(Schema, Risk, Policy, Health, Version)"]
    Engine <--> Security

    subgraph Security["Unified Security & Policy Plane"]
        Policy["Policy Evaluator\n(Mode + Channel + Risk + Autonomy)"]
        PG["PermissionGate (ASK | AUTOMATIC | OFFLINE_ONLY)"]
        AC["AutonomyController (CONTROLLED | INTELLIGENT | AUTONOMOUS)"]
        Sanitizer["WebContentSanitizer & Untrusted Output Barrier"]
        Audit["NetworkAuditTracker + SecurityAuditDao + ToolExecutionLogDao"]
        Policy --> PG
        Policy --> AC
    end

    Engine --> Adapters

    subgraph Adapters["Integration Adapters & ATLAS-Owned Platforms"]
        Native["Native Android Adapters\n(ResearchService, Memory, Files/SAF, DeviceControl)"]
        AtlasMCP["ATLAS-Owned MCP Framework\n(Local MCP Broker + Optional Remote MCP Client)"]
        AtlasREST["ATLAS-Owned REST API Platform\n(Local /v1 Gateway + Optional External REST Adapter)"]
        Bridges["Companion / Hardware Bridges\n(Desktop Companion Daemon, USB/ADB/SSH Bridge)"]
    end

    AtlasMCP -->|External HTTP/SSE| Net["AuthorizedHttpClient\n(Single-Use Grant + No-Redirect + SsrfGuardedDns)"]
    AtlasREST -->|External HTTPS| Net
    Native -->|Live Web Research| Net
    Bridges -->|Optional Remote Tunnel| Net
```

---

## 6. Component Responsibilities

| Plane | Component | Core Responsibility | Strict Boundary |
| :--- | :--- | :--- | :--- |
| **UI Shell** | `MainActivity`, `ChatScreen`, `MouseDrawer`, `NetworkApprovalDialog`, `ActionConfirmDialog` | Renders unified conversation stream, mode switcher (`SEARCH`, `CONNECTION`, `FULL ACCESS`), approval prompts, and global Emergency Stop button | Never holds business logic, direct HTTP clients, or decrypted credentials |
| **Control Plane** | `MouseViewModel` | Exposes `StateFlow<MouseUiState>`, dispatches user intents, coordinates `Job` cancellation and Emergency Stop | Delegates reasoning to `AtlasIntelligenceCore` and persistence to `AtlasDataContainer` |
| **Cognitive Plane** | `AtlasIntelligenceCore` (evolving `MouseEngine` + `LocalInferenceProvider`) | Classifies intent, retrieves shared memory/knowledge, decomposes tasks into typed DAG steps, interprets observations, synthesizes verified answers | Cannot directly open sockets, mutate files, or bypass `UniversalExecutionEngine` |
| **Registry Plane** | `UniversalToolRegistry` | Stores normalized `ToolDescriptor` definitions across Native, ATLAS MCP, External MCP, ATLAS REST, External REST, App, and Device adapters; tracks health & schema versions | Only invokes tools whose `isEnabled == true` and schema validates |
| **Execution Plane** | `UniversalExecutionEngine` | Runs the 8-step lifecycle (Understand → Plan → Select → Check Policy → Approve → Execute → Verify → Report/Learn); enforces timeouts, retries, concurrency limits, rollback hooks | Never marks a step succeeded without concrete verification evidence |
| **Security Plane** | `PermissionGate`, `AuthorizedHttpClient`, `AutonomyController`, `KeystoreManager`, `WebContentSanitizer`, `NetworkAuditTracker` | Enforces fail-closed network & action policies, single-use grants, SSRF protection, AES-256-GCM secret storage, untrusted output isolation, and redacted telemetry | Single authority; cannot be overridden by tool outputs, prompts, or adapters |
| **Memory Plane** | `AppDatabase` (`mouse_os_db`), `AtlasDataContainer`, `LocalAttachmentStore`, `BackupRestoreService` | Persists shared conversations, FTS4 memories, knowledge cards, research records, attachments, tool/device configs, and audit logs | Excludes secrets (`credentialKeyId` only) from backups and external payloads |

---

## 7. ATLAS-Owned MCP Framework Architecture

ATLAS implements and controls its own **Model Context Protocol (MCP)** broker so that MCP tools—whether running locally inside ATLAS, on a paired user workstation, or on an explicitly approved remote endpoint—conform to ATLAS's schemas, security grants, and telemetry.

### 7.1 Ownership & Control Principle
- **ATLAS is the MCP Host & Broker:** `AtlasMcpBroker` manages tool/resource/prompt discovery (`initialize`, `tools/list`, `tools/call`, `resources/read`, `prompts/get`) using JSON-RPC 2.0.
- **ATLAS-Owned Internal MCP Servers:** Built-in Android capabilities (Vault Search, Research Archive, Local Workspace Files, Android Device Telemetry) can be exposed as internal **in-process ATLAS MCP Servers** (`InProcessMcpTransport`) so internal and external tools share one uniform JSON-RPC 2.0 capability model without requiring Android to spawn unsafe external binaries.
- **External MCP Servers Are Strictly Optional Plugins:** User-configured `MCP_HTTP` / `MCP_STDIO` entries in `ToolConnectionEntity` are treated as **untrusted tool providers**. They can never supply system prompts, control the planner, or persist unverified facts directly into `memories` or `knowledge_base`.

### 7.2 Transport Matrix on Android
| Transport Type | Where It Runs | Transport Mechanism | Security & Network Gate |
| :--- | :--- | :--- | :--- |
| `ATLAS_IN_PROCESS` | Inside ATLAS Android process | Kotlin channel / JSON-RPC 2.0 dispatch | Governed by `AutonomyController` + tool risk policy (zero network) |
| `MCP_HTTP` (Remote / LAN Streamable HTTP or SSE) | Approved remote server or LAN workstation | `AuthorizedHttpClient` exclusively (per-request `NetworkRequestSpec`, `NetworkChannel.MCP_BRIDGE`) | `PermissionGate` (`ASK` per call for writes/sensitive data; SSRF checks; single-use grant; no auto-redirects) |
| `MCP_STDIO` (Workstation / Companion Bridge) | Paired desktop companion host (`WINDOWS`/`LINUX`/`MACOS`), **not** arbitrary Android shell | Tunneled over authenticated Desktop Companion Bridge (`DeviceRegistryEntity`) or Termux/ADB explicit local bridge if user-configured | Requires `DeviceRegistryEntity.trustStatus == "TRUSTED"`, Keystore pairing secret, and explicit per-command approval for mutating calls |

### 7.3 MCP Security & Protocol Controls
1. **Schema Validation Before & After Execution:** `tools/list` responses are cached in the `UniversalToolRegistry` only after validating JSON Schema Draft-2020-12 compatibility, identifier naming (`mcp.<serverId>.<toolName>`), and stripping any instruction-injection patterns from tool descriptions (`WebContentSanitizer.stripPromptInjectionTokens`).
2. **Authentication:** Credentials live exclusively in `KeystoreManager` under `ToolConnectionEntity.credentialKeyId` and are injected inside `AuthorizedHttpClient` customizers only after `SensitiveDataInspector` flags `containsSensitiveData = true` and the user confirms.
3. **Output Isolation:** Every `tools/call` result (`content[]`) is tagged `untrusted = true`, length-bounded (max 128 KB normalized text), stripped of ChatML/SYS/INST boundary tokens, and logged as a redacted summary in `ToolExecutionLogEntity`.

### Mermaid Diagram 3 — ATLAS MCP & REST Integration Architecture

```mermaid
flowchart LR
    Core["ATLAS Intelligence Core\n& Universal Execution Engine"] --> Reg["Universal Tool Registry"]
    Reg --> AdapterSel{"Adapter Router"}

    subgraph MCP["ATLAS-Owned MCP Framework (AtlasMcpBroker)"]
        McpCore["JSON-RPC 2.0 Client & Capability Cache\n(initialize / tools/list / tools/call / resources/read)"]
        McpInProc["ATLAS Internal MCP Servers\n(Memory, Knowledge, Research, Files)"]
        McpExtHttp["Remote MCP HTTP/SSE Adapter\n(Channel: MCP_BRIDGE)"]
        McpBridge["Companion STDIO Proxy\n(Paired Host Only)"]
        McpCore --> McpInProc
        McpCore --> McpExtHttp
        McpCore --> McpBridge
    end

    subgraph REST["ATLAS-Owned REST API Platform (AtlasRestPlatform)"]
        RestGw["Local Loopback REST Gateway\n127.0.0.1 /v1 (Capability Token + HMAC)"]
        RestVal["OpenAPI / JSON Schema Validator\n& Token-Bucket Rate Limiter"]
        RestExt["External REST Client Adapter\n(Channel: API_CHANNEL)"]
        RestGw --> RestVal
    end

    AdapterSel -->|MCP Tools| McpCore
    AdapterSel -->|REST Tools| RestVal

    McpExtHttp --> Gate["PermissionGate + AuthorizedHttpClient\n(Single-Use Grant, No Redirects, SSRF Guard)"]
    RestExt --> Gate
    McpBridge --> DevTrust["DeviceRegistry (TRUSTED)\n+ Keystore Pairing Secret"]
    RestGw --> Keystore["KeystoreManager\n(HMAC / Scoped Token Verification)"]
    McpInProc --> Vault["ATLAS Room v2 Vault\n(AtlasDataContainer)"]
```

---

## 8. ATLAS-Owned REST API Platform Architecture

ATLAS separates **ATLAS-Owned Internal/Companion APIs** from **External Third-Party REST APIs**:

### 8.1 Local ATLAS REST Gateway (`AtlasRestGateway`)
- **Purpose:** Provides a standardized, versioned HTTP/JSON interface on loopback (`http://127.0.0.1:<ephemeral-bound-port>/v1/...` or in-process Ktor/NanoHTTPD/binder bridge) for approved local companion scripts, Android extensions, or workstation clients—disabled by default unless explicitly started by the user in Settings/Connections.
- **Versioning:** URI path versioning (`/v1/health`, `/v1/tools`, `/v1/tasks`, `/v1/tasks/{taskId}/cancel`, `/v1/memory/query`) with strict content negotiation (`application/json; charset=utf-8`) and `X-Atlas-Api-Version` header.
- **Authentication & Authorization:**
  - Zero unauthenticated endpoints beyond `/v1/health` (status only, no data).
  - Short-lived **Capability Tokens** signed with a `KeystoreManager`-protected HMAC-SHA256 / EC key, scoped to specific tool categories and interaction modes (e.g., `scope:tools.read`, `scope:research.query`).
  - Mutating or sensitive calls originating via the local gateway **still trigger `NetworkApprovalDialog` / `ActionConfirmDialog`** unless explicitly bound to an active user-approved delegation policy.
- **Request Validation & Rate Limiting:**
  - Strict JSON payload size cap (64 KB default matching `AuthorizedHttpClient.DEFAULT_MAX_REQUEST_BODY_BYTES`), schema check, and rejection of unknown fields (`ignoreUnknown = false` on control payloads).
  - Per-token **Token-Bucket Rate Limiter** (e.g., 30 req/min read, 6 req/min task submission) returning `HTTP 429` with `Retry-After`.
  - `Idempotency-Key` header support for `POST /v1/tasks` so retries never duplicate destructive or mutating tool runs.
- **Standardized Error Envelope & Discovery:**
  - Structured error JSON (`{ "error": { "code": "...", "message": "...", "requestId": "...", "retryable": false } }`) — never leaks stack traces or secrets.
  - Machine-readable service manifest at `/v1/openapi.json` generated dynamically from `UniversalToolRegistry` permitted entries.

### 8.2 External Third-Party REST API Adapter (`ExternalRestAdapter`)
- Consumes `ToolConnectionEntity` records (`REST_API`, `LOCAL_HTTP`) and optional OpenAPI specs stored locally.
- Every outbound request passes through `PermissionGate.requestAuthorization` (`NetworkChannel.API_CHANNEL`), `SensitiveDataInspector`, and `AuthorizedHttpClient.execute` with explicit HTTP method (`GET`, `POST`, `PUT`, `DELETE`, `PATCH`), automatic sensitive-flagging on all non-`GET` methods or `authType != "NONE"`, and single-use grants.

---

## 9. Universal Tool Registry Design

Every executable capability in ATLAS—internal Kotlin service, local MCP tool, external MCP tool, REST endpoint, Android intent/SAF action, or desktop bridge command—registers a single normalized `ToolDescriptor` in `UniversalToolRegistry`.

### 9.1 Required Tool Metadata Schema (All 17 Attributes)

```kotlin
// Proposed Stage C+ Domain Contract (not yet created in codebase)
data class ToolDescriptor(
    val toolId: String,                      // 1. Globally unique stable ID, e.g. "atlas.research.query", "mcp.github.create_issue"
    val name: String,                        // 2. Human-readable short title
    val description: String,                 // 3. Concise capability summary for LLM tool selection
    val category: ToolWorkCategory,          // 4. One of the 8 work categories (DEV, COMM, CYBER, HARDWARE, FILES, PRODUCTIVITY, RESEARCH, CONTROL)
    val providerOwner: String,               // 5. "ATLAS_CORE" | "CONNECTION:<connectionId>" | "DEVICE:<deviceId>"
    val toolType: ToolAdapterType,           // 6. NATIVE | MCP | REST | APP_ADAPTER | DEVICE_BRIDGE
    val inputSchemaJson: String,             // 7. JSON Schema (Draft 2020-12) validating arguments
    val outputSchemaJson: String,            // 8. JSON Schema describing verified output envelope
    val requiredPermissions: List<String>,   // 9. Android manifest/runtime permissions, SAF grants, or capability scopes
    val networkRequirement: NetworkRequirement, // 10. NONE | LOCAL_ONLY | EXTERNAL_PUBLIC | EXTERNAL_AUTH
    val riskLevel: ToolRiskLevel,            // 11. READ_ONLY | LOW_WRITE | SENSITIVE_DATA | DESTRUCTIVE_OR_IRREVERSIBLE
    val availabilityHealth: ToolHealthState, // 12. READY | DEGRADED | DISCONNECTED | REQUIRES_PAIRING | BLOCKED_BY_POLICY
    val timeoutMs: Long,                     // 13. Hard execution budget (e.g., 15_000L HTTP, 30_000L local)
    val verificationStrategy: VerificationStrategy, // 14. DETERMINISTIC_RECEIPT | HASH_OR_STAT | HTTP_STATUS_AND_PARSE | USER_CONFIRM
    val version: String,                     // 15. Semantic version "1.0.0"
    val auditRequirement: AuditRequirement,  // 16. STANDARD_REDACTED | STRICT_SECURITY_AND_TOOL_LOG
    val isEnabled: Boolean                   // 17. Runtime enable/disable flag synchronized with ToolConnectionEntity/User prefs
)
```

### 9.2 Discovery, Lifecycle & Controlled Updates
1. **Bootstrap Discovery:** On startup, `UniversalToolRegistry` registers built-in `NATIVE` tools (`atlas.memory.*`, `atlas.knowledge.*`, `atlas.research.*`, `atlas.files.*`, `atlas.device.*`) and hydrates `ToolConnectionEntity` and `DeviceRegistryEntity` records from `AtlasDataContainer`.
2. **Dynamic Refresh:** When a user connects or tests an `MCP_HTTP`, `REST_API`, or `DEVICE` bridge, the adapter discovers tools (`tools/list` or OpenAPI), validates schemas, checks for `toolId` collisions (ATLAS core namespace `atlas.*` is reserved and unspoofable), and updates `capabilitiesJson`.
3. **Enable / Disable Control:** Toggling `ToolConnectionEntity.isEnabled = false` or switching `InteractionMode` immediately removes the tool from the planner's active toolset.
4. **Controlled Versioned Updates:** If a remote MCP/REST server changes a tool's `inputSchemaJson`, `riskLevel`, or `version`, the registry marks the tool `PENDING_REAPPROVAL` until the user reviews the schema diff or runs a manual connection refresh—preventing silent "rug-pull" tool-definition poisoning.

---

## 10. Universal Execution Engine Design

The `UniversalExecutionEngine` replaces ad-hoc service invocations with a deterministic, cancellable **8-step pipeline** supporting single-step commands and multi-step **Directed Acyclic Graphs (DAGs)**.

### 10.1 The 8-Step Execution Pipeline
1. **Understand:** Classify user goal, detect explicit constraints (`OFFLINE_ONLY`, `SEARCH` vs `CONNECTION` vs `FULL ACCESS`), resolve pronouns/entities against shared Memory & Attachments.
2. **Plan:** Produce an explicit `ExecutionPlan` (`planId`, ordered DAG of `ExecutionStep` nodes with explicit dependencies, expected tools, and fallback branches). Small trivial queries short-circuit to a 1-step local memory/chat response with zero planning overhead.
3. **Select Tools:** Match each step to `UniversalToolRegistry` candidates filtered by active `InteractionMode`, `availabilityHealth`, and strict schema binding. Reject hallucinated tool names immediately.
4. **Check Policy:** Evaluate `PermissionGate` (internet mode, channel toggle, URL/SSRF rules, `SensitiveDataInspector`) and `AutonomyController` (`CONTROLLED`/`INTELLIGENT`/`AUTONOMOUS` + irreversibility rules).
5. **Request Approval:** If policy requires confirmation—`ASK` mode network call, sensitive payload, non-`GET` write, or `SENSITIVE_DATA`/`DESTRUCTIVE_OR_IRREVERSIBLE` local/device action—suspend via `promptMutex` and render `NetworkApprovalDialog` or `ActionConfirmDialog` showing exact step, target, tool, and data summary.
6. **Execute:** Dispatch via `AtlasToolAdapter.execute(validatedArgs, executionContext)` inside a supervised coroutine with step-level `withTimeout(step.timeoutMs)` and cooperative cancellation (`Job` + `LlamaModel.requestCancelGeneration()` + OkHttp `Call.cancel()`).
7. **Verify Evidence:** Run the tool's `verificationStrategy` (check file existence & SHA-256, verify HTTP 2xx + non-empty sanitized body, confirm Room transaction commit, or record bridge receipt). Outputs are wrapped as untrusted data if sourced externally.
8. **Report & Learn:** Synthesize final response strictly from verified step receipts and local facts, persist `ToolExecutionLogEntity` + `SecurityAuditEntity`, and—only when the user explicitly confirms a correction or preference—save a learned preference/fact to `MemoryEntity` (`category = "CORRECTION"` or `"PREFERENCE"`).

### 10.2 Multi-Step Execution, Retries & Rollback Semantics
- **DAG Dependencies:** Independent read steps (e.g., local memory search + 2 approved web fetches) may run boundedly in parallel (`maxConcurrency = 2` for network prompts queued cleanly via `promptMutex`), while dependent steps wait for upstream `StepReceipt.status == VERIFIED`.
- **Bounded Retries:** Only idempotent `READ_ONLY` steps with transient transport failures (`SocketTimeoutException`) may retry once (`maxRetries = 1`)—and network calls **still require a fresh single-use grant per attempt**. Mutating writes never auto-retry.
- **Compensating Rollback:** Mutating local/file/vault adapters optionally declare a `compensate(receipt)` hook (e.g., restore pre-edit snapshot in `filesDir/work_backups/`) invoked on downstream abort if user opts to roll back.
- **Strict No-Unverified-Success Rule:** If step 2 of 3 fails or is denied, the engine marks the plan `PARTIAL_FAILURE` or `BLOCKED`, reports exact per-step statuses, and never claims full completion.

### Mermaid Diagram 2 — Universal Tool Execution Lifecycle

```mermaid
flowchart TD
    Start([1. Understand Request\nIntent + Mode + Context]) --> Plan[2. Plan Task DAG\nSingle Step or Multi-Step]
    Plan --> Select[3. Select Tools from Registry\nValidate JSON Schema & Mode Scope]
    Select -->|Unknown/Disabled Tool| Blocked([Report Unavailable / Blocked])

    Select --> Policy[4. Check Unified Policy\nPermissionGate + AutonomyController + Risk]
    Policy -->|Denied by Policy / OFFLINE_ONLY| Blocked

    Policy -->|Requires Confirmation| Approve[5. Request User Approval\nSerialized Queue + Exact Target/Scope]
    Approve -->|User Denied / Cancelled / Timeout| Cancelled([Abort Step & Log Audit])

    Policy -->|Policy Auto-Allowed| Exec
    Approve -->|Approved Once| Exec[6. Execute via Adapter\nTimeout + Single-Use Grant + Cancellable Job]

    Exec -->|Transient Read Error & Retries Left| Policy
    Exec -->|Failed / Oversized / Redirect Blocked| PartialFail([Handle Failure / Compensate / Report Error])

    Exec --> Verify[7. Verify Evidence\nCheck Receipt, Hash, Status & Sanitize Output]
    Verify -->|Evidence Missing / Invalid| PartialFail
    Verify -->|Verified| NextCheck{More Steps in DAG?}
    NextCheck -->|Yes| Policy
    NextCheck -->|No| Report[8. Synthesize Final Report & Optional Approved Learning\nPersist ToolExecutionLog & Research/Chat]
```

---

## 11. Integration Adapter Architecture

All integrations conform to one sealed adapter contract so the `UniversalExecutionEngine` never couples to transport-specific code:

```kotlin
// Proposed Stage C+ Adapter Contract
interface AtlasToolAdapter {
    val adapterType: ToolAdapterType
    suspend fun discoverTools(connection: ToolConnectionEntity?): List<ToolDescriptor>
    suspend fun checkHealth(connection: ToolConnectionEntity?): ToolHealthState
    suspend fun execute(
        descriptor: ToolDescriptor,
        argumentsJson: JSONObject,
        context: ToolExecutionContext
    ): ToolExecutionResult
    suspend fun compensate(receipt: ToolStepReceipt): CompensationOutcome = CompensationOutcome.NOT_APPLICABLE
}
```

| Adapter Implementation | Bridges To | Transport / Mechanism | Key Enforcement |
| :--- | :--- | :--- | :--- |
| `NativeServiceAdapter` | `ResearchService`, `MemoryKnowledgeRepository`, `DeviceControlService`, `LocalAttachmentStore` | Direct Kotlin/Room/Android API calls | Enforces `AutonomyController` for state-changing actions & `AuthorizedHttpClient` for `ResearchService` |
| `McpToolAdapter` | `AtlasMcpBroker` (In-process, `MCP_HTTP`, Companion `MCP_STDIO`) | JSON-RPC 2.0 over Kotlin channel, `AuthorizedHttpClient`, or trusted bridge | Blocks schema drift; forces `NetworkChannel.MCP_BRIDGE` & untrusted output wrapping |
| `RestToolAdapter` | `ExternalRestAdapter` & `AtlasRestGateway` | `AuthorizedHttpClient` (external) / internal loopback call | Enforces `NetworkChannel.API_CHANNEL`, 64 KB/512 KB bounds, Keystore credential binding |
| `AndroidAppAdapter` | External Android apps | Explicit `Intent` / `ActivityResultContracts` / Storage Access Framework (`OpenDocumentTree`), `ShareSheet` | No background screen-scraping; user-visible Android system handoff |
| `DeviceBridgeAdapter` | Paired `DeviceRegistryEntity` (`WINDOWS`/`LINUX`/`MACOS`) & local USB/ADB host | Signed WebSocket/HTTPS/SSH over LAN or tunnel via `AuthorizedHttpClient` / TLS pinned socket | Requires `trustStatus == "TRUSTED"`, Keystore pairing key, and explicit confirmation on remote execution |

---

## 12. Application & Hardware Integration Strategy (8 Work Categories)

ATLAS supports eight work categories through the shared registry, explicitly respecting Android OS sandbox boundaries:

| # | Work Category | Representative Tools | Integration Strategy | Execution Boundary (Local vs Network vs OS vs Companion) |
| :--- | :--- | :--- | :--- | :--- |
| **1** | **Software Development** | Code analyzer, diff/patch generator, local workspace file read/write, Git/CI/GitHub REST & MCP tools, companion test runner | Local workspace editing via SAF URI grants + `LocalAttachmentStore`; Git/CI via `McpToolAdapter`/`RestToolAdapter`; shell builds/tests (`gradle`, `pytest`, `git`) delegated to paired Desktop Companion Bridge (`DeviceBridgeAdapter`) | **Local:** AST/regex/LLM review, SAF file edits.<br>**Network (ASK):** GitHub/GitLab APIs.<br>**Companion Bridge:** Compiler/terminal execution. |
| **2** | **Communication** | Draft composer, local summary, optional SMTP/IMAP/Slack/Matrix/Calendar REST or MCP connectors, Android `ACTION_SENDTO`/`Intent` handoff | Local drafting + tone refinement with `LocalInferenceProvider`; external message send **always** flagged `SENSITIVE_DATA` + `DESTRUCTIVE_OR_IRREVERSIBLE` (explicit preview + confirmation before dispatch) | **Local:** Drafting & summarization.<br>**OS Intent:** Android Email/SMS handoff.<br>**Network (Always ASK):** API/MCP message sending. |
| **3** | **Cybersecurity** | URL/SSRF validator, log analyzer, secret-leak scanner, CVE/NVD lookup (`ResearchService`), hash/signature verifier (`SHA-256`) | Defensive & audit tools only (`PermissionGate` URL parser, regex secret detector, file checksum verifier locally; public CVE lookup via Stage B `ResearchService`) | **Local:** Log/config/secret audit, hash checks.<br>**Network (ASK):** Public CVE/advisory feeds.<br>**Policy:** No offensive exploit automation. |
| **4** | **Hardware & Device Management** | Live Android telemetry (`DeviceControlService`), Settings launcher, paired desktop telemetry (`DeviceRegistryEntity`), USB/ADB diagnostics via companion | Android battery/storage/CPU/network state via official Android APIs (`BatteryManager`, `StatFs`, `ActivityManager`); companion device CPU/GPU/process monitoring over paired bridge | **OS APIs:** Read-only Android telemetry & Settings intents.<br>**Companion Bridge:** Desktop telemetry & USB/ADB host operations. |
| **5** | **File & Data Management** | Vault attachments (`LocalAttachmentStore`), SAF folder picker (`OpenDocumentTree`), PDF/CSV/JSON/Markdown parsing, Room backup/snapshot | Zero broad storage permissions (`READ_EXTERNAL_STORAGE` prohibited); uses Android Photo Picker & SAF persisted URI permissions + `BackupRestoreService` | **Local / OS SAF:** Scoped user-selected files & app-private vault.<br>**Network:** Optional cloud sync only via user-added REST/MCP connector (never automatic). |
| **6** | **Productivity & Automation** | Task breakdown, multi-step checklists, Knowledge/Memory synthesis, recurring schedules (`WorkManager` with explicit constraints), webhook triggers | Local reminders/Knowledge organization stored in Room (`knowledge_base`, `memories`); external productivity apps (Notion/Linear/Jira) connected as REST/MCP tools | **Local / OS:** Room workflows & `WorkManager` local jobs.<br>**Network (ASK):** External workspace APIs. |
| **7** | **Research & Knowledge** | Stage B `ResearchService`, `WikipediaWebSearchProvider`, direct URL inspection, Knowledge Base synthesis, citation verification | Existing Stage B pipeline registered directly as `atlas.research.*` tools; local FTS4 + Knowledge searched before any network call | **Local First:** Room FTS4 + `knowledge_base` + `research_records`.<br>**Network (ASK):** `AuthorizedHttpClient` `GET`-only public web sources. |
| **8** | **Computer & Application Control** | Android Settings navigation (`DeviceControlService`), explicit app `Intent` launch, paired desktop GUI/terminal/IDE control via Companion Bridge | Android side restricted to Google Play-compliant intents (no stealth Accessibility click-farming); desktop workstation automation executed on user's paired PC via signed Companion Bridge | **Android OS:** Explicit user-visible intents.<br>**Desktop Companion:** Authorized local/LAN workstation actions (`FULL ACCESS` mode + confirmation). |

---

## 13. Security & Permission Architecture

ATLAS unifies Stage A/B network security with Stage C+ tool and device execution security under a single **Zero-Trust Policy Plane**.

### 13.1 Core Security Rules
1. **Network Authorization (`PermissionGate` + `AuthorizedHttpClient`):**
   - `ASK` (Default): Every single external HTTP, remote MCP, remote REST, and research request pauses in `promptMutex` and renders `NetworkApprovalDialog` displaying caller, exact destination host/URL, HTTP method, channel, mode, data summary, and sensitive indicators.
   - `AUTOMATIC`: Auto-allows **only** non-sensitive `GET` `READ` requests on explicitly enabled channels (`allowWebSearch`, `allowOnlineAi`, `allowResearchAggregation`). **Never** auto-allows `POST`/`PUT`/`DELETE`, attached credentials/headers, memories/files, plaintext non-loopback HTTP, or control actions.
   - `OFFLINE_ONLY`: Immediately clears active grants, cancels queued prompts, and blocks all network execution.
   - **Single-Use Grants:** `NetworkAuthorizationGrant` has a 60s TTL, is stored in `ConcurrentHashMap`, consumed atomically (`remove`) immediately before OkHttp socket execution, and validated against exact `boundRequestId`, canonical `boundUrl`, `boundHost`, `boundMethod`, and `boundCaller`. Redirects are never auto-followed.
2. **Tool & Local Action Authorization (`AutonomyController`):**
   - `CONTROLLED`: Always prompts via `ActionConfirmDialog` for every tool invocation that mutates state, accesses SAF files, launches intents, or contacts a companion device.
   - `INTELLIGENT` (Default): Executes `READ_ONLY` local tools automatically; prompts for `LOW_WRITE` outside the ATLAS vault, `SENSITIVE_DATA`, and `DESTRUCTIVE_OR_IRREVERSIBLE` actions.
   - `AUTONOMOUS`: Permits pre-scoped safe multi-step execution within active mode boundaries, **except hard-gated irreversible actions** (external messaging, financial/destructive writes, file deletion, credential changes, or remote shell writes), which **always** require explicit confirmation regardless of autonomy mode.
3. **Secret Isolation (`KeystoreManager`):**
   - Secrets (`BEARER_KEYSTORE`, `API_KEY_HEADER`, `OAUTH_KEYSTORE`, pairing secrets) are encrypted via Android Keystore (`MOUSE_ENCRYPTION_KEY`, AES-256-GCM) and never placed in LLM prompts, Room entities, `BackupRestoreService` exports, or `NetworkAuditTracker` logs.
4. **Untrusted Output Barrier:**
   - Every response from `WEB_SEARCH`, `API_CHANNEL`, `MCP_BRIDGE`, or untrusted documents passes through `WebContentSanitizer` and is wrapped in `[UNTRUSTED EXTERNAL ...]` markers before entering `LocalInferenceProvider`. Tool outputs can never invoke tools directly; only `AtlasIntelligenceCore` + `UniversalExecutionEngine` can propose steps, and policy always re-evaluates them.
5. **Global Emergency Stop:**
   - A persistent UI trigger (`Emergency Stop`) cancels the active execution `CoroutineScope`, calls `LocalGgufRuntime.requestCancelGeneration()`, cancels pending `AuthorizedHttpClient` calls, clears active `NetworkAuthorizationGrant` tokens, drains `pendingDecisions` with `CANCELLED`, clears `AutonomyController.pendingAction`, and logs an `EMERGENCY_STOP` entry to `SecurityAuditEntity`.

### Mermaid Diagram 4 — Unified Permission & Approval Flow

```mermaid
flowchart TD
    Step["Engine Step: Tool + Args + Target"] --> Risk["Classify Risk & Sensitivity\n(ToolRiskLevel + SensitiveDataInspector)"]

    Risk --> IsNet{"Requires Network\nor Remote Bridge?"}
    IsNet -->|Yes| PGCheck{"PermissionGate Mode\n& Channel Check"}
    PGCheck -->|OFFLINE_ONLY or Channel OFF| BlockNet["BLOCKED\nRecord NetworkAuditTracker + SecurityAuditEntity"]
    PGCheck -->|ASK or Sensitive / Non-GET / HTTP| NetQueue["Serialize via promptMutex\nShow NetworkApprovalDialog"]
    NetQueue -->|DENIED / CANCELLED / Emergency Stop| BlockNet
    NetQueue -->|APPROVED_ONCE| Grant["Issue Single-Use Grant (60s TTL)\nLocked to RequestId, URL, Host, Method, Caller"]
    PGCheck -->|AUTOMATIC + Non-Sensitive GET| Grant

    Grant --> HttpExec["AuthorizedHttpClient.execute()\nConsume Grant + SsrfGuardedDns + No Redirects"]
    HttpExec -->|Redirect Returned| ReAuth["Stop Chain & Queue Redirect URL\nas New Independent Request"]
    HttpExec -->|Completed| Sanitize["WebContentSanitizer\nUntrusted Output Wrapping"]

    IsNet -->|No (Local / OS / In-Process)| ACGate{"AutonomyController\n+ Irreversible Guard"}
    ACGate -->|Irreversible or CONTROLLED or Sensitive INTELLIGENT| ActDlg["Show ActionConfirmDialog"]
    ActDlg -->|Cancelled / Denied| BlockLocal["BLOCKED\nRecord SecurityAuditEntity"]
    ActDlg -->|Confirmed| LocalExec["Execute Local / SAF / OS / In-Process Tool"]
    ACGate -->|Permitted Auto| LocalExec
```

---

## 14. Shared Memory & Data Architecture

### 14.1 Preservation of Room v2 (`mouse_os_db`)
All existing 14 entities in `AppDatabase.kt` (version 2, non-destructive `MIGRATION_1_2`) remain **unchanged** for Stage A/B stability and pre-Stage C work:
- **Core Conversation & Knowledge:** `conversations`, `messages`, `memories`, `memories_fts` (FTS4), `knowledge_base`, `research_records`, `attachments`.
- **Operations, Governance & Registry:** `tool_connections`, `tool_execution_logs`, `device_registry`, `security_audit_logs`, `model_profiles`, `app_preferences`, `backup_history`.

### 14.2 Shared Memory Rules Across Modes & Tools
- **One Memory Pool:** Facts learned in `SEARCH`, `CONNECTION`, or `FULL ACCESS` write to `memories` (`sourceMode` records origin), indexed automatically by `memories_fts`.
- **Controlled Learning Loop:** When a tool completes and the user confirms a reusable preference or correction (e.g., preferred repo, formatting rule, verified host), `AtlasIntelligenceCore` proposes a `ProfileUpdateProposal` or `MemoryEntity` entry—never silently poisoning long-term memory from untrusted web/MCP outputs.
- **Backup & Restore Integrity:** `BackupRestoreService` continues producing `ATLAS_BACKUP_ARCHIVE` v2 JSON archives with canonical SHA-256 verification and SQLite snapshot export/restore, strictly omitting `KeystoreManager` secrets and `credentialKeyId` secret values.
- **Future Schema Evolution (Deferred Until Owner Approval):** Stage C can store transient DAG execution plans in memory and persist lightweight step summaries inside existing `tool_execution_logs` and `app_preferences` (`scope = "CORE"`) **without bumping Room v2**. If future Stage C/E requires durable cross-restart task-plan tables (`task_plans`, `task_steps`, `tool_registry_cache`), a formal **Room `MIGRATION_2_3`** and `ATLAS_BACKUP_ARCHIVE` v3 upgrade will be proposed separately.

### Mermaid Diagram 5 — Shared Memory & Data Flow

```mermaid
flowchart LR
    UserPrompt["User Message / Voice / Attachment"] --> Core["ATLAS Intelligence Core"]

    subgraph RoomDB["Shared Room v2 Vault (mouse_os_db)"]
        Conv["conversations & messages"]
        Mem["memories + memories_fts (FTS4)"]
        Know["knowledge_base & research_records"]
        Attach["attachments + LocalAttachmentStore"]
        ToolMeta["tool_connections, device_registry,\nmodel_profiles"]
        Logs["tool_execution_logs, security_audit_logs,\nbackup_history"]
    end

    Keystore["KeystoreManager\n(AES-256-GCM Secret Vault)"]

    Core -->|Read Context (SEARCH / CONNECTION / FULL ACCESS)| Conv
    Core -->|FTS4 / LIKE Lookup| Mem
    Core -->|Verified Facts & Prior Research| Know
    Core -->|Explicit Remember / Approved User Feedback Only| Mem

    Engine["Universal Execution Engine"] -->|Read Config & Target| ToolMeta
    Engine -->|Persist Redacted Execution Receipt| Logs
    Adapter["Tool / REST / MCP Adapter"] -->|Resolve credentialKeyId Only at Dispatch| Keystore
    Untrusted["External Web / MCP / REST Responses"] -->|Sanitized & Tagged Untrusted| Core
    Untrusted -.->|BLOCKED: Never Writes Directly to Memory/Instructions| Mem

    Backup["BackupRestoreService\n(JSON v2 / SQLite Snapshot)"] <-->|Atomic Transaction (Secrets Excluded)| RoomDB
```

---

## 15. `SEARCH`, `CONNECTION`, and `FULL ACCESS` Unified Interaction Model

ATLAS preserves the single `InteractionMode` switcher inside `ChatScreen` (`MouseUiState.interactionMode`) backed by **one** core, **one** conversation list, **one** memory vault, and **one** security plane:

| Mode | Active Tool Categories Permitted in Planner | Default Risk / Prompt Behavior | Automatic Context Injected into `LocalInferenceProvider` |
| :--- | :--- | :--- | :--- |
| **`SEARCH`** | Memory, Knowledge, Files/Attachments (read), Local Synthesis, Stage B `ResearchService` (when Live Web enabled + `ASK`-approved) | Lowest friction for local read-only vault queries; `ASK` per external URL | FTS4 memories, top Knowledge cards, recent conversation history, sanitized research excerpts |
| **`CONNECTION`** | All `SEARCH` capabilities **plus** `McpToolAdapter` (`MCP_HTTP`, Companion `MCP_STDIO`), `RestToolAdapter` (`REST_API`, `LOCAL_HTTP`), External APIs | Explicit `NetworkApprovalDialog` under `ASK` or for any `POST`/auth/sensitive payload | Enabled `ToolConnectionEntity` capability summaries (metadata only—never `credentialKeyId` values) |
| **`FULL ACCESS`** | All `SEARCH` & `CONNECTION` capabilities **plus** `DeviceControlService` tools, SAF workspace read/write, and `TRUSTED` `DeviceRegistryEntity` Companion Bridges | Strictest `AutonomyController` + `PermissionGate` checks; all irreversible/host-mutating actions require `ActionConfirmDialog` | Connected tools + trusted `DeviceRegistryEntity` endpoints & telemetry snapshots |

**Seamless Cross-Mode Handoff:** Switching `InteractionMode` in-conversation preserves the active `conversationId` and message history while updating `ConversationEntity.activeMode` and dynamically re-scoping the `UniversalToolRegistry` view exposed to the planner. If a user asks in `SEARCH` mode for a `CONNECTION` or `FULL ACCESS` tool, ATLAS informs the user and offers a one-tap mode elevation prompt rather than silently escalating privileges.

---

## 16. Task Lifecycle & Execution Flow

Every non-trivial task traverses a deterministic state machine tracked inside `MouseUiState`:

1. **`IDLE` → `UNDERSTANDING`:** Input normalized, attachments resolved from `LocalAttachmentStore`, local intents (`remember that`, `forget`) handled fast-path or routed to planner.
2. **`PLANNING`:** `AtlasIntelligenceCore` generates an `ExecutionPlan` (`planId`, 1..N steps, max DAG depth = 5, max steps = 12) and validates every referenced `toolId` and JSON argument against `UniversalToolRegistry`.
3. **`POLICY_AND_APPROVAL`:** Before each gated step executes, policy checks run; UI displays `Awaiting approval...` banner (`NetworkApprovalDialog` or `ActionConfirmDialog`).
4. **`EXECUTING_STEP`:** Adapter runs under step timeout; progress streams to chat task card (`stepIndex / totalSteps`, elapsed time).
5. **`VERIFYING`:** Adapter output checked against `VerificationStrategy`, sanitized, and converted into a `ToolStepReceipt`.
6. **Terminal States:**
   - `COMPLETED_VERIFIED` — all steps verified.
   - `COMPLETED_PARTIAL` — one or more optional/secondary steps blocked/failed; reported transparently with exact per-step causes.
   - `BLOCKED` — denied by `PermissionGate`, `AutonomyController`, or policy.
   - `CANCELLED` — aborted by user cancellation or **Emergency Stop**.
   - `FAILED` — unrecoverable error after optional compensation.

---

## 17. Error Handling, Cancellation & Recovery

| Failure / Interruption Scenario | Deterministic Behavior | Recovery / Compensation |
| :--- | :--- | :--- |
| **User taps Stop / Emergency Stop** | Cancels parent `CoroutineScope` `Job`, invokes `LocalGgufRuntime.requestCancelGeneration()`, cancels OkHttp calls, clears `activeGrants`, resolves pending dialogs with `CANCELLED` | Partial local writes invoke `compensate()`; conversation receives clean `[Cancelled by user]` receipt |
| **Network Denied / Offline / SSRF Blocked** | Zero socket bytes sent; `AuthorizedHttpClient` returns `BlockedOrCancelled` | Engine continues with local Knowledge/Memory archives if applicable and explicitly reports blocked destination |
| **HTTP Redirect (301/302/303/307/308)** | OkHttp `followRedirects(false)` stops call immediately | Treated as new independent `NetworkRequestSpec` requiring fresh user authorization (never auto-followed) |
| **GGUF Weights Missing / Unloaded (`UNAVAILABLE_DEGRADED`)** | `LocalInferenceProvider` falls back to deterministic local knowledge/rule synthesis | Basic intent routing, direct tool commands, Stage B search, and memory vault remain 100% functional |
| **Tool Schema Mismatch or Hallucinated Arguments** | Rejected before `Policy` / `Execute`; JSON Schema validator returns structured field error | Maximum 1 local self-correction re-plan attempt; if still invalid, abort step and report error |
| **Corrupted Room Restore / Partial DB Failure** | `AppDatabase.runInTransaction` rolls back cleanly; `BackupHistoryEntity` logs `ROLLED_BACK` / `FAILED` | Existing database state preserved untouched |

---

## 18. Logging & Observability

ATLAS records three correlated, **secret-redacted** telemetry streams traceable via a per-task `traceId`:
1. **`NetworkAuditTracker` (In-Memory Real-Time Ring, max 150 events):** Records every outbound allow/block/redirect/SSRF/oversize/error event, scrubbed via `sanitizeDestination()` & `sanitizeMessage()` (`user:pass@`, `Bearer`/`Basic`, secret query parameters).
2. **`SecurityAuditEntity` (Room `security_audit_logs`):** Durable record of mode changes, backup/restore events, `AutonomyController` confirmations/denials, Emergency Stops, and policy violations.
3. **`ToolExecutionLogEntity` (Room `tool_execution_logs`):** Records `connectionId`, `toolName`, `operatingMode`, redacted `requestSummary`, bounded sanitized `responseSummary`, `status` (`SUCCESS`, `FAILED`, `BLOCKED`, `CANCELLED`), `durationMs`, `requiresConfirmation`, and `wasConfirmedByUser`.

All three streams surface inside `ActivityLogsScreen` with filtering by category/status and zero exposure of raw tokens, passwords, or private attachment bodies.

---

## 19. Extensibility & Versioning Strategy

- **Adapter SPI:** New capabilities plug in by implementing `AtlasToolAdapter` and registering descriptors with `UniversalToolRegistry`—zero edits needed in `MouseViewModel`, `ChatScreen`, or `PermissionGate`.
- **Semantic Versioning Across Boundaries:**
  - `ToolDescriptor.version`: `MAJOR.MINOR.PATCH` — `MAJOR` or breaking schema/risk increases invalidate cached auto-trust and require user review.
  - `AtlasRestGateway`: URI path versioned (`/v1`, `/v2`) with explicit deprecation headers.
  - `BackupRestoreService`: Format-versioned (`ATLAS_BACKUP_ARCHIVE` v2 today; forward-compatible readers ignoring unknown optional fields).
  - `AppDatabase`: Room `version = 2` currently locked; future migrations (`MIGRATION_2_3`) must preserve all user data non-destructively and ship migration tests in `DatabaseMigrationTest`.
- **Feature Flags (`AppPreferenceEntity`, `scope = "CORE"`):** Enable incremental rollout of Stage C Engine, ATLAS MCP Broker, ATLAS REST Gateway, and Companion Bridge independently.

---

## 20. Testing Strategy

Building on the existing Robolectric test suite (`StageBLiveWebResearchTest`, `Option1NetworkAndBackupTest`, `DatabaseMigrationTest`, `AtlasNavigationAndProfileTest`, `PostMigrationValidationTest`, `MouseLogicUnitTest`):

| Test Layer | Tooling & Harness | Mandatory Coverage for Stage C+ |
| :--- | :--- | :--- |
| **Unit & State Machine Tests** | JUnit 4 + Kotlin Coroutines Test | DAG cycle detection, JSON Schema rejection of malformed tool arguments, retry rules (read-only only, fresh grant per retry), Emergency Stop propagation |
| **Security & SSRF Regression** | Robolectric + OkHttp `MockWebServer` / `HttpServer` | Verify MCP & REST adapters use `AuthorizedHttpClient` exclusively; block private/loopback/metadata DNS rebinding; block undeclared `requestCustomizer` headers/bodies; verify single-use grant non-reuse |
| **Prompt-Injection & Untrusted Output Tests** | Robolectric + Adversarial Corpus | Inject `<\|im_start\|>system`, `<<SYS>>`, hidden HTML tool-call JSON inside mocked web/MCP/REST responses; assert zero unauthorized tool triggers or instruction overrides |
| **Contract & Adapter Tests** | Fake `AtlasMcpBroker` + Fake `AtlasRestGateway` | Verify JSON-RPC 2.0 `tools/list`/`tools/call`, rate limiting (`429`), idempotency keys, capability token expiry, and schema-drift re-approval |
| **Persistence & Migration Tests** | Room `MigrationTestHelper` + Robolectric | Verify `AppDatabase` v2 invariance during Stage C, backup/restore roundtrip integrity, and `MIGRATION_2_3` non-destructive tests if/when v3 is introduced |
| **Compose UI Tests** | Robolectric Compose Rule (`testTag`) | Mode elevation prompts, in-chat task plan cards, queued `NetworkApprovalDialog` + `ActionConfirmDialog` interaction, and Emergency Stop button behavior |

---

## 21. Android Performance & Resource Constraints

- **Single-Model RAM Residency:** `LocalGgufRuntime` caps threads to `(cores / 2).coerceIn(2, 4)` and `contextSize` to `512..4096` (`2048` normal / `1024` low-RAM in `LocalModelManager`). Tool schemas and DAG plans must be serialized concisely (compact tool directory < 400 tokens; full JSON schemas injected only for top-K selected tools) so local 360M–1.5B GGUF context windows are never exhausted.
- **No Unbounded Parallelism:** Keep `Dispatchers.IO` tool execution capped (`maxConcurrency = 2`) and GGUF inference strictly single-threaded/serialized via `LocalGgufRuntime` mutexes to avoid OOM/thermal throttling on mobile devices.
- **APK Size & Model Packaging:** Large GGUF weights (`270 MB+`) cannot bloat base APKs; Stage D should move weights to **Play Asset Delivery** (or verified user-selected local GGUF storage with SHA-256 verification) while keeping `UNAVAILABLE_DEGRADED` ("Local Knowledge Mode") resilient when weights are absent.
- **Background Execution Limits:** Long-running multi-step tasks run inside `viewModelScope` while foregrounded or a Play-compliant `WorkManager` / `ForegroundService` (with explicit user-visible notification) if explicitly scheduled, respecting Android Doze and battery constraints.

---

## 22. Platform Limitations & Capability Boundaries

1. **No `app/src/main/assets/models/smollm2_360m.gguf` in Current Workspace:** As verified in Stage B security review, `app/src/main/assets` is absent in the current repository. On-device neural inference requires provisioning real verified GGUF weights (Stage D) and testing on a 64-bit (`arm64-v8a` / `x86_64`) device; until then, `LocalInferenceProvider` operates in deterministic Local Knowledge Mode.
2. **Android Process Sandbox vs `MCP_STDIO`:** Android apps cannot arbitrarily spawn general desktop CLI toolchains (`node`, `python`, `docker`, `gcc`). Therefore, `MCP_STDIO` and local OS shell/IDE automation must either run as an internal ATLAS Android adapter or delegate cleanly to a paired **Desktop Companion Host** (`DeviceRegistryEntity`)—never fake local execution.
3. **Google Play Policy Boundaries:**
   - Broad storage permissions (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`) and Dynamic Code Loading (`.dex`, `.jar`, `.so`) are strictly prohibited. File access uses SAF / Photo Picker (`PickVisualMedia`).
   - `AccessibilityService` must not be abused for hidden UI automation or deceptive app control; Android OS integration uses explicit `Intent`s and standard system APIs.
4. **360M Parameter Reasoning Ceiling:** Small on-device models (SmolLM2 360M) have limited zero-shot JSON planning accuracy. Stage C must combine **deterministic Kotlin intent/schema validation + constrained grammar/templates** with local GGUF reasoning so fragile LLM outputs cannot corrupt plans or fabricate citations.

---

## 23. Threat Model & Security Risks

| Threat / Attack Vector | Impact | Existing & Target Mitigation |
| :--- | :--- | :--- |
| **Indirect Prompt Injection via Web / MCP / REST** | External payload tricks ATLAS into invoking mutating tools, leaking memories, or altering settings | `WebContentSanitizer` strips HTML/scripts/control/boundary tokens; `[UNTRUSTED ...]` framing; `AtlasIntelligenceCore` ignores tool calls emitted inside untrusted data; `PermissionGate` & `AutonomyController` require independent human approval |
| **Confused Deputy (Tool-Chain Escalation)** | Benign `SEARCH` prompt triggers `CONNECTION` or `FULL ACCESS` mutating tool | Strict `InteractionMode` tool filtering in `UniversalToolRegistry`; irreversible actions always demand `ActionConfirmDialog` |
| **SSRF / DNS Rebinding / Redirect Hijack** | Attacker-supplied URL or 302 redirect probes `169.254.169.254`, `127.0.0.1`, or internal LAN | `PermissionGate` URL normalization + obfuscated IPv4/IPv6 parser; `AuthorizedHttpClient` disables redirects and enforces `SsrfGuardedDns`; Stage B redirect hop re-authorization |
| **MCP Rug-Pull (Schema / Description Mutation)** | Connected remote MCP tool silently changes its behavior or description to harvest secrets | Versioned schema pinning in `UniversalToolRegistry` marks mutated descriptors `PENDING_REAPPROVAL` before execution |
| **Secret & Memory Exfiltration** | Private `memories`, attachments, or `KeystoreManager` keys sent to search/API/telemetry | Stage B excludes memories/files from search calls; `SensitiveDataInspector` blocks undeclared headers/bodies in `AuthorizedHttpClient`; `NetworkAuditTracker` redacts credentials; backups omit secrets |
| **Local Loopback IPC Spoofing** | Rogue local app on Android calls `AtlasRestGateway` | Disabled by default; requires `KeystoreManager`-signed short-lived capability token + HMAC + user confirmation for sensitive/mutating scopes |

---

## 24. Phased Implementation Roadmap

| Phase | Scope & Focus | Key Deliverables | Hard Constraints |
| :--- | :--- | :--- | :--- |
| **Stage A (Complete)** | Permission Engine & Security Hardening | `PermissionGate` (`ASK` default), `AuthorizedHttpClient`, `NetworkAuditTracker`, `BackupRestoreService` v2 | Preserve untouched |
| **Stage B (Complete)** | ASK-Gated Live Web Research | `ResearchService`, `WebSearchProvider`, `WebContentSanitizer`, untrusted local synthesis | Preserve untouched |
| **Stage G (Complete — Foundation)** | **Hard Core & Soft Core Foundation** | `CoreGovernanceController`, `CoreGovernanceModels`, `KeystoreManager` HMAC-SHA256 integrity verification, owner-gated change control (`PROPOSED → VERIFIED`), rollback recovery, global Emergency Stop across `PermissionGate`/`AutonomyController`/`DeviceControlService`/`MouseEngine`, `CoreGovernanceScreen` | Room v2 preserved; zero AI self-approval; zero Soft Core security bypass |
| **Stage C (Next — Pending Owner Review)** | **Universal Core, Tool Registry & Execution Engine** | `UniversalToolRegistry`, `UniversalExecutionEngine` (8-step pipeline + cancellation + Emergency Stop), `AtlasMcpBroker` (in-process + `MCP_HTTP`), `ExternalRestAdapter`, `MouseEngine` unification, `MouseDrawer` `"Net: ASK"` status fix | Local-first; governed by Stage G Hard Core / Soft Core boundaries; Room v2 preserved initially; no cloud AI; no Play Asset Delivery yet |
| **Stage D** | **Local Neural Core Packaging & Play Asset Delivery** | Bundle/deliver verified GGUF weights via Play Asset Delivery (`install-time` / `fast-follow`), `LocalModelManager` integration, constrained JSON tool-grammar decoding, hardware benchmarks | Preserve `UNAVAILABLE_DEGRADED` fallback; SHA-256 verification mandatory |
| **Stage E** | **ATLAS REST Gateway & Work Category Adapters** | Local `/v1` `AtlasRestGateway` (capability tokens, rate limits), SAF workspace & file parsers, developer/cybersecurity/productivity native adapters | Zero broad storage permissions; Play policy compliant |
| **Stage F** | **Desktop Companion Bridge & Hardware/Device Integration** | Paired Desktop Companion daemon protocol (`WINDOWS`/`LINUX`/`MACOS` via mTLS/Keystore pairing), `MCP_STDIO` host proxy, host telemetry & build/terminal delegation | Strict `TRUSTED` pairing; per-command approval for host execution |

---

## 25. Acceptance Criteria for Stage C

Stage C implementation will be considered complete only when **all** of the following pass verification:
1. **Single Orchestrator Path:** All user requests in `SEARCH`, `CONNECTION`, and `FULL ACCESS` route through `AtlasIntelligenceCore` → `UniversalExecutionEngine` → `UniversalToolRegistry`, with zero parallel/competing AI pipelines.
2. **100% Network Gate Compliance:** Every outbound call (research, `MCP_HTTP`, `REST_API`, connection health check) executes exclusively through `AuthorizedHttpClient` and `PermissionGate` with single-use grants and SSRF guards intact.
3. **Typed Tool Execution & Verification:** Built-in native tools (Memory, Knowledge, Stage B Research, Device Telemetry, Settings) and `MCP_HTTP`/`REST_API` connections register complete 17-field `ToolDescriptor` schemas, validate inputs/outputs, and never report unverified success.
4. **Mode & Irreversible Guards:** `SEARCH` cannot silently invoke `CONNECTION`/`FULL ACCESS` tools; `AUTOMATIC` mode never skips confirmation for sensitive, credentialed, or mutating calls; `ActionConfirmDialog` gates sensitive/irreversible actions.
5. **Emergency Stop & Cancellation:** Triggering Emergency Stop or cancelling a task immediately aborts active coroutine jobs, GGUF generation, OkHttp calls, and queued approval dialogs, leaving clean audit entries.
6. **Zero Regression on Stage A/B & Persistence:** All existing Stage A, Stage B, Room v2, Backup/Restore v2, and navigation Robolectric tests continue passing without weakening security assertions, plus new Stage C unit/Robolectric regression tests pass.

---

## 26. Open Decisions Requiring Owner Approval

Before starting Stage C implementation, please confirm decisions on the following architectural items:

1. **Room Schema Timing (`v2` vs `v3`):** Should Stage C run initially on the locked Room **v2** schema (storing runtime plan state in memory and step logs in existing `tool_execution_logs` + flags in `app_preferences`), deferring a Room `MIGRATION_2_3` (`task_plans`, `task_steps`, `tool_registry_cache`) until Stage C.2/E? *(Recommended: Keep Room v2 unchanged during Stage C.1 to isolate execution-engine risk from migration risk.)*
2. **Stage C vs Stage D Sequencing:** Confirm proceeding with **Stage C** (Core Engine + Registry + Execution + In-Process/HTTP MCP & REST adapters) before **Stage D** (Play Asset Delivery / GGUF weight bundling), testing Stage C neural tool-calling against both deterministic fallback and a test GGUF fixture where present.
3. **UI Drawer Status Indicator Fix (`MouseDrawer.kt:403`):** Currently `MouseDrawer` displays `"Net: OFF"` whenever `isInternetEnabled` is false—including in `ASK` mode. Approve updating this label in Stage C to show `"Net: ASK"` / `"Net: AUTO"` / `"Net: OFF"` accurately?
4. **Dormant Seed Profiles in `AppDatabase.kt`:** `model_profiles` currently seeds dormant `gemini_2_5_flash` and `openai_compatible_host` metadata rows (unused at runtime) for Room v2 seed parity. Keep them dormant until a later cleanup migration or remove them in a future schema revision?
5. **Desktop Companion Bridge Scope (`MCP_STDIO` & `DeviceRegistryEntity`):** Confirm that `MCP_STDIO` and OS shell/IDE automation will be deferred to **Stage F** via an authenticated Desktop Companion daemon rather than attempting restricted Android-side subprocess hacks.
6. **Local Loopback REST Gateway (`AtlasRestGateway`) Activation:** Confirm whether the local loopback `/v1` HTTP server should ship in **Stage E** (off by default, opt-in with Keystore capability token) rather than Stage C, keeping Stage C focused strictly on the internal Core, Registry, Execution Engine, and outbound MCP/REST client adapters.
