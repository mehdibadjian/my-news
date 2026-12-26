# Signal Engine

A 100% on-device **Tech & Open-Source News Signal Engine** for Android 12+ (`minSdk 31`, `compileSdk 36`, Kotlin 2.4 / JVM 21). Signal Engine ingests curated engineering feeds, deduplicates and clusters stories semantically, ranks them with a transparent hybrid signal score, synthesizes structured digests using local `LiteRT-LM` SLMs, and enables grounded local RAG chat—without cloud LLM keys, telemetry, or external backends.

---

## 1. 100% On-Device Architecture

All ingestion, embedding, clustering, summarization, storage, and RAG retrieval execute locally on the Android device using a modular multi-module Gradle graph:

| Module | Responsibility |
| :--- | :--- |
| `:app` | Single-Activity Compose entry point, Material 3 adaptive navigation, Settings/BYOM/Schedule hub, `SignalEngineApplication` wiring |
| `:core:model` | Pure Kotlin domain contracts, 5-tier `StarterFeedManifest`, `DefaultModelCatalog`, taxonomy, and strict JSON SLM schemas |
| `:core:database` | Room persistence (`SignalDatabase`), DAOs, `FloatArray` embedding converters, `DataStore` preferences, and repository layer |
| `:core:network` | OkHttp conditional HTTP client (`ETag` / `If-Modified-Since`), RSS/Atom/JSON/HTML/HN feed connectors, GitHub Repo Quick-Inspect, OPML import/export, resumable model downloader |
| `:core:ai-edge` | Google AI Edge `LiteRT-LM` runner, `HybridEmbeddingEngine`, `SequentialModelLifecycleManager`, `StructuredJsonValidator`, `ThermalGovernor`, `ModelStorageManager`, and on-device benchmark runner |
| `:feature:ingestion` | End-to-end `SignalPipelineEngine`, `SemanticClusterer`, `HybridSignalScorer`, `SyncJobCoordinator`, `SyncCoroutineWorker` (`ForegroundService`), `ScheduleManager`, and notification alerts |
| `:feature:digest` | Signal Digest feed UI, live pipeline ribbon, fetch-mode picker sheet, score-breakdown inspector, GitHub repo quick-inspect sheet, and full-archive hybrid search |
| `:feature:rag-chat` | Grounded local RAG retrieval (`LocalDigestRetriever`) and streaming cited Q&A controller/UI (`RagChatController`) |
| `:feature:sharing` | Formatted Markdown/Slack/plain-text digest & cluster exporters + Android `ShareSheet` / clipboard integration |
| `:feature:widget` | Jetpack Glance Material 3 home-screen Top Signal widget (`4x2` / `4x4`) with one-tap refresh and deep-linking |

---

## 2. 5-Tier Tech & OSS Source Catalog + Dual-Mode Sync

Signal Engine ships with a curated **5-tier starter manifest** (`StarterFeedManifest`) covering 19 high-signal engineering and open-source feeds (plus custom RSS/Atom/JSON additions and OPML import/export):

1. **Tier 1 — OSS Discovery & Model Releases:** OSS Projects Dev, GitHub Trending (Daily), Hugging Face Trending Models
2. **Tier 2 — Engineering Aggregators & Community Velocity:** Lobsters, Hacker News Top, Show HN, r/LocalLLaMA, r/rust
3. **Tier 3 — Systems, Deep-Dives & Official Engineering Blogs:** LWN.net, The Changelog, Phoronix, Cloudflare Engineering Blog, Simon Willison's Weblog
4. **Tier 4 — Research Papers & Benchmarks:** Hugging Face Daily Papers, arXiv `cs.AI`, arXiv `cs.SE`
5. **Tier 5 — Security Advisories, CVEs & Supply Chain:** CISA Known Exploited Vulnerabilities (KEV), OSV.dev Vulnerability Feed, Google Project Zero

### Dual-Mode Sync Engine
- **On-Demand Fetch:** Triggered directly from the Digest toolbar or Glance widget with three modes:
  - **Delta (`DELTA`)** — Conditional `ETag` / `Last-Modified` fetch since last sync cursor (fast, low-bandwidth).
  - **Full (`FULL`)** — Re-fetch and re-rank across enabled sources for the selected lookback window.
  - **Scoped (`SCOPED`)** — Targeted refresh for a specific tier or individual source.
- **Scheduled Background Sync:** Managed by `ScheduleManager` + `WorkManager` (`SyncCoroutineWorker` promoted to a `dataSync` `ForegroundService`), supporting configurable cadences (e.g., 6h / 12h / 24h) and constraints (unmetered Wi-Fi, charging, battery-not-low) with instant digest notifications.

---

## 3. On-Device AI (`LiteRT-LM`) & Thermal Safety

