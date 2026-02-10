# AndroidClaw

An Android app that runs the [OpenClaw](https://github.com/anthropics/openclaw) AI gateway on-device with full browser tooling, powered by a Linux VM via Android Virtualization Framework (AVF).

## Architecture

The project went through two phases before arriving at the current AVF-based design:

### Phase 1–2: nodejs-mobile (archived)

The original approach embedded Node.js directly in the Android app using nodejs-mobile (v18.20.4) via JNI. An esbuild pipeline bundled the upstream OpenClaw TypeScript gateway into a single CJS file with extensive stubs for native modules (sharp, Playwright, canvas, etc.) and polyfills for Node 18 gaps (Unicode property escapes, ES2023 array methods, `Intl`, `File`). This worked for basic chat completions but couldn't support the browser tool — Playwright and Chromium can't run inside the nodejs-mobile sandbox.

The nodejs-mobile code is still in the repo under `app/`, `scripts/`, and `app/src/main/assets/nodejs-project/`.

### Current: AVF Linux VM

```
┌──────────────────────────────────────────────────────────┐
│  Pixel 9 (Android 15, pKVM)                              │
│                                                          │
│  ┌──────────────────┐     ┌────────────────────────────┐ │
│  │  AndroidClaw App │     │  AVF Linux VM (Debian)     │ │
│  │                  │     │                            │ │
│  │  Compose UI      │     │  Node.js 22 (native)      │ │
│  │  (status, key,   │────▶│  OpenClaw 2026.2.9        │ │
│  │   logs)          │ WS  │  Playwright + Chromium     │ │
│  │                  │     │                            │ │
│  │  port 18790 ─────┼─────│  ws://0.0.0.0:18790       │ │
│  └──────────────────┘     └────────────────────────────┘ │
│       192.168.0.1              192.168.0.2               │
│            (avf_tap_fixed bridge network)                │
└──────────────────────────────────────────────────────────┘
```

- **AVF Linux VM** — Debian arm64 running under Android's pKVM hypervisor
- **Node.js 22** — full native runtime, no polyfills or stubs needed
- **OpenClaw 2026.2.9** — installed via npm, runs the gateway natively
- **Playwright + Chromium** — headless browser runs inside the VM for the browser tool
- **Network bridge** — VM gets `192.168.0.2` via `avf_tap_fixed`, Android host is `192.168.0.1`
- **App connects via WebSocket** to `ws://192.168.0.2:18790`

### Why the pivot

| | nodejs-mobile | AVF Linux VM |
|---|---|---|
| Node version | 18.20.4 (small-ICU) | 22.22.0 (full) |
| Native modules | All stubbed out | All work natively |
| Browser tool | Not possible | Playwright + Chromium |
| Unicode/Intl | Polyfilled, fragile | Full ICU support |
| Bundle size | ~22MB gateway-bundle.js | Standard npm install |
| Maintenance | Heavy post-build transforms | None — runs upstream as-is |

## What's Running in the VM

| Component | Details |
|-----------|---------|
| OS | Debian arm64 (kernel 6.1.0) |
| Node.js | v22.22.0 |
| OpenClaw | 2026.2.9 |
| Chromium | Playwright-managed (chromium-1208) |
| Model | `google/gemini-3-pro-preview` |
| Gateway port | 18790 (bound to LAN) |
| Auth | Token-based (`androidclaw-local-token`) |

## Endpoints

| Endpoint | Status | Notes |
|----------|--------|-------|
| `POST /v1/chat/completions` | Working | Text chat with tool use |
| WebSocket `/` | Working | Internal gateway protocol |
| Browser tool | Working | Playwright navigates real pages in Chromium |

## Setup

### Prerequisites

- Pixel 9 (or other device with AVF/pKVM support)
- Android 15+ with virtualization enabled
- AVF Linux VM configured with network bridge (`avf_tap_fixed`)
- SSH access to the VM

### VM Setup

```bash
# SSH into the VM (via relay or direct bridge)
ssh droid@192.168.0.2

# Install Node.js 22
curl -fsSL https://deb.nodesource.com/setup_22.x | sudo bash -
sudo apt-get install -y nodejs

# Install OpenClaw
sudo npm install -g openclaw

# Install Playwright + Chromium
npx playwright install --with-deps chromium
```

### Gateway Configuration

The gateway config lives at `~/.openclaw/openclaw.json` in the VM:

```json
{
  "agents": {
    "defaults": {
      "model": { "primary": "google/gemini-3-pro-preview" },
      "workspace": "/home/droid/.openclaw/workspace"
    }
  },
  "gateway": {
    "mode": "local",
    "port": 18790,
    "bind": "lan",
    "auth": {
      "mode": "token",
      "token": "androidclaw-local-token"
    },
    "http": {
      "endpoints": {
        "chatCompletions": { "enabled": true }
      }
    }
  },
  "browser": {
    "enabled": true,
    "headless": true,
    "noSandbox": true,
    "defaultProfile": "openclaw",
    "executablePath": "/home/droid/.cache/ms-playwright/chromium-1208/chrome-linux/chrome"
  },
  "plugins": {
    "slots": { "memory": "none" },
    "entries": {},
    "allow": [],
    "deny": []
  }
}
```

### Starting the Gateway

```bash
# Set the Gemini API key and start
GEMINI_API_KEY=<your-key> nohup openclaw gateway > /tmp/gateway.log 2>&1 &

# Verify it started
tail -f /tmp/gateway.log
# Should show: "listening on ws://0.0.0.0:18790"
```

### Test from Host

```bash
# From a machine that can reach the VM (or from inside the VM itself)
curl -s -X POST http://192.168.0.2:18790/v1/chat/completions \
  -H "Authorization: Bearer androidclaw-local-token" \
  -H "Content-Type: application/json" \
  -d '{"model":"openclaw","stream":false,"messages":[{"role":"user","content":"Use your browser to go to example.com and tell me the heading."}]}'
```

## SSH Relay (for development)

The VM is accessible from the Android host at `192.168.0.2:22`. For development access from a Mac over ADB:

```bash
# On the Android device (adb shell)
while true; do
  rm -f /data/local/tmp/relay_pipe
  mkfifo /data/local/tmp/relay_pipe
  nc -l -p 2222 < /data/local/tmp/relay_pipe | nc 192.168.0.2 22 > /data/local/tmp/relay_pipe
done

# On Mac
ssh -o StrictHostKeyChecking=no -p 2222 droid@localhost
```

## Android App (Phase 1–2 Code)

The app still contains the nodejs-mobile integration from the earlier approach. Key files:

```
app/
  src/main/
    java/.../
      MainActivity.kt          # Activity with Compose UI
      NodeEngineService.kt     # Foreground service, Node.js lifecycle
      ui/MainScreen.kt         # Compose UI (status, API key, logs)
    assets/nodejs-project/
      main.js                  # Node.js entry (polyfills, env, boot)
      gateway-bundle.js        # esbuild output (gitignored, ~22MB)
    cpp/native-lib.cpp         # JNI bridge to node::Start()
  libnode/
    bin/{arch}/libnode.so      # nodejs-mobile prebuilt (gitignored)
    include/node/              # nodejs-mobile headers
scripts/
  bundle-gateway.mjs           # esbuild bundler with post-build transforms
  android-gateway-entry.ts     # Gateway entry point (bypasses CLI)
  android-native-stubs.mjs     # Native module stubs
upstream/                      # OpenClaw source (reference)
```

## Known Issues

- **SSH relay fragility**: The nc-based SSH relay only handles one connection at a time and stale processes can block port 2222. Kill stale nc processes before reconnecting.
- **Browser state**: After failed browser tool calls or gateway restarts, the browser user-data may become stale. Fix: `rm -rf ~/.openclaw/browser/openclaw/user-data` then restart the gateway.
- **DNS in VM**: The VM needs `dns.setServers()` or proper `/etc/resolv.conf` for outbound DNS. The VM's Debian default resolver works natively.
- **API key persistence**: `GEMINI_API_KEY` is set as an environment variable when starting the gateway and is not persisted across VM reboots. Must be re-set on each start.
