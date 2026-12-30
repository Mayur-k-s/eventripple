FROM node:22.20.0-bookworm-slim

WORKDIR /app

RUN npm install --no-audit --no-fund --save-exact smee-client@5.0.0 \
    && npm cache clean --force

RUN cat <<'EOF' > /app/relay.mjs
import SmeeClient from "smee-client";

const source = (process.env.SMEE_URL ?? "").trim();
const target = (process.env.SMEE_TARGET ?? "http://jenkins:8080/github-webhook/").trim();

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

  const smee = new SmeeClient({
    source,
    target,
    logger: {
      info: () => {},
      error: (msg) => console.error("smee relay error:", typeof msg === "string" ? msg.replaceAll(source, "[REDACTED]") : "request failed"),
    },
  });

  console.log(`smee relay starting -> ${target} (channel URL redacted)`);
  smee.start();
}
EOF

USER node

CMD ["node", "/app/relay.mjs"]
