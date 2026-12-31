#!/usr/bin/env node
import crypto from "node:crypto";

const secret = process.env.JWT_SECRET;
if (!secret || Buffer.byteLength(secret, "utf8") < 32) {
  console.error("JWT_SECRET must be set and at least 32 bytes long.");
  process.exit(1);
}

const args = process.argv.slice(2);
const target = args[0] || "all";
const ttlSeconds = Number(process.env.JWT_TTL_SECONDS || 86400);

if (!Number.isFinite(ttlSeconds) || ttlSeconds <= 0) {
  console.error("JWT_TTL_SECONDS must be a positive number.");
  process.exit(1);
}

const presets = {
  admin: { sub: "admin-user", roles: ["ADMIN"] },
  user: { sub: "viewer-user", roles: ["USER"] },
  billing: { sub: "billing", roles: ["SERVICE"] },
  crm: { sub: "crm", roles: ["SERVICE"] },
  support: { sub: "support", roles: ["SERVICE"] },
  mail: { sub: "mail", roles: ["SERVICE"] },
  hr: { sub: "hr", roles: ["SERVICE"] },
};

function base64Url(input) {
  return Buffer.from(input)
    .toString("base64")
    .replaceAll("+", "-")
    .replaceAll("/", "_")
    .replaceAll("=", "");
}

function sign(sub, roles) {
  const now = Math.floor(Date.now() / 1000);
  const header = base64Url(JSON.stringify({ alg: "HS256", typ: "JWT" }));
  const payload = base64Url(
    JSON.stringify({ sub, roles, iat: now, exp: now + Math.floor(ttlSeconds) })
  );
  const signingInput = `${header}.${payload}`;
  const signature = crypto
    .createHmac("sha256", secret)
    .update(signingInput)
    .digest("base64")
    .replaceAll("+", "-")
    .replaceAll("/", "_")
    .replaceAll("=", "");
  return `${signingInput}.${signature}`;
}

if (target === "all") {
  for (const [name, spec] of Object.entries(presets)) {
    console.log(`${name}=${sign(spec.sub, spec.roles)}`);
  }
} else if (presets[target]) {
  console.log(sign(presets[target].sub, presets[target].roles));
} else {
  console.error(`Unknown token name '${target}'. Use one of: all, ${Object.keys(presets).join(", ")}`);
  process.exit(1);
}
