# app-nodejs-mobile (Archived)

This directory contains the original Phase 1-2 approach to running OpenClaw on Android by embedding Node.js directly in the app using [nodejs-mobile](https://github.com/nodejs-mobile/nodejs-mobile) (v18.20.4). **This approach was abandoned** in favor of running OpenClaw natively in an AVF Linux VM. See the [root README](../README.md) for the current architecture.

## What this did

The Android app loaded a prebuilt `libnode.so` via JNI, started a Node.js event loop on a background thread, and ran an esbuild-bundled version of the OpenClaw gateway (~22MB single CJS file). The gateway exposed a WebSocket server on `127.0.0.1:18789` that the Kotlin/Compose UI connected to.

## Why it was abandoned

The core problem: **Playwright and Chromium cannot run inside the nodejs-mobile sandbox**. The browser tool is essential for OpenClaw's value proposition, and there is no workaround within this architecture.

Beyond the browser tool blocker, the approach required fighting Node 18's small-ICU build at every turn:

### Node 18 small-ICU limitations

nodejs-mobile ships Node 18.20.4 with **small-ICU**, which strips most Unicode and internationalization support:

| Missing feature | Impact | Workaround used |
|---|---|---|
| `\p{L}`, `\p{N}` Unicode property escapes | Regex literals crash at parse time | 24 regex replacements mapping properties to manual character ranges |
| `"v"` regex flag (Unicode Sets) | Requires Node 20+ | Post-build `"v"` → `"u"` flag conversion |
| `Intl.DateTimeFormat`, `Intl.NumberFormat` | Used throughout gateway for logging/display | Full `Intl` stub with `.format()`, `.formatToParts()`, `.resolvedOptions()` |
| `globalThis.File` | Added in Node 20, needed by undici | Polyfill extending `Blob` |
| `Array.prototype.toSorted/toReversed/findLast` | ES2023 methods, Node 20+ | Manual polyfills for all 5 methods |
| `import.meta.url` in CJS | esbuild outputs `import_meta = {}` leaving `.url` undefined | Post-build replacement with `pathToFileURL(__filename).href` |

### Native module stubs

20+ native modules had to be stubbed out because they can't compile or run in the nodejs-mobile environment:

- **sharp** — native image processing
- **@napi-rs/canvas** — Canvas API (native addon)
- **@lydell/node-pty** — pseudo-terminal (no PTY on Android)
- **playwright-core** — replaced with a minimal CDP-over-WebSocket shim that could connect to an external browser but couldn't launch one
- **chokidar** — file watcher (inotify behaves differently on Android)
- **linkedom** — DOM implementation (uses Unicode property escapes)
- **marked** — Markdown parser (uses `\p{L}` regex)
- **express** — full no-op stub (only used by skipped subsystems)
- **pdfjs-dist** — PDF parsing (native dependencies)
- **@homebridge/ciao** — mDNS/Bonjour
- **authenticate-pam** — Unix PAM auth
- **@mariozechner/pi-tui** — TUI framework
- **@silvia-odwyer/photon-node** — image processing
- All channel SDKs: Slack, Discord, Telegram, LINE, Lark, WhatsApp

### Runtime guard bypass

OpenClaw checks the Node.js version at startup and refuses to run on Node 18. The bundler replaced the `runtime-guard` module with a shim that always reports Node 99.0.0 and passes all checks.

### Android-specific issues

- **No `/etc/resolv.conf`** — DNS defaults to `127.0.0.1`. Required `dns.setServers(['8.8.8.8', '8.8.4.4'])` plus `bindProcessToNetwork()` in Kotlin.
- **`process.cwd()` returns `/`** — Used `__dirname` and manual path construction everywhere.
- **Process freezing** — Android 14+ aggressively freezes background processes. Required foreground service, partial wake lock, and battery optimization exemption.
- **`node::Start()` is one-shot** — Can only be called once per process lifetime. If the service is destroyed and recreated (common on Android), Node can't restart. Required careful lifecycle management with a static flag.

## What worked

Basic chat completions (text-only, no browser tool) did work end-to-end through this approach. The esbuild bundle loaded, the gateway started, and the Kotlin UI could send messages and receive responses via the OpenAI-compatible `/v1/chat/completions` endpoint.

## Lesson learned

**Don't fight the platform.** Days were spent writing polyfills, regex replacements, native stubs, and post-build transforms to make a constrained runtime behave like a full one. The moment we pivoted to a proper Linux VM (AVF), everything ran upstream unmodified — `sudo npm install -g openclaw` just works.

## File structure

```
app/
  build.gradle.kts                  # Android module build config
  libnode/
    bin/{arch}/libnode.so            # nodejs-mobile prebuilt binary (gitignored)
    include/node/                    # Node.js C headers for JNI
    README.md                        # Instructions for obtaining libnode.so
  src/main/
    AndroidManifest.xml
    java/ai/openclaw/androidclaw/
      MainActivity.kt               # Compose activity
      NodeEngineService.kt          # Foreground service managing Node lifecycle
      ui/MainScreen.kt              # Status dashboard, API key entry, logs
    assets/nodejs-project/
      main.js                       # Entry point: polyfills, env setup, gateway boot
      gateway-bundle.js             # esbuild output (~22MB, gitignored)
      package.json                  # ws dependency for WebSocket
    cpp/
      CMakeLists.txt                # JNI build config
      native-lib.cpp                # JNI bridge: startNodeWithArguments → node::Start()
    res/values/
      strings.xml
      themes.xml
scripts/
  bundle-gateway.mjs                # esbuild bundler + post-build transforms
  android-gateway-entry.ts          # Gateway entry point (bypasses CLI, calls startGatewayServer directly)
  android-native-stubs.mjs          # esbuild plugin: 20+ module stubs
build.gradle.kts                    # Root Gradle build
settings.gradle.kts                 # Gradle settings
gradle/                             # Gradle wrapper
gradlew / gradlew.bat              # Gradle wrapper scripts
package.json                       # npm deps for build scripts (esbuild)
```

## Build (if you want to try it)

```bash
# 1. Obtain libnode.so — see app/libnode/README.md
# 2. Bundle the gateway
npm install
node scripts/bundle-gateway.mjs
# 3. Build and install the APK
JAVA_HOME=$(/usr/libexec/java_home -v 17) ./gradlew installDebug
```

Requires AGP 8.13.2, Kotlin 2.2.21, Gradle 9.2.1, compileSdk 36, minSdk 31.
