'use strict';

const http = require('http');

const PORT = 18789;
const HOST = '127.0.0.1';

// Track startup time for uptime reporting
const startedAt = Date.now();

// --- HTTP Server ---

const server = http.createServer((req, res) => {
  if (req.url === '/health') {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({
      status: 'ok',
      platform: 'android',
      node: process.version,
      uptime: Math.floor((Date.now() - startedAt) / 1000),
      pid: process.pid,
    }));
    return;
  }

  res.writeHead(404, { 'Content-Type': 'text/plain' });
  res.end('Not found');
});

// --- WebSocket Server ---

// Try to load ws; if unavailable, skip WebSocket support
let WebSocketServer;
try {
  WebSocketServer = require('ws').WebSocketServer;
} catch (_err) {
  console.log('[androidclaw] ws module not available, WebSocket disabled');
}

if (WebSocketServer) {
  const wss = new WebSocketServer({ server });

  wss.on('connection', (ws) => {
    console.log('[androidclaw] WebSocket client connected');

    ws.on('message', (data) => {
      // Echo for Phase 1 — will be replaced with gateway protocol
      const msg = data.toString();
      console.log('[androidclaw] WS recv:', msg);
      ws.send(JSON.stringify({ type: 'echo', data: msg }));
    });

    ws.on('close', () => {
      console.log('[androidclaw] WebSocket client disconnected');
    });
  });
}

// --- Start listening ---

server.listen(PORT, HOST, () => {
  const msg = `[androidclaw] Gateway listening on ${HOST}:${PORT}`;
  console.log(msg);

  // Send status back to Kotlin via nodejs-mobile bridge (if available)
  try {
    if (typeof bridge !== 'undefined' && bridge.channel) {
      bridge.channel.send(JSON.stringify({
        event: 'gateway-started',
        port: PORT,
        node: process.version,
      }));
    }
  } catch (_err) {
    // bridge not available outside nodejs-mobile — ignore
  }
});

server.on('error', (err) => {
  console.error('[androidclaw] Server error:', err.message);
  if (err.code === 'EADDRINUSE') {
    console.error('[androidclaw] Port', PORT, 'already in use');
  }
});

// --- Global error handling ---

process.on('uncaughtException', (err) => {
  console.error('[androidclaw] Uncaught exception:', err.stack || err.message);
});

process.on('unhandledRejection', (reason) => {
  console.error('[androidclaw] Unhandled rejection:', reason);
});
