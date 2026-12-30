FROM node:22.20.0-bookworm-slim

WORKDIR /app

RUN npm install --no-audit --no-fund --save-exact smee-client@5.0.0 \
    && npm cache clean --force

RUN cat <<'EOF' > /app/relay.mjs
import SmeeClient from "smee-client";

const source = (process.env.SMEE_URL ?? "").trim();
const target = (process.env.SMEE_TARGET ?? "http://jenkins:8080/github-webhook/").trim();

const redact = (value) => {
  const text = typeof value === "string" ? value : (value?.message ?? String(value ?? ""));
  return source ? text.replaceAll(source, "[REDACTED]") : text;
};

if (!source) {
  console.log("SMEE_URL is not set in ci/.env.smee; smee relay is idle. Add SMEE_URL and recreate the smee container.");
  setInterval(() => {}, 1 << 30);
} else {
  let parsed;
  try {
    parsed = new URL(source);
  } catch {
    console.error("SMEE_URL is not a valid URL.");
    process.exit(1);
  }
  if (parsed.protocol !== "https:" || parsed.hostname !== "smee.io") {
    console.error("SMEE_URL must be an https://smee.io/... URL.");
    process.exit(1);
  }

  const FORWARD_HEADERS = [
    "content-type",
    "user-agent",
    "x-github-event",
    "x-github-delivery",
    "x-github-hook-id",
    "x-github-hook-installation-target-id",
    "x-github-hook-installation-target-type",
    "x-hub-signature",
    "x-hub-signature-256",
  ];

  // smee-client@5.0.0 strips trailing slashes from target URLs (causing Jenkins to
  // answer POST /github-webhook with 302 -> /github-webhook/) and forwards raw
  // smee/proxy headers that can break undici/fetch.
  const relayFetch = (url, options = {}) => {
    const nextUrl = new URL(url.toString());
    const { dispatcher: _ignored, headers: rawHeaders, ...rest } = options;
    if (nextUrl.pathname === "/github-webhook") {
      nextUrl.pathname = "/github-webhook/";
      const cleanHeaders = {};
      if (rawHeaders && typeof rawHeaders === "object") {
        for (const key of FORWARD_HEADERS) {
          if (rawHeaders[key] !== undefined && rawHeaders[key] !== null) {
            cleanHeaders[key] = String(rawHeaders[key]);
          }
        }
      }
      if (!cleanHeaders["content-type"]) {
        cleanHeaders["content-type"] = "application/json";
      }
      return globalThis.fetch(nextUrl.toString(), { ...rest, headers: cleanHeaders });
    }
    return globalThis.fetch(nextUrl.toString(), { ...rest, headers: rawHeaders });
  };

  const smee = new SmeeClient({
    source,
    target,
    fetch: relayFetch,
    logger: {
      info: (msg) => console.log("smee relay:", redact(msg)),
      error: (msg, err) => console.error("smee relay error:", redact(msg), err ? redact(err) : "", err?.cause ? redact(err.cause) : ""),
    },
  });

  console.log(`smee relay starting -> ${target} (channel URL redacted)`);
  smee.start().catch((err) => {
    console.error("smee relay start error:", redact(err), err?.cause ? redact(err.cause) : "");
  });
}
EOF

USER node

CMD ["node", "/app/relay.mjs"]
