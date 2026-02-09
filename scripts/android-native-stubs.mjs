// esbuild plugin: stub out native/incompatible modules for Android + override runtime guard
import path from "node:path";

/** Modules that cannot run on Android — provide throw-on-use or no-op stubs. */
const STUB_MODULES = new Map([
  // --- Native addons ---
  [
    "sharp",
    `module.exports = new Proxy({}, { get(_, k) { if (k === '__esModule') return false; throw new Error("sharp is not available on Android"); } });`,
  ],
  [
    "@lydell/node-pty",
    `module.exports = { spawn() { throw new Error("node-pty is not available on Android"); } };`,
  ],
  [
    "@napi-rs/canvas",
    `module.exports = new Proxy({}, { get(_, k) { if (k === '__esModule') return false; throw new Error("@napi-rs/canvas is not available on Android"); } });`,
  ],
  [
    "node-llama-cpp",
    `module.exports = new Proxy({}, { get(_, k) { if (k === '__esModule') return false; throw new Error("node-llama-cpp is not available on Android"); } });`,
  ],

  // --- Browser automation (minimal CDP-over-WebSocket shim for extension relay) ---
  [
    "playwright-core",
    `const WebSocket = require("ws");
const EventEmitter = require("events");
const http = require("http");

class CdpSession extends EventEmitter {
  constructor(ws) { super(); this._ws = ws; this._id = 1; this._pending = new Map(); }
  async send(method, params) {
    return new Promise((resolve, reject) => {
      const id = this._id++;
      this._pending.set(id, { resolve, reject });
      this._ws.send(JSON.stringify({ id, method, params: params || {} }));
      setTimeout(() => { if (this._pending.has(id)) { this._pending.delete(id); reject(new Error("CDP timeout: " + method)); } }, 30000);
    });
  }
  _onMessage(msg) {
    try {
      const data = JSON.parse(msg);
      if (data.id && this._pending.has(data.id)) {
        const p = this._pending.get(data.id);
        this._pending.delete(data.id);
        if (data.error) p.reject(new Error(data.error.message || JSON.stringify(data.error)));
        else p.resolve(data.result);
      } else if (data.method) {
        this.emit(data.method, data.params);
      }
    } catch (_) {}
  }
  async detach() {}
}

class CdpPage extends EventEmitter {
  constructor(session, info) {
    super();
    this._session = session;
    this._info = info;
    this._ctx = null;
  }
  url() { return this._info.url || ""; }
  async title() { return this._info.title || ""; }
  async goto(url, opts) { await this._session.send("Page.navigate", { url }); }
  async bringToFront() { await this._session.send("Page.bringToFront"); }
  async close() {}
  context() { return this._ctx; }
}

class CdpContext extends EventEmitter {
  constructor(pages) { super(); this._pages = pages; pages.forEach(p => p._ctx = this); }
  pages() { return this._pages; }
  async newPage() { throw new Error("newPage not supported"); }
  async newCDPSession(page) { return page._session; }
}

class CdpBrowser extends EventEmitter {
  constructor(ws, session, ctxs) { super(); this._ws = ws; this._session = session; this._contexts = ctxs; }
  contexts() { return this._contexts; }
  async close() { this._ws.close(); }
}

async function fetchJson(url, timeout) {
  return new Promise((resolve, reject) => {
    const req = http.get(url, { timeout }, (res) => {
      let d = "";
      res.on("data", c => d += c);
      res.on("end", () => { try { resolve(JSON.parse(d)); } catch(e) { reject(e); } });
    });
    req.on("error", reject);
    req.on("timeout", () => { req.destroy(); reject(new Error("timeout")); });
  });
}

const chromium = {
  async connectOverCDP(endpoint, opts) {
    const timeout = (opts && opts.timeout) || 10000;
    const headers = (opts && opts.headers) || {};

    // Get target list from relay HTTP endpoint
    let httpBase = endpoint.replace(/^ws/, "http").replace(/\\/cdp.*$/, "").replace(/\\/$/, "");
    let targets = [];
    try { targets = await fetchJson(httpBase + "/json/list", timeout); } catch(_) {}

    // Connect WebSocket to /cdp endpoint
    let wsUrl = endpoint;
    if (!wsUrl.includes("/cdp")) {
      wsUrl = endpoint.replace(/^http/, "ws").replace(/\\/$/, "") + "/cdp";
    }
    if (wsUrl.startsWith("http")) wsUrl = wsUrl.replace(/^http/, "ws");

    const ws = await new Promise((resolve, reject) => {
      const s = new WebSocket(wsUrl, { headers, handshakeTimeout: timeout });
      s.on("open", () => resolve(s));
      s.on("error", reject);
      setTimeout(() => reject(new Error("WS connect timeout")), timeout);
    });

    const session = new CdpSession(ws);
    ws.on("message", (msg) => session._onMessage(msg.toString()));
    ws.on("close", () => browser.emit("disconnected"));

    // Create page objects from targets
    const pages = targets
      .filter(t => t.type === "page")
      .map(t => new CdpPage(session, t));

    if (pages.length === 0) {
      pages.push(new CdpPage(session, { url: "", title: "" }));
    }

    const ctx = new CdpContext(pages);
    const browser = new CdpBrowser(ws, session, [ctx]);
    return browser;
  },
  async launch() { throw new Error("playwright launch is not available on Android"); },
};
module.exports = { chromium, devices: {} };`,
  ],

  // --- File watcher (stub watch → inert EventEmitter) ---
  [
    "chokidar",
    `const EventEmitter = require("events");
class InertWatcher extends EventEmitter { close() { return Promise.resolve(); } unwatch() {} }
const chokidar = { watch() { return new InertWatcher(); } };
module.exports = chokidar;
module.exports.default = chokidar;`,
  ],

  // --- mDNS / Bonjour ---
  [
    "@homebridge/ciao",
    `module.exports = {
  getResponder() {
    return {
      createService() { return { on() { return this; }, advertise() { return Promise.resolve(); }, end() { return Promise.resolve(); }, destroy() {} }; },
      shutdown() { return Promise.resolve(); },
    };
  },
  Protocol: { TCP: "tcp", UDP: "udp" },
};`,
  ],

  // --- Unix PAM auth ---
  [
    "authenticate-pam",
    `module.exports = function authenticate() { throw new Error("PAM auth is not available on Android"); };`,
  ],

  // --- DOM implementation (uses Unicode property escapes unsupported on small-icu) ---
  [
    "linkedom",
    `module.exports = { parseHTML() { return { document: {} }; } };`,
  ],

  // --- Markdown parser (contains \p{L}/\p{P} Unicode regex literals) ---
  ["marked", `module.exports = {};`],

  // --- TUI framework (not needed for headless gateway server) ---
  [
    "@mariozechner/pi-tui",
    `const C = class { addChild() {} };
module.exports = {
  Container: C, Editor: C, Markdown: C, Spacer: C, Text: C, Box: C,
  Input: C, SelectList: C, Key: { alt: () => '', ctrl: () => '', shift: () => '', escape: '' },
  matchesKey: () => false, App: C, Screen: C, Theme: C,
};`,
  ],
  // --- Image processing (native addon) ---
  [
    "@silvia-odwyer/photon-node",
    `module.exports = new Proxy({}, { get(_, k) { if (k === '__esModule') return false; throw new Error("photon-node is not available on Android"); } });`,
  ],

  // --- Discord API types (provides empty exports so Object.entries() doesn't crash) ---
  [
    "discord-api-types/v10",
    `module.exports = { ChannelType: {}, Routes: new Proxy({}, { get() { return () => ""; } }), PermissionFlagsBits: {}, GatewayIntentBits: {} };`,
  ],

  // --- Channel SDK packages (all skipped via OPENCLAW_SKIP_CHANNELS) ---
  [
    "@buape/carbon",
    `const C = class {};
module.exports = {
  MessageCreateListener: C, MessageReactionAddListener: C, MessageReactionRemoveListener: C,
  PresenceUpdateListener: C, Command: C, Button: C, Row: C, Client: C, RequestClient: C,
  RateLimitError: C, ChannelType: {}, MessageType: {},
};`,
  ],
  ["@slack/bolt", `module.exports = {};`],
  ["@slack/web-api", `module.exports = {};`],
  ["grammy", `module.exports = {};`],
  ["@grammyjs/runner", `module.exports = {};`],
  ["@grammyjs/transformer-throttler", `module.exports = {};`],
  ["@line/bot-sdk", `module.exports = {};`],
  ["@larksuiteoapi/node-sdk", `module.exports = {};`],
  ["@whiskeysockets/baileys", `module.exports = {};`],

  // --- Express (used only by skipped subsystems: browser control, media server) ---
  [
    "express",
    `function express() {
  const app = function(req, res) {};
  app.use = () => app; app.get = () => app; app.post = () => app;
  app.put = () => app; app.delete = () => app; app.patch = () => app;
  app.listen = (port, cb) => { if (cb) cb(); return { close(cb2) { if (cb2) cb2(); } }; };
  app.set = () => app; app.enable = () => app; app.disable = () => app;
  app.static = () => (req, res, next) => next();
  return app;
}
express.Router = () => { const r = {}; r.use = () => r; r.get = () => r; r.post = () => r; r.put = () => r; r.delete = () => r; return r; };
express.json = () => (req, res, next) => next();
express.urlencoded = () => (req, res, next) => next();
express.static = () => (req, res, next) => next();
module.exports = express;
module.exports.default = express;`,
  ],

  // --- PDF parsing ---
  [
    "pdfjs-dist/legacy/build/pdf.mjs",
    `export function getDocument() { throw new Error("pdfjs-dist is not available on Android"); }`,
  ],
]);

