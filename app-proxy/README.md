# AndroidClaw Proxy

HTTP proxy server for Android that exposes device control APIs (screenshots, input injection, app launching) to the AVF Linux VM running OpenClaw.

## API

| Method | Path | Description |
|--------|------|-------------|
| `GET` | `/health` | Server health check |
| `GET` | `/screenshot` | Capture screen (query: `format`, `quality`, `scale`) |
| `GET` | `/device/info` | Device model, screen dimensions |
| `POST` | `/input/tap` | Tap at coordinates `{"x":540,"y":1200}` |
| `POST` | `/input/swipe` | Swipe `{"startX":..,"startY":..,"endX":..,"endY":..,"durationMs":300}` |
| `POST` | `/input/longpress` | Long press `{"x":540,"y":1200,"durationMs":1000}` |
| `POST` | `/input/key` | Key event `{"keyCode":4}` |
| `POST` | `/input/text` | Type text `{"text":"hello"}` |
| `POST` | `/app/launch` | Launch app `{"packageName":"com.example.app"}` |
| `GET` | `/app/list` | List installed launchable apps |

## Build & Deploy

The app must be installed as a privileged system app (`/system/priv-app/`) with shell UID to access `screencap` and `input` commands. It must be signed with the AOSP platform key.

### 1. Build

```bash
cd app-proxy
JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew assembleDebug
```

### 2. Sign with platform key

Download AOSP test keys (one-time):
```bash
mkdir -p /tmp/aosp-keys
curl -sL "https://android.googlesource.com/platform/build/+/refs/heads/main/target/product/security/platform.x509.pem?format=TEXT" | base64 -d > /tmp/aosp-keys/platform.x509.pem
curl -sL "https://android.googlesource.com/platform/build/+/refs/heads/main/target/product/security/platform.pk8?format=TEXT" | base64 -d > /tmp/aosp-keys/platform.pk8
```

Sign the APK:
```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17 \
  $ANDROID_SDK/build-tools/36.1.0/apksigner sign \
  --key /tmp/aosp-keys/platform.pk8 \
  --cert /tmp/aosp-keys/platform.x509.pem \
  --out /tmp/androidclaw-proxy-platform-signed.apk \
  app/build/outputs/apk/debug/app-debug.apk
```

### 3. Install to priv-app

```bash
adb root
adb remount
adb shell mkdir -p /system/priv-app/AndroidClawProxy
adb push /tmp/androidclaw-proxy-platform-signed.apk /system/priv-app/AndroidClawProxy/AndroidClawProxy.apk
adb shell chmod 644 /system/priv-app/AndroidClawProxy/AndroidClawProxy.apk
```

### 4. Add SELinux context (one-time)

The shell UID requires an `seapp_contexts` entry, otherwise the app crashes with `selinux_android_setcontext failed`:

```bash
adb remount
adb shell "echo 'user=shell seinfo=platform domain=shell name=ai.openclaw.androidclaw.proxy type=shell_data_file' >> /system/etc/selinux/plat_seapp_contexts"
```

### 5. Reboot & launch

```bash
adb reboot
# Wait for boot...
adb root
adb forward tcp:18791 tcp:18791
# After first install/update, clear stopped state:
adb shell cmd package compile --reset ai.openclaw.androidclaw.proxy
adb shell am start -a android.intent.action.MAIN -n ai.openclaw.androidclaw.proxy/.MainActivity
```

### Updating

After code changes, repeat steps 1-3 and reboot. The SELinux context (step 4) only needs to be added once. The `compile --reset` (step 5) is needed after each priv-app update to clear the stopped state.

## Usage from VM

```bash
curl http://192.168.0.1:18791/health
curl -o /tmp/screen.png http://192.168.0.1:18791/screenshot
curl -o /tmp/half.jpg "http://192.168.0.1:18791/screenshot?format=jpeg&quality=70&scale=0.5"
curl -X POST -H 'Content-Type: application/json' -d '{"x":540,"y":1200}' http://192.168.0.1:18791/input/tap
curl http://192.168.0.1:18791/app/list
```

## Key Details

- **Port**: 18791
- **UID**: Runs as `shell` (UID 2000) via `sharedUserId="android.uid.shell"`
- **Direct boot**: `directBootAware="true"` — works before screen unlock
- **Server**: Ktor CIO 3.2.3, pure Kotlin coroutine-based
- **Screenshot**: `screencap -p` (requires shell UID)
- **Input**: `input tap/swipe/keyevent/text` commands (require shell UID)

## Troubleshooting

- **"Activity does not exist" after reboot** — Run `cmd package compile --reset ai.openclaw.androidclaw.proxy` to clear the stopped state. System apps installed fresh are marked stopped by default.
- **"Signature mismatch for shared user"** boot loop — The APK was not signed with the platform key. Boot into recovery, `adb root && adb remount`, remove `/system/priv-app/AndroidClawProxy/`, and reboot.
- **"selinux_android_setcontext failed"** crash — Missing `seapp_contexts` entry. Add it per step 4 above.
- **"screencap returned empty output"** — App is not running as shell UID. Verify with `ps -A | grep ai.openclaw` — should show `shell` not `u0_aXXX`.
- **"INJECT_EVENTS permission"** — Same as above; `input` commands require shell UID.
- **Server stops responding after multiple Start taps** — The service guards against double server creation, but force-stop and relaunch if needed.
