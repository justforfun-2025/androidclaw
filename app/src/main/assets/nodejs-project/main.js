'use strict';

const path = require('path');
const fs = require('fs');

// --- Polyfills for Node 18 (must happen before gateway-bundle is required) ---

// Node 18 doesn't have global File (added in Node 20). undici needs it.
if (typeof globalThis.File === 'undefined') {
  const { Blob } = require('buffer');
  globalThis.File = class File extends Blob {
    constructor(bits, name, options) {
      super(bits, options);
      this.name = name;
      this.lastModified = (options && options.lastModified) || Date.now();
    }
  };
}

// Intl polyfill — nodejs-mobile small-icu may not expose Intl at all.
// The gateway uses Intl.DateTimeFormat and Intl.NumberFormat for logging/display.
if (typeof globalThis.Intl === 'undefined') {
  const _stubDateTimeFormat = function(locale, options) {
    if (!(this instanceof _stubDateTimeFormat)) return new _stubDateTimeFormat(locale, options);
    this._tz = (options && options.timeZone) || 'UTC';
    this._options = options || {};
  };
  _stubDateTimeFormat.prototype.format = function(date) {
    const d = date || new Date();
    return d.toISOString();
  };
  _stubDateTimeFormat.prototype.formatToParts = function(date) {
    const d = date || new Date();
    return [
      { type: 'year', value: String(d.getUTCFullYear()) },
      { type: 'literal', value: '/' },
      { type: 'month', value: String(d.getUTCMonth() + 1).padStart(2, '0') },
      { type: 'literal', value: '/' },
      { type: 'day', value: String(d.getUTCDate()).padStart(2, '0') },
      { type: 'literal', value: ', ' },
      { type: 'hour', value: String(d.getUTCHours()).padStart(2, '0') },
      { type: 'literal', value: ':' },
      { type: 'minute', value: String(d.getUTCMinutes()).padStart(2, '0') },
      { type: 'literal', value: ':' },
      { type: 'second', value: String(d.getUTCSeconds()).padStart(2, '0') },
    ];
  };
  _stubDateTimeFormat.prototype.resolvedOptions = function() {
    return { timeZone: this._tz, locale: 'en-US' };
  };

  const _stubNumberFormat = function() {
    if (!(this instanceof _stubNumberFormat)) return new _stubNumberFormat();
  };
  _stubNumberFormat.prototype.format = function(n) {
    return String(n);
  };

  globalThis.Intl = {
    DateTimeFormat: _stubDateTimeFormat,
    NumberFormat: _stubNumberFormat,
  };
}

// ES2023 Array methods (Node 20+). Polyfill for Node 18.
if (!Array.prototype.toSorted) {
  Array.prototype.toSorted = function(cmp) { return [...this].sort(cmp); };
}
if (!Array.prototype.toReversed) {
  Array.prototype.toReversed = function() { return [...this].reverse(); };
}
if (!Array.prototype.toSpliced) {
  Array.prototype.toSpliced = function(...args) { const a = [...this]; a.splice(...args); return a; };
}
if (!Array.prototype.findLast) {
  Array.prototype.findLast = function(fn) { for (let i = this.length - 1; i >= 0; i--) { if (fn(this[i], i, this)) return this[i]; } };
}
if (!Array.prototype.findLastIndex) {
  Array.prototype.findLastIndex = function(fn) { for (let i = this.length - 1; i >= 0; i--) { if (fn(this[i], i, this)) return i; } return -1; };
}

// --- Environment setup (must happen before gateway-bundle is required) ---

const PORT = 18789;

// __dirname is /data/user/0/<pkg>/files/nodejs-project — go up one level to get filesDir.
// process.cwd() is "/" on Android, so we can't rely on it.
const filesDir = path.dirname(__dirname);

// Home directory — many upstream modules call os.homedir()
process.env.HOME = filesDir;
process.env.OPENCLAW_HOME = filesDir;

// State and config paths
const stateDir = path.join(filesDir, '.openclaw');
process.env.OPENCLAW_STATE_DIR = stateDir;
process.env.OPENCLAW_CONFIG_PATH = path.join(stateDir, 'openclaw.json');

// Skip all optional subsystems that can't run on Android
process.env.OPENCLAW_SKIP_CHANNELS = '1';
process.env.OPENCLAW_SKIP_CRON = '1';
process.env.OPENCLAW_SKIP_CANVAS_HOST = '1';
// Browser control server enabled — needed for Kiwi Browser + Chrome extension
// process.env.OPENCLAW_SKIP_BROWSER_CONTROL_SERVER = '1';
process.env.OPENCLAW_SKIP_GMAIL_WATCHER = '1';

// Disable onboarding wizard and update checks
process.env.OPENCLAW_NIX_MODE = '1';