/** Build a set of exact-match and prefix-match module names for quick lookup. */
const STUB_EXACT = new Set(STUB_MODULES.keys());
const STUB_PREFIXES = ["@grammyjs/", "@mariozechner/pi-tui", "pdfjs-dist", "discord-api-types"];

function matchesStub(id) {
  if (STUB_EXACT.has(id)) return id;
  for (const prefix of STUB_PREFIXES) {
    if (id.startsWith(prefix)) return id;
  }
  return null;
}

/**
 * Returns an esbuild plugin that:
 * 1. Stubs out native/incompatible modules with inline JS.
 * 2. Replaces the runtime-guard module with no-ops.
 */
export function androidNativeStubsPlugin() {
  return {
    name: "android-native-stubs",
    setup(build) {
      // --- Module stubs ---
      build.onResolve({ filter: /.*/ }, (args) => {
        if (args.kind === "entry-point") return null;
        const matched = matchesStub(args.path);
        if (matched) {
          return {
            path: matched,
            namespace: "android-stub",
          };
        }
        return null;
      });

      build.onLoad({ filter: /.*/, namespace: "android-stub" }, (args) => {
        const stub = STUB_MODULES.get(args.path);
        if (stub) {
          return { contents: stub, loader: "js" };
        }
        // Fallback for prefix-matched modules (e.g. @grammyjs/*, pdfjs-dist/*)
        // Use a Proxy so property access returns {} instead of undefined
        return {
          contents: `module.exports = new Proxy({}, { get(_, k) { if (k === '__esModule') return false; return {}; } });`,
          loader: "js",
        };
      });

      // --- Unicode property escape rewriting ---
      // nodejs-mobile ships small-icu which doesn't support \p{L} etc.
      // in regex literals. Rewrite all upstream .ts/.js files globally.
      build.onLoad(
        { filter: /upstream[\\/]src[\\/].*\.(ts|js)$/ },
        async (args) => {
          const fs = await import("node:fs");
          let contents;
          try {
            contents = fs.readFileSync(args.path, "utf-8");
          } catch {
            return null;
          }

          if (!contents.includes("\\p{")) return null;

          let modified = contents;

          // \p{L} or \p{Letter} → a-zA-Z\u00C0-\u024F\u0400-\u04FF
          modified = modified.replace(
            /\\p\{L(?:etter)?\}/g,
            "a-zA-Z\\u00C0-\\u024F\\u0400-\\u04FF",
          );
          // \p{N} or \p{Number} → 0-9
          modified = modified.replace(/\\p\{N(?:umber)?\}/g, "0-9");
          // \p{Nl} (Letter number) → \u16EE-\u16F0\u2160-\u2182
          modified = modified.replace(/\\p\{Nl\}/g, "\\u16EE-\\u16F0\\u2160-\\u2182");
          // \p{Nd} (Decimal digit) → 0-9
          modified = modified.replace(/\\p\{Nd\}/g, "0-9");
          // \p{sc=Deva} → Devanagari block
          modified = modified.replace(/\\p\{sc=Deva\}/g, "\\u0900-\\u097F");
          // \p{sc=Thai} → Thai block
          modified = modified.replace(/\\p\{sc=Thai\}/g, "\\u0E00-\\u0E7F");

          if (modified === contents) return null;

          return {
            contents: modified,
            loader: args.path.endsWith(".ts") ? "ts" : "js",
          };
        },
      );

      // --- Runtime guard override ---
      // Match any resolution of src/infra/runtime-guard (with .ts, .js, or no ext)
      build.onLoad(
        { filter: /src[\\/]infra[\\/]runtime-guard\.(ts|js)$/ },
        () => {
          return {
            contents: `
export function parseSemver() { return { major: 99, minor: 0, patch: 0 }; }
export function isAtLeast() { return true; }
export function detectRuntime() { return { kind: "node", version: process.versions.node, execPath: process.execPath, pathEnv: process.env.PATH || "" }; }
export function runtimeSatisfies() { return true; }
export function isSupportedNodeVersion() { return true; }
export function assertSupportedRuntime() {}
`,
            loader: "ts",
          };
        },
      );
    },
  };
}
