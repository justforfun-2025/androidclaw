#!/usr/bin/env node
// Build-time script: bundles the upstream OpenClaw gateway into a single CJS file
// for deployment on Android via nodejs-mobile.

import { build } from "esbuild";
import { readFileSync, writeFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { androidNativeStubsPlugin } from "./android-native-stubs.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");
const UPSTREAM = path.join(ROOT, "upstream");

// Read upstream version for __OPENCLAW_VERSION__ define
const upstreamPkg = JSON.parse(
  readFileSync(path.join(UPSTREAM, "package.json"), "utf-8"),
);
const version = `${upstreamPkg.version}-android`;

const outfile = path.join(
  ROOT,
  "app/src/main/assets/nodejs-project/gateway-bundle.js",
);

console.log(`[bundle-gateway] Bundling OpenClaw ${version} → ${outfile}`);

try {
  const result = await build({
    entryPoints: [path.join(__dirname, "android-gateway-entry.ts")],
    bundle: true,
    format: "cjs",
    platform: "node",
    target: "node18",
    outfile,

    // ws is shipped separately in node_modules on device
    external: ["ws"],

    plugins: [androidNativeStubsPlugin()],

    define: {
      "__OPENCLAW_VERSION__": JSON.stringify(version),
    },

    // No banner needed — import.meta.url references become "" in CJS,
    // which is fine because:
    // - VERSION uses __OPENCLAW_VERSION__ (defined above) as first priority
    // - Control UI root resolution is disabled (controlUiEnabled: false)
    // - createRequire() calls with empty URL will fail gracefully

    // Keep readable for debugging; optimize later
    minify: false,
    treeShaking: true,

    // Suppress warnings about import.meta in CJS — we handle it via banner
    logLevel: "warning",
    logOverride: {
      "empty-import-meta": "silent",
    },
  });

  if (result.warnings.length > 0) {
    console.log(
      `[bundle-gateway] Completed with ${result.warnings.length} warnings`,
    );
  } else {
    console.log(`[bundle-gateway] Bundle created`);
  }

  // --- Post-build: fix Unicode property escapes for nodejs-mobile ---
  // nodejs-mobile ships small-icu which doesn't support \p{...} in regex.
  // Also, the "v" flag (Unicode Sets) requires Node 20+ and is not available.
  console.log("[bundle-gateway] Post-processing: fixing Unicode property escapes...");
  let bundle = readFileSync(outfile, "utf-8");

  // Character ranges for Unicode property names.
  // Values use single-backslash notation (as they appear in regex literals).
  // These are approximations sufficient for the gateway to function.
  const PROP = {
    // General Category: Letters
    'L': 'a-zA-Z\\u00C0-\\u024F\\u0370-\\u0377\\u0400-\\u04FF',
    'Letter': 'a-zA-Z\\u00C0-\\u024F\\u0370-\\u0377\\u0400-\\u04FF',
    'Lu': 'A-Z\\u00C0-\\u00D6\\u00D8-\\u00DE',
    'Uppercase_Letter': 'A-Z\\u00C0-\\u00D6\\u00D8-\\u00DE',
    'Ll': 'a-z\\u00DF-\\u00F6\\u00F8-\\u00FF',
    'Lowercase_Letter': 'a-z\\u00DF-\\u00F6\\u00F8-\\u00FF',
    // General Category: Numbers
    'N': '0-9',
    'Number': '0-9',
    'Nd': '0-9',
    'Decimal_Number': '0-9',
    'Nl': '\\u16EE-\\u16F0\\u2160-\\u2182',
    'Letter_Number': '\\u16EE-\\u16F0\\u2160-\\u2182',
    // General Category: Punctuation (hex escapes avoid special char issues)
    'P': '\\x21-\\x23\\x25-\\x2A\\x2C-\\x2F\\x3A\\x3B\\x3F\\x40\\x5B-\\x5D\\x5F\\x7B\\x7D\\u00A1\\u00A7\\u00AB\\u00B6\\u00B7\\u00BB\\u00BF',
    'Punctuation': '\\x21-\\x23\\x25-\\x2A\\x2C-\\x2F\\x3A\\x3B\\x3F\\x40\\x5B-\\x5D\\x5F\\x7B\\x7D\\u00A1\\u00A7\\u00AB\\u00B6\\u00B7\\u00BB\\u00BF',
    'Pc': '_\\u203F\\u2040\\u2054\\uFE33\\uFE34\\uFE4D-\\uFE4F\\uFF3F',
    'Connector_Punctuation': '_\\u203F\\u2040\\u2054',
    // General Category: Marks
    'M': '\\u0300-\\u036F\\u0483-\\u0489\\u0591-\\u05BD\\u05BF\\u05C1\\u05C2\\u05C4\\u05C5\\u05C7\\u0610-\\u061A',
    'Mark': '\\u0300-\\u036F\\u0483-\\u0489\\u0591-\\u05BD',
    // General Category: Separators
    'Z': '\\x20\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000',
    'Separator': '\\x20\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000',
    'Zs': '\\x20\\u00A0\\u1680\\u2000-\\u200A\\u202F\\u205F\\u3000',
    'Space_Separator': '\\x20\\u00A0\\u1680\\u2000-\\u200A\\u202F\\u205F\\u3000',
    // General Category: Other
    'C': '\\x00-\\x1F\\x7F-\\x9F\\xAD\\u0600-\\u0605\\u200B-\\u200F\\u2028-\\u202E\\u2060-\\u2064\\uFEFF',
    'Other': '\\x00-\\x1F\\x7F-\\x9F\\xAD\\u0600-\\u0605\\u200B-\\u200F\\u2028-\\u202E\\u2060-\\u2064\\uFEFF',
    'Cc': '\\x00-\\x1F\\x7F-\\x9F',
    'Control': '\\x00-\\x1F\\x7F-\\x9F',
    'Cf': '\\xAD\\u0600-\\u0605\\u061C\\u06DD\\u070F\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\u2066-\\u206F\\uFEFF\\uFFF9-\\uFFFB',
    'Format': '\\xAD\\u0600-\\u0605\\u061C\\u06DD\\u070F\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\u2066-\\u206F\\uFEFF\\uFFF9-\\uFFFB',
    'Cs': '\\uD800-\\uDFFF',
    'Surrogate': '\\uD800-\\uDFFF',
    // Emoji binary properties (broad approximations)
    'Emoji': '\\x23\\x2A0-9\\u00A9\\u00AE\\u200D\\u203C\\u2049\\u20E3\\u2122\\u2139\\u2194-\\u21AA\\u231A-\\u2328\\u23CF\\u23E9-\\u23FA\\u24C2\\u25AA-\\u27BF\\u2934\\u2935\\u2B05-\\u2B07\\u2B1B\\u2B1C\\u2B50\\u2B55\\u3030\\u303D\\u3297\\u3299\\uFE0F\\u{1F000}-\\u{1FAFF}',
    'Emoji_Presentation': '\\u231A\\u231B\\u23E9-\\u23F3\\u23F8-\\u23FA\\u25FD\\u25FE\\u2614\\u2615\\u2648-\\u2653\\u267F\\u2693\\u26A1\\u26AA\\u26AB\\u26BD\\u26BE\\u26C4\\u26C5\\u26CE\\u26D4\\u26EA\\u26F2\\u26F3\\u26F5\\u26FA\\u26FD\\u2702\\u2705\\u2708-\\u270D\\u270F\\u{1F000}-\\u{1FAFF}',
    'Emoji_Modifier_Base': '\\u261D\\u26F9\\u270A-\\u270D\\u{1F385}\\u{1F3C2}-\\u{1F3C4}\\u{1F3C7}\\u{1F3CA}-\\u{1F3CC}\\u{1F442}-\\u{1F4AA}\\u{1F574}\\u{1F575}\\u{1F57A}\\u{1F590}\\u{1F595}\\u{1F596}\\u{1F645}-\\u{1F64F}\\u{1F6A3}\\u{1F6B4}-\\u{1F6B6}\\u{1F6C0}\\u{1F6CC}\\u{1F90C}-\\u{1F93E}\\u{1F9B5}\\u{1F9B6}\\u{1F9B8}\\u{1F9B9}\\u{1F9BB}\\u{1F9CD}-\\u{1F9CF}\\u{1F9D1}-\\u{1F9DF}',
    'Emoji_Modifier': '\\u{1F3FB}-\\u{1F3FF}',
    'Emoji_Component': '\\x23\\x2A0-9\\u200D\\u20E3\\uFE0F\\u{1F1E6}-\\u{1F1FF}\\u{1F3FB}-\\u{1F3FF}\\u{E0020}-\\u{E007F}',
    'Extended_Pictographic': '\\u00A9\\u00AE\\u203C\\u2049\\u2122\\u2139\\u2194-\\u21AA\\u2300-\\u23FF\\u2460-\\u27BF\\u2934\\u2935\\u2B05-\\u2B07\\u2B1B\\u2B1C\\u2B50\\u2B55\\u3030\\u303D\\u3297\\u3299\\u{1F000}-\\u{1FFFF}',
    'RGI_Emoji': '\\u{1F000}-\\u{1FFFF}',
    'Default_Ignorable_Code_Point': '\\xAD\\u034F\\u061C\\u115F\\u1160\\u17B4\\u17B5\\u180B-\\u180F\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u206F\\u3164\\uFE00-\\uFE0F\\uFEFF\\uFFA0\\u{E0000}-\\u{E0FFF}',
  };

  let propCount = 0;

  // Phase 1: Replace \\p{X} (double backslash — string literal context)
  // Must run BEFORE single-backslash pass to avoid partial matching.
  bundle = bundle.replace(/\\\\p\{([A-Za-z_]+)\}/g, (_m, prop) => {
    const range = PROP[prop];
    if (!range) {
      console.warn(`  [warn] Unknown Unicode property: \\p{${prop}}`);
      return '';
    }
    propCount++;
    // Double each backslash for string-literal context
    return range.replace(/\\/g, '\\\\');
  });

  // Phase 2: Replace \p{X} (single backslash — regex literal context)
  bundle = bundle.replace(/\\p\{([A-Za-z_]+)\}/g, (_m, prop) => {
    const range = PROP[prop];
    if (!range) {
      console.warn(`  [warn] Unknown Unicode property: \\p{${prop}}`);
      return '';
    }
    propCount++;
    return range;
  });

  // Phase 3: Convert "v" regex flag to "u" (v flag requires Node 20+)
  const vFlagCount = (bundle.match(/, "v"\)/g) || []).length;
  bundle = bundle.replace(/, "v"\)/g, ', "u")');

  // Phase 4: Fix import.meta shim — esbuild outputs `import_metaN = {}`
  // which leaves .url undefined. Replace with a proper file URL from __filename.
  const metaCount = (bundle.match(/import_meta\d* = \{\}/g) || []).length;
  bundle = bundle.replace(
    /import_meta(\d*) = \{\}/g,
    'import_meta$1 = { url: require("url").pathToFileURL(__filename).href }'
  );

  writeFileSync(outfile, bundle, "utf-8");

  console.log(
    `[bundle-gateway] Replaced ${propCount} Unicode property escapes` +
    (vFlagCount > 0 ? `, converted ${vFlagCount} "v" flags to "u"` : "") +
    `, fixed ${metaCount} import.meta shims`
  );
  console.log(`[bundle-gateway] Done`);
} catch (err) {
  console.error("[bundle-gateway] Build failed:", err.message);
  process.exit(1);
}