// Production mode
process.env.NODE_ENV = 'production';

// Mark PATH as already bootstrapped to skip host-specific path scanning
process.env.OPENCLAW_PATH_BOOTSTRAPPED = '1';

// Gateway auth token — loopback only, so any value works.
// The Kotlin side uses this same token when connecting.
process.env.OPENCLAW_GATEWAY_TOKEN = 'androidclaw-local-token';

// AI provider API key — read from file written by the Android UI
const apiKeyPath = path.join(stateDir, 'api-key');
try {
  const key = fs.readFileSync(apiKeyPath, 'utf-8').trim();
  if (key) process.env.GEMINI_API_KEY = key;
} catch (_) { /* no key file yet */ }

// --- Ensure minimal config directory and file exist ---

const logsDir = path.join(stateDir, 'logs');
try {
  fs.mkdirSync(logsDir, { recursive: true });
} catch (_err) {
  // already exists
}

const configPath = process.env.OPENCLAW_CONFIG_PATH;
// Always write config to ensure it has the right settings for Android
const androidConfig = {
  agents: {
    defaults: {
      model: {
        primary: 'google/gemini-2.5-flash',
      },
    },
  },
  logging: {
    file: path.join(logsDir, 'openclaw.log'),
    level: 'info',
  },
  plugins: {
    slots: { memory: "none" },
    entries: {},
    allow: [],
    deny: [],
  },
};
fs.writeFileSync(configPath, JSON.stringify(androidConfig, null, 2), 'utf-8');

// --- Global error handling ---

process.on('uncaughtException', (err) => {
  console.error('[androidclaw] Uncaught exception:', err.stack || err.message);
});

process.on('unhandledRejection', (reason) => {
  console.error('[androidclaw] Unhandled rejection:', reason);
});

// --- DNS fix for Android ---
// Android has no /etc/resolv.conf, so Node defaults DNS to 127.0.0.1.
// Set Google Public DNS; bindProcessToNetwork in Kotlin ensures routing works.
const dns = require('dns');
try {
  dns.setServers(['8.8.8.8', '8.8.4.4']);
  console.log('[androidclaw] DNS servers set to:', dns.getServers().join(', '));
} catch (e) {
  console.error('[androidclaw] Failed to set DNS servers:', e.message);
}


// --- Load and start the gateway ---

// Keep the event loop alive while the async boot resolves.
// Without this, Node exits immediately because require() of a CJS bundle
// with top-level await returns a promise, and there are no sync handles.
const keepalive = setInterval(() => {}, 60000);

console.log('[androidclaw] Loading gateway bundle...');

const gatewayModule = require('./gateway-bundle.js');

// The bundle may export startGatewayServer directly or as a promise
// (esbuild wraps top-level await in an async IIFE for CJS).
const startGatewayServer =
  typeof gatewayModule.startGatewayServer === 'function'
    ? gatewayModule.startGatewayServer
    : null;

async function boot() {
  let startFn = startGatewayServer;

  // Handle case where the CJS module is a promise (top-level await)
  if (!startFn && gatewayModule && typeof gatewayModule.then === 'function') {
    const resolved = await gatewayModule;
    startFn = resolved.startGatewayServer;
  }

  if (typeof startFn !== 'function') {
    throw new Error(
      'gateway-bundle.js did not export startGatewayServer. ' +
        'Keys: ' + Object.keys(gatewayModule || {}).join(', ')
    );
  }

  console.log('[androidclaw] Starting gateway on port ' + PORT + '...');

  const server = await startFn(PORT, {
    bind: 'loopback',
    controlUiEnabled: false,
    openAiChatCompletionsEnabled: true,
    openResponsesEnabled: true,
  });

  // Gateway's HTTP server now keeps the event loop alive; clear the keepalive.
  clearInterval(keepalive);

  console.log('[androidclaw] Gateway started successfully');

  // Notify Kotlin side via nodejs-mobile bridge
  try {
    if (typeof bridge !== 'undefined' && bridge.channel) {
      bridge.channel.send(
        JSON.stringify({
          event: 'gateway-started',
          port: PORT,
          node: process.version,
        })
      );
    }
  } catch (_err) {
    // bridge not available outside nodejs-mobile
  }

  return server;
}

boot().catch((err) => {
  clearInterval(keepalive);
  console.error('[androidclaw] Gateway failed to start:', err.stack || err.message);

  // Notify Kotlin side of failure
  try {
    if (typeof bridge !== 'undefined' && bridge.channel) {
      bridge.channel.send(
        JSON.stringify({
          event: 'gateway-error',
          error: err.message,
        })
      );
    }
  } catch (_bridgeErr) {
    // ignore
  }
});
