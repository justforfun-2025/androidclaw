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
| Auto-start | systemd service (`openclaw-gateway.service`) |

## Endpoints

| Endpoint | Status | Notes |
|----------|--------|-------|
| `POST /v1/chat/completions` | Working | Text chat with tool use |
| WebSocket `/` | Working | Internal gateway protocol |
| Browser tool | Working | Playwright navigates real pages in Chromium |

## Setup

### Step 1: Install the Linux VM on Android (AVF)

Android 15 QPR2+ on Pixel 9 includes a built-in **Linux Terminal app** powered by the [Android Virtualization Framework (AVF)](https://source.android.com/docs/core/virtualization). It runs a full Debian arm64 VM under a pKVM hardware hypervisor.

```bash
# Enable the Terminal app (hidden by default)
adb shell pm enable com.android.virt.terminal
adb shell pm grant com.android.virt.terminal android.permission.POST_NOTIFICATIONS
```

Open the **Terminal** app on the device and tap **Install** to download the ~565MB Debian image. After boot, you get a `droid` user in a full Linux shell.

```bash
# Inside the VM terminal — install SSH server
sudo apt install -y openssh-server
sudo passwd droid   # set password (e.g. 1234)

# Verify the VM's bridge IP
ip addr show
# → 192.168.0.2 on avf_tap_fixed
```

The VM automatically gets `192.168.0.2` on the `avf_tap_fixed` bridge network. The Android host is `192.168.0.1`. DNS resolves via the host's dnsmasq at `192.168.0.1:53`.

### Step 2: Set up SSH relay for remote development

The VM is only reachable from the Android host (192.168.0.2). To run commands from a Mac (where Claude Code runs), we set up an nc-based SSH relay through ADB:

```bash
# On Mac: get root access for pipe management
adb root

# On Mac: deploy the relay script to the device
adb shell "cat > /data/local/tmp/relay_loop.sh << 'ENDSCRIPT'
#!/system/bin/sh
while true; do
  rm -f /data/local/tmp/rp
  mkfifo /data/local/tmp/rp
  nc -l -p 2222 < /data/local/tmp/rp | nc 192.168.0.2 22 > /data/local/tmp/rp 2>/dev/null
done
ENDSCRIPT"

# On Mac: start the relay
adb shell "nohup sh /data/local/tmp/relay_loop.sh >/dev/null 2>&1 &"
adb forward tcp:2222 tcp:2222

# On Mac: test SSH to the VM
ssh -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -p 2222 droid@localhost "echo ok"
```

This gives Claude Code (running on the Mac) a direct SSH tunnel into the VM. The relay recreates the pipe on each iteration so it handles multiple consecutive connections.

### Step 3: Install OpenClaw in the VM (via Claude Code)

With the SSH relay working, all remaining setup was done by Claude Code generating and executing commands over SSH. Claude Code ran these commands through the relay:

```bash
# Install Node.js 22
ssh -p 2222 droid@localhost "curl -fsSL https://deb.nodesource.com/setup_22.x | sudo bash - && sudo apt-get install -y nodejs"

# Install OpenClaw globally
ssh -p 2222 droid@localhost "sudo npm install -g openclaw"

# Install Playwright + Chromium with system dependencies
ssh -p 2222 droid@localhost "npx playwright install --with-deps chromium"

# Write the gateway configuration
ssh -p 2222 droid@localhost "mkdir -p ~/.openclaw && cat > ~/.openclaw/openclaw.json << 'EOF'
{
  \"agents\": {
    \"defaults\": {
      \"model\": { \"primary\": \"google/gemini-3-pro-preview\" },
      \"workspace\": \"/home/droid/.openclaw/workspace\"
    }
  },
  \"gateway\": {
    \"mode\": \"local\",
    \"port\": 18790,
    \"bind\": \"lan\",
    \"auth\": { \"mode\": \"token\", \"token\": \"androidclaw-local-token\" },
    \"http\": { \"endpoints\": { \"chatCompletions\": { \"enabled\": true } } }
  },
  \"browser\": {
    \"enabled\": true,
    \"headless\": true,
    \"noSandbox\": true,
    \"defaultProfile\": \"openclaw\",
    \"executablePath\": \"/home/droid/.cache/ms-playwright/chromium-1208/chrome-linux/chrome\"
  },
  \"plugins\": { \"slots\": { \"memory\": \"none\" }, \"entries\": {}, \"allow\": [], \"deny\": [] }
}
EOF"

# Store the Gemini API key (persists across reboots)
ssh -p 2222 droid@localhost "cat > ~/.openclaw/env << 'EOF'
GEMINI_API_KEY=<your-key>
EOF
chmod 600 ~/.openclaw/env"

# Install the systemd service for auto-start
ssh -p 2222 droid@localhost "sudo tee /etc/systemd/system/openclaw-gateway.service > /dev/null << 'EOF'
[Unit]
Description=OpenClaw AI Gateway
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
User=droid
WorkingDirectory=/home/droid
EnvironmentFile=/home/droid/.openclaw/env
ExecStart=/usr/bin/openclaw gateway
Restart=on-failure
RestartSec=5
StandardOutput=append:/tmp/gateway.log
StandardError=append:/tmp/gateway.log

[Install]
WantedBy=multi-user.target
EOF"

# Enable and start
ssh -p 2222 droid@localhost "sudo systemctl daemon-reload && sudo systemctl enable --now openclaw-gateway"

# Verify it started
ssh -p 2222 droid@localhost "sudo systemctl status openclaw-gateway --no-pager"
# Should show: Active: active (running)
ssh -p 2222 droid@localhost "tail -5 /tmp/gateway.log"
# Should show: "listening on ws://0.0.0.0:18790"
```

The gateway now starts automatically whenever the VM boots (i.e. when the Terminal app is opened). No need to manually run `nohup openclaw gateway &` on each reboot.

Claude Code iterated through troubleshooting (browser stale state, model latency, config tuning) by repeatedly running commands over this same SSH relay — reading logs, editing config, restarting the gateway, and testing with curl requests, all autonomously.

### Step 4: Test the browser tool

```bash
# From inside the VM (via SSH relay)
ssh -p 2222 droid@localhost "curl -s --max-time 120 -X POST http://127.0.0.1:18790/v1/chat/completions \
  -H 'Authorization: Bearer androidclaw-local-token' \
  -H 'Content-Type: application/json' \
  -d '{\"model\":\"openclaw\",\"stream\":false,\"messages\":[{\"role\":\"user\",\"content\":\"Use your browser to go to example.com and tell me the heading.\"}]}'"

# Expected: {"choices":[{"message":{"content":"The heading on the page is \"Example Domain\"."}}]}
```

## Project Structure

```
README.md                        # This file
HACKATHON.md                     # Hackathon submission summary
vm/
  openclaw-gateway.service       # systemd service for auto-starting the gateway
upstream/                        # OpenClaw source (reference)
app-nodejs-mobile/               # Archived Phase 1–2 code (nodejs-mobile approach)
  app/
    src/main/
      java/.../
        MainActivity.kt         # Activity with Compose UI
        NodeEngineService.kt    # Foreground service, Node.js lifecycle
        ui/MainScreen.kt        # Compose UI (status, API key, logs)
      assets/nodejs-project/
        main.js                 # Node.js entry (polyfills, env, boot)
        gateway-bundle.js       # esbuild output (gitignored, ~22MB)
      cpp/native-lib.cpp        # JNI bridge to node::Start()
    libnode/
      bin/{arch}/libnode.so     # nodejs-mobile prebuilt (gitignored)
      include/node/             # nodejs-mobile headers
  scripts/
    bundle-gateway.mjs          # esbuild bundler with post-build transforms
    android-gateway-entry.ts    # Gateway entry point (bypasses CLI)
    android-native-stubs.mjs    # Native module stubs
  build.gradle.kts / gradlew    # Android build system
```

## Known Issues

- **SSH relay fragility**: The nc-based SSH relay only handles one connection at a time and stale processes can block port 2222. Kill stale nc processes before reconnecting.
- **Browser state**: After failed browser tool calls or gateway restarts, the browser user-data may become stale. Fix: `rm -rf ~/.openclaw/browser/openclaw/user-data` then restart the gateway.
- **DNS in VM**: The VM needs `dns.setServers()` or proper `/etc/resolv.conf` for outbound DNS. The VM's Debian default resolver works natively.
- **API key persistence**: `GEMINI_API_KEY` is stored in `~/.openclaw/env` and loaded by the systemd service. Update the file to change the key.