- **Runtime:** Powered by `com.google.ai.edge.litertlm:litertlm-android` with sequential lifecycle management (`SequentialModelLifecycleManager`) to keep peak RAM bounded by loading/unloading models cleanly across embedding, triage, and synthesis phases.
- **Supported Model Catalog (`DefaultModelCatalog`):**
  - `Gemma 3 1B (int4)` — Default balanced primary SLM (~1.0 GB, 6 GB+ RAM)
  - `Qwen3 0.6B (int4)` — Compact low-RAM primary SLM (~586 MB, 4 GB+ RAM)
  - `Qwen2.5 1.5B (int4)` — Higher-capacity instruction SLM (~1.6 GB, 8 GB+ RAM)
  - `Gemma 4 E2B` — High-precision flagship edge SLM (~2.58 GB, 12 GB+ RAM)
  - `FunctionGemma 270M` — Fast structured JSON triage model (~289 MB)
  - `EmbeddingGemma 2 Text 270M` — On-device embeddings for semantic clustering and local RAG (~165 MB)
- **BYOM (Bring Your Own Model):**
  - Pull `.litertlm` / `.tflite` artifacts directly from Hugging Face repositories with resumable downloads and optional SHA-256 verification.
  - Side-load local model files via Android Storage Access Framework (SAF) picker.
- **Thermal Governor (`ThermalGovernor`):** Monitors Android `PowerManager` thermal headroom/status and dynamically throttles batch concurrency, switches delegates (`AUTO` / `GPU` / `CPU`), or pauses inference before thermal throttling impacts device responsiveness.

---

## 4. Building Locally

### Prerequisites
- **JDK 21** (Temurin recommended)
- **Android SDK** with `compileSdk 36` and `minSdk 31`
- Gradle Wrapper (`./gradlew`)

### Commands
```bash
# Run all unit tests across all modules
./gradlew testDebugUnitTest --no-daemon --stacktrace

# Build the debug APK (app/build/outputs/apk/debug/app-debug.apk)
./gradlew assembleDebug --no-daemon --stacktrace

# Build a release APK (unsigned unless SIGNING_* env vars are exported)
./gradlew assembleRelease --no-daemon --stacktrace
```

To build a locally signed release APK, export the signing environment variables consumed by `app/build.gradle.kts`:
```bash
export SIGNING_KEYSTORE_PATH="/path/to/release-keystore.jks"
export SIGNING_STORE_PASSWORD="your-store-password"
export SIGNING_KEY_ALIAS="signal-engine"
export SIGNING_KEY_PASSWORD="your-key-password"

./gradlew assembleRelease -PversionCode=1 -PversionName=1.0.0 --no-daemon --stacktrace
```

---

## 5. Auto-Release CI/CD & Signing Secrets

This repository includes two GitHub Actions workflows:

- **`.github/workflows/ci.yml`** (`Android CI`): Runs `./gradlew testDebugUnitTest assembleDebug` on every pull request to `main` (and via `workflow_dispatch`) and uploads the debug APK artifact.
- **`.github/workflows/release.yml`** (`Auto Release Signed APK`): Triggers automatically on every push to `main` (and `workflow_dispatch` with an optional `version_override`). It runs unit tests, prepares the release keystore, builds `assembleRelease` with `-PversionCode` / `-PversionName`, verifies the APK signature with `apksigner`, generates `SHA256SUMS.txt`, and publishes a GitHub Release with the signed APK attached.

### Fork / Zero-Secret Fallback
If `ANDROID_KEYSTORE_BASE64` is not configured (e.g., on forks), `release.yml` automatically generates an ephemeral 2048-bit RSA keystore via `keytool` so release builds remain verifiable and installable.

### Configuring Persistent Release Signing Secrets
For production releases with a consistent signing identity, configure these four repository secrets under **Settings → Secrets and variables → Actions**:

| Secret Name | Description |
| :--- | :--- |
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded contents of your release `.jks` / `.p12` keystore |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | Key alias inside the keystore |
| `ANDROID_KEY_PASSWORD` | Key password for `ANDROID_KEY_ALIAS` |

#### Generating or Rotating the Release Keystore
```bash
# 1. Generate a new 2048-bit RSA release keystore (validity: 10,000 days)
keytool -genkeypair -v \
  -keystore release-keystore.jks \
  -storetype PKCS12 \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -alias signal-engine \
  -dname "CN=Signal Engine, OU=Mobile, O=SignalEngine, L=San Francisco, ST=CA, C=US"

# 2. Base64-encode the keystore as a single line for ANDROID_KEYSTORE_BASE64
base64 -w 0 release-keystore.jks > release-keystore.b64   # Linux
# base64 -i release-keystore.jks | tr -d '\n' > release-keystore.b64   # macOS

# 3. Copy release-keystore.b64 into the ANDROID_KEYSTORE_BASE64 GitHub Secret,
#    then store release-keystore.jks securely offline and remove local copies:
shred -u release-keystore.b64   # or rm -f release-keystore.b64
```
