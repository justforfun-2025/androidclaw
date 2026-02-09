// Custom entry point for the Android gateway bundle.
// Bypasses upstream src/index.ts (which calls assertSupportedRuntime + CLI setup)
// and goes directly to the gateway server factory.
export { startGatewayServer } from "../upstream/src/gateway/server.impl.js";
