# AndroidClaw

An Android app that embeds a Node.js runtime to run the [OpenClaw](https://github.com/anthropics/openclaw) AI gateway on-device. This gives you a local, self-contained AI assistant server running directly on your Android phone.

## Architecture

```
┌─────────────────────────────────────┐
│           Android App               │
│  ┌───────────────┐  ┌────────────┐  │
│  │  Compose UI   │  │  Foreground│  │
│  │  (status,     │  │  Service   │  │
│  │   API key,    │  │  (Node.js  │  │
│  │   logs)       │  │   lifecycle│  │
│  └───────┬───────┘  └─────┬──────┘  │
│          │                │         │
│          │         ┌──────▼──────┐  │
│          │         │ nodejs-mobile│  │
│          │         │  (v18.20.4) │  │
│          │         │             │  │
│          │         │  main.js    │  │
│          │         │     │       │  │
│          │         │  gateway-   │  │
│          │         │  bundle.js  │  │
│          └─────────┤             │  │
│                    │  WS+HTTP    │  │
│                    │  :18789     │  │
│                    └─────────────┘  │
└─────────────────────────────────────┘
         │
         ▼  OpenAI-compatible API
    External clients
```

- **nodejs-mobile** (v18.20.4) embedded via JNI — `node::Start()` runs on a background thread
- **NodeEngineService** — Android foreground service managing the Node.js lifecycle
- **esbuild** bundles the upstream OpenClaw TypeScript gateway into a single CJS file (`gateway-bundle.js`, ~22MB)
- **main.js** — polyfills, environment setup, DNS fix, then loads the gateway bundle
- Gateway exposes OpenAI-compatible endpoints on `127.0.0.1:18789`

## Endpoints

| Endpoint | Status | Notes |
|----------|--------|-------|
| `POST /v1/chat/completions` | Working | Text only (images stripped) |
| `POST /v1/responses` | Working | Full multimodal support (images via `input_image`) |
| WebSocket `/chat.send` | Working | Internal gateway protocol |

## Setup

### Prerequisites

- Android NDK & SDK (compileSdk 36, minSdk 31)
- JDK 17
- Node.js (for esbuild bundling)
- nodejs-mobile prebuilt `libnode.so` binaries in `app/libnode/bin/{arm64-v8a,armeabi-v7a,x86_64}/`
- nodejs-mobile headers in `app/libnode/include/node/`

### Build & Install

```bash
# Set JAVA_HOME if needed
export JAVA_HOME=$(/usr/libexec/java_home -v 17)

# Build and install (bundles gateway automatically via preBuild → bundleGateway)
./gradlew installDebug
```

### Configure API Key

1. Launch the app
2. Enter your Gemini API key in the text field
3. Tap Save
4. Tap Start to launch the gateway

The key is stored in app-private storage at `filesDir/.openclaw/api-key` and read by Node.js on startup as `GEMINI_API_KEY`.

### Test

```bash
# Forward port from device
adb forward tcp:18789 tcp:18789

# Chat completions (text)
curl -X POST http://localhost:18789/v1/chat/completions \
  -H "Authorization: Bearer androidclaw-local-token" \
  -H "Content-Type: application/json" \
  -d '{"model":"openclaw","stream":false,"messages":[{"role":"user","content":"hello"}]}'

# Responses API (with image support)
curl -X POST http://localhost:18789/v1/responses \
  -H "Authorization: Bearer androidclaw-local-token" \
  -H "Content-Type: application/json" \
  -d '{"model":"openclaw","input":[{"type":"message","role":"user","content":[{"type":"input_text","text":"What is this?"},{"type":"input_image","source":{"type":"base64","media_type":"image/png","data":"..."}}]}]}'
```

## Key Technical Details

### Node 18 / nodejs-mobile Compatibility

nodejs-mobile ships with small-ICU and Node 18, requiring several workarounds:

- **Unicode property escapes** (`\p{L}`) crash at runtime — post-build step replaces all 24 Unicode property names with ASCII character ranges
- **RegExp `v` flag** not supported — post-build converts to `u` flag
- **Polyfills in main.js**: `File` (Node 20+), `Array.prototype.toSorted/toReversed/toSpliced/findLast/findLastIndex` (ES2023), `Intl.DateTimeFormat/NumberFormat`
- **`import.meta.url`** shimmed via post-build replacement

### Android-Specific Fixes

- **DNS**: Android has no `/etc/resolv.conf`; Node defaults to `127.0.0.1`. Fix: `dns.setServers(['8.8.8.8', '8.8.4.4'])`
- **Network routing**: Native sockets need `ConnectivityManager.bindProcessToNetwork()` or outbound connections fail
- **Process freezing**: Android 14+ aggressively freezes background processes. Mitigations: foreground service, partial wake lock, battery optimization exemption. Disabling the app freezer via `adb shell settings put global cached_apps_freezer disabled` is the most reliable fix on AOSP.
- **Double-start guard**: `node::Start()` can only be called once per process. A static flag prevents SIGTRAP crashes when the service is destroyed and recreated.
- **Assets**: Node.js can't read Android assets directly — they're copied to `filesDir` on each start.

### Native Stubs

The esbuild bundle stubs out native modules that can't run on Android: sharp, node-pty, canvas, llama, playwright, chokidar, ciao, channel SDKs, pdfjs.

## Project Structure

```
app/
  src/main/
    java/.../
      MainActivity.kt          # Activity with Compose UI
      NodeEngineService.kt     # Foreground service, Node.js lifecycle
      ui/MainScreen.kt         # Compose UI (status, API key, logs)
    assets/nodejs-project/
      main.js                  # Node.js entry point (polyfills, env, boot)
      gateway-bundle.js        # esbuild output (gitignored, ~22MB)
      package.json             # ws dependency
    cpp/native-lib.cpp         # JNI bridge to node::Start()
    AndroidManifest.xml
  libnode/
    bin/{arch}/libnode.so       # nodejs-mobile prebuilt (gitignored)
    include/node/               # nodejs-mobile headers
scripts/
  bundle-gateway.mjs           # esbuild bundler with post-build transforms
  android-gateway-entry.ts     # Gateway entry point (bypasses CLI)
  android-native-stubs.mjs     # Native module stubs
upstream/                       # OpenClaw source (reference)
```

## Configuration

The gateway config is written to `filesDir/.openclaw/openclaw.json` on each start:

```json
{
  "agents": {
    "defaults": {
      "model": { "primary": "google/gemini-2.5-flash" }
    }
  },
  "logging": {
    "file": "<filesDir>/.openclaw/logs/openclaw.log",
    "level": "info"
  },
  "plugins": {
    "slots": { "memory": "none" },
    "entries": {},
    "allow": [],
    "deny": []
  }
}
```

## Known Limitations

- **Browser tool**: The gateway's browser control requires a Chrome extension which isn't available on Android. The agent may attempt to use it and fail.
- **Process freezing**: On stock Android 14+, the process may be frozen when backgrounded despite foreground service + wake lock. Use `adb shell settings put global cached_apps_freezer disabled` on AOSP devices.
- **Single-start**: Node.js can only be started once per process. Restarting the gateway requires killing and relaunching the app.
- **No hot-reload**: The gateway bundle is copied from assets on each service start. App must be rebuilt to pick up upstream changes.
