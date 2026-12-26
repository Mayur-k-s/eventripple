#!/usr/bin/env node
import { spawn } from "node:child_process";

const ALLOWED_LOCAL_HOSTS = new Set(["localhost", "127.0.0.1", "::1", "mysql"]);

function fail(msg) {
  console.error(`ERROR: ${msg}`);
  process.exit(1);
}

// Strict safety guards
if (process.env.ALLOW_DEV_SEED !== "true") {
  fail("Refusing to seed: set ALLOW_DEV_SEED=true explicitly.");
}
const dbHost = (process.env.DB_HOST || "").trim().toLowerCase();
if (!ALLOWED_LOCAL_HOSTS.has(dbHost)) {
  fail(
    `Refusing to seed: DB_HOST='${dbHost}' is not local. Allowed: ${[...ALLOWED_LOCAL_HOSTS].join(", ")}`
  );
}

function parseArg(name, fallback) {
  const idx = process.argv.indexOf(name);
  if (idx === -1) return fallback;
  const val = process.argv[idx + 1];
  if (val === undefined) fail(`Missing value for ${name}`);
  return val;
}

const totalCount = Number(parseArg("--count", "1000000"));
const batchSize = Number(parseArg("--batch", "2000"));
const prefix = String(parseArg("--prefix", "seed-v1-"));
const mysqlContainer = String(parseArg("--container", "eventripple-mysql-1"));

if (!Number.isInteger(totalCount) || totalCount <= 0) {
  fail(`Invalid --count: ${totalCount}`);
}
if (!Number.isInteger(batchSize) || batchSize <= 0 || batchSize > 10000) {
  fail(`Invalid --batch: ${batchSize} (1..10000)`);
}
if (!/^[a-zA-Z0-9_-]+$/.test(prefix)) {
  fail(`Invalid --prefix: ${prefix}`);
}

// Deterministic PRNG (Mulberry32)
function createRng(seed) {
  let a = seed >>> 0;
  return () => {
    a |= 0;
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const rng = createRng(20261226);

// ONLY billing, crm, support (uneven weights)
const SOURCES = [
  { name: "billing", weight: 50 },
  { name: "crm", weight: 30 },
  { name: "support", weight: 20 },
];

// Uneven event types per source
const TYPES_BY_SOURCE = {
  billing: [
    { name: "invoice.created", weight: 45, icon: "receipt", notable: false },
    { name: "payment.received", weight: 38, icon: "dollar", notable: false },
    { name: "invoice.sent", weight: 14, icon: "mail", notable: false },
    { name: "payment.failed", weight: 3, icon: "alert", notable: true },
  ],
  crm: [
    { name: "deal.stage_changed", weight: 45, icon: "kanban", notable: false },
    { name: "lead.created", weight: 30, icon: "user-plus", notable: false },
    { name: "account.updated", weight: 18, icon: "building", notable: false },
    { name: "deal.won", weight: 7, icon: "trophy", notable: true },
  ],
  support: [
    { name: "ticket.created", weight: 40, icon: "ticket", notable: false },
    { name: "ticket.replied", weight: 30, icon: "message", notable: false },
    { name: "ticket.status_changed", weight: 20, icon: "refresh", notable: false },
    { name: "ticket.resolved", weight: 10, icon: "check", notable: false },
  ],
};

function buildCumulative(items) {
  let sum = 0;
  return items.map((it) => {
    sum += it.weight;
    return { item: it, cum: sum };
  });
}

function pickWeighted(table) {
  const max = table[table.length - 1].cum;
  const r = rng() * max;
  for (const entry of table) {
    if (r < entry.cum) return entry.item;
  }
  return table[table.length - 1].item;
}

const sourceTable = buildCumulative(SOURCES);
const typeTables = Object.fromEntries(
  Object.entries(TYPES_BY_SOURCE).map(([s, list]) => [s, buildCumulative(list)])
);

// Uneven actors: 200 users with actor_id (power-law weight)
const FIRST_NAMES = [
  "Aarav", "Vivaan", "Aditya", "Vihaan", "Arjun", "Sai", "Reyansh", "Ayaan",
  "Krishna", "Ishaan", "Ananya", "Diya", "Saanvi", "Aanya", "Aadhya", "Pari",
  "Riya", "Myra", "Meera", "Priya", "Kavya", "Neha", "Rohan", "Vikram", "Karan",
];
const LAST_NAMES = [
  "Sharma", "Verma", "Patel", "Reddy", "Nair", "Iyer", "Gupta", "Mehta",
];
const ACTORS_WITH_ID = Array.from({ length: 200 }, (_, i) => {
  const id = `u-seed-${String(i + 1).padStart(3, "0")}`;
  const label = `${FIRST_NAMES[i % FIRST_NAMES.length]} ${LAST_NAMES[Math.floor(i / FIRST_NAMES.length) % LAST_NAMES.length]}`;
  // Uneven power-law weight: top users emit far more events
  const weight = i < 5 ? 120 : i < 20 ? 35 : i < 60 ? 10 : 3;
  return { id, label, weight };
});
const actorIdTable = buildCumulative(ACTORS_WITH_ID);

// Uneven actor-only values (actor_id IS NULL)
const ACTOR_ONLY = [
  { name: "system-billing", weight: 30 },
  { name: "auto-scheduler", weight: 25 },
  { name: "webhook-ingest", weight: 15 },
  { name: "retry-daemon", weight: 10 },
  { name: "crm-sync", weight: 8 },
  { name: "support-bot", weight: 7 },
  { name: "nightly-reconcile", weight: 5 },
];
const actorOnlyTable = buildCumulative(ACTOR_ONLY);

const SUBJECT_PREFIX = {
  billing: ["INV", "PAY"],
  crm: ["DEAL", "LEAD", "ACCT"],
  support: ["TKT"],
};

function sqlEsc(str) {
  if (str === null || str === undefined) return "NULL";
  return `'${String(str).replace(/\\/g, "\\\\").replace(/'/g, "\\'")}'`;
}

function fmtUtc(ms) {
  const d = new Date(ms);
  const pad = (n, w = 2) => String(n).padStart(w, "0");
  return (
    `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())} ` +
    `${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}:${pad(d.getUTCSeconds())}.${pad(d.getUTCMilliseconds(), 3)}`
  );
}

// Strict past window: [now - 90d, now - 60s]
const nowMs = Date.now();
const windowEndMs = nowMs - 60_000;
const windowStartMs = windowEndMs - 90 * 24 * 60 * 60 * 1000;
const windowSpanMs = windowEndMs - windowStartMs;
const maxCreatedMs = nowMs - 30_000;

console.log(
  `[seed] Starting seed: count=${totalCount}, batch=${batchSize}, prefix=${prefix}, container=${mysqlContainer}`
);
console.log(
  `[seed] Time window (UTC): ${fmtUtc(windowStartMs)} .. ${fmtUtc(windowEndMs)} (created_at <= ${fmtUtc(maxCreatedMs)})`
);
console.log(
  `[seed] Sources: billing, crm, support | Expected disk for 1M rows: ~1.5-2.5 GB`
);

const startWall = process.hrtime.bigint();

const mysqlArgs = [
  "exec",
  "-i",
  mysqlContainer,
  "sh",
  "-c",
  'exec mysql --default-character-set=utf8mb4 -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE"',
];

const proc = spawn("docker", mysqlArgs, { stdio: ["pipe", "inherit", "pipe"] });
let stderrBuf = "";
proc.stderr.on("data", (chunk) => {
  const txt = chunk.toString("utf8");
  // Hide MySQL CLI password warning noise while preserving real errors
  if (!txt.includes("Using a password on the command line interface can be insecure")) {
    stderrBuf += txt;
    process.stderr.write(txt);
  }
});

let procError = null;
proc.once("error", (err) => {
  procError = err;
});

function writeChunk(data) {
  return new Promise((resolve, reject) => {
    if (procError) return reject(procError);
    if (!proc.stdin.write(data, "utf8")) {
      proc.stdin.once("drain", resolve);
    } else {
      resolve();
    }
  });
}

async function run() {
  // Session optimizations for bulk seed (do not affect durability/schema)
  await writeChunk("SET NAMES utf8mb4;\nSET time_zone = '+00:00';\n");
  await writeChunk("SET UNIQUE_CHECKS = 1;\nSET FOREIGN_KEY_CHECKS = 1;\n");

  const usedSources = new Set();
  const usedTypes = new Set();
  const usedActorIds = new Map();
  const usedActorsOnly = new Set();

  let inserted = 0;
  while (inserted < totalCount) {
    const count = Math.min(batchSize, totalCount - inserted);
    const eventValues = [];
    const lookupPairs = [];

    for (let i = 0; i < count; i++) {
      const seq = inserted + i + 1;
      const externalId = `${prefix}${String(seq).padStart(7, "0")}`;
      const sourceObj = pickWeighted(sourceTable);
      const source = sourceObj.name;
      const typeObj = pickWeighted(typeTables[source]);
      const type = typeObj.name;

      let actor;
      let actorId;
      if (rng() < 0.85) {
        const u = pickWeighted(actorIdTable);
        actor = u.label;
        actorId = u.id;
        usedActorIds.set(actorId, actor);
      } else {
        const ao = pickWeighted(actorOnlyTable);
        actor = ao.name;
        actorId = null;
        usedActorsOnly.add(actor);
      }

      usedSources.add(source);
      usedTypes.add(type);

      const subjPrefixes = SUBJECT_PREFIX[source];
      const subjPrefix = subjPrefixes[Math.floor(rng() * subjPrefixes.length)];
      const subject = `${subjPrefix}-${100000 + Math.floor(rng() * 899999)}`;

      // Uniformly spread over 90 days; created_at = occurred_at + 0..2s capped <= now - 30s
      const occurredMs = windowStartMs + Math.floor(rng() * windowSpanMs);
      const receivedMs = Math.min(occurredMs + Math.floor(rng() * 1500), maxCreatedMs);

      const amountCents = 1000 + Math.floor(rng() * 999000);
      const amount = (amountCents / 100).toFixed(2);
      const dataJson = `{"amount":${amount},"currency":"USD","seed":true}`;

      eventValues.push(
        `(${sqlEsc(source)},${sqlEsc(externalId)},${sqlEsc(type)},${sqlEsc(actor)},${sqlEsc(actorId)},${sqlEsc(subject)},${sqlEsc(fmtUtc(occurredMs))},${sqlEsc(dataJson)},${sqlEsc(fmtUtc(receivedMs))},'PROCESSED',1,NULL)`
      );
      lookupPairs.push(`(${sqlEsc(source)},${sqlEsc(externalId)})`);
    }

    // Build CASE expressions? Even faster: insert feed_item using a temporary staging table per batch,
    // or insert activity_event then select exact matching rows via unique key (source, external_id).
    // Note: since we want created_at spread with occurred_at (NOT UTC_TIMESTAMP(3)), we derive created_at
    // directly from e.received_at (which is occurred_at + 0..1.5s, capped <= now - 30s)!
    // And icon/notable derived from type via CASE (exact 12 types, zero ambiguity).
    const sql = [
      "START TRANSACTION;",
      "INSERT INTO activity_event (source, external_id, type, actor, actor_id, subject, occurred_at, data, received_at, status, attempts, failure_reason) VALUES",
      eventValues.join(",\n") + ";",
      "INSERT INTO feed_item (occurred_at, event_id, source, type, actor, actor_id, subject, rendered_text, icon, notable, created_at)",
      "SELECT e.occurred_at, e.id, e.source, e.type, e.actor, e.actor_id, e.subject,",
      "  CONCAT(COALESCE(e.actor, '—'), ' · ', e.type, IF(e.subject IS NULL, '', CONCAT(' · ', e.subject))),",
      "  CASE e.type",
      "    WHEN 'invoice.created' THEN 'receipt'",
      "    WHEN 'payment.received' THEN 'dollar'",
      "    WHEN 'invoice.sent' THEN 'mail'",
      "    WHEN 'payment.failed' THEN 'alert'",
      "    WHEN 'deal.stage_changed' THEN 'kanban'",
      "    WHEN 'lead.created' THEN 'user-plus'",
      "    WHEN 'account.updated' THEN 'building'",
      "    WHEN 'deal.won' THEN 'trophy'",
      "    WHEN 'ticket.created' THEN 'ticket'",
      "    WHEN 'ticket.replied' THEN 'message'",
      "    WHEN 'ticket.status_changed' THEN 'refresh'",
      "    WHEN 'ticket.resolved' THEN 'check'",
      "    ELSE NULL END,",
      "  CASE WHEN e.type IN ('payment.failed', 'deal.won') THEN TRUE ELSE FALSE END,",
      "  e.received_at",
      "FROM activity_event e",
      `WHERE (e.source, e.external_id) IN (${lookupPairs.join(",")});`,
      "COMMIT;\n",
    ].join("\n");

    await writeChunk(sql);
    inserted += count;

    if (inserted % 100_000 === 0 || inserted === totalCount) {
      const elapsedSec = Number(process.hrtime.bigint() - startWall) / 1e9;
      const rate = Math.round(inserted / Math.max(elapsedSec, 0.001));
      console.log(`[seed] Progress: ${inserted.toLocaleString()} / ${totalCount.toLocaleString()} (${elapsedSec.toFixed(1)}s, ${rate.toLocaleString()} rows/s)`);
    }
  }

  // Upsert feed_facet without overwriting existing labels
  const facetValues = [];
  for (const s of [...usedSources].sort()) {
    facetValues.push(`('source',${sqlEsc(s)},NULL)`);
  }
  for (const t of [...usedTypes].sort()) {
    facetValues.push(`('type',${sqlEsc(t)},NULL)`);
  }
  for (const [id, label] of [...usedActorIds.entries()].sort((a, b) => a[0].localeCompare(b[0]))) {
    facetValues.push(`('actor_id',${sqlEsc(id)},${sqlEsc(label)})`);
  }
  for (const a of [...usedActorsOnly].sort()) {
    facetValues.push(`('actor',${sqlEsc(a)},${sqlEsc(a)})`);
  }

  if (facetValues.length > 0) {
    await writeChunk(
      "START TRANSACTION;\n" +
        "INSERT INTO feed_facet (kind, value, label) VALUES\n" +
        facetValues.join(",\n") +
        "\nON DUPLICATE KEY UPDATE label = COALESCE(feed_facet.label, VALUES(label));\n" +
        "COMMIT;\n"
    );
  }

  proc.stdin.end();
  const exitCode = await new Promise((resolve) => proc.once("close", resolve));
  const totalSec = Number(process.hrtime.bigint() - startWall) / 1e9;

  if (exitCode !== 0) {
    fail(`mysql exited with code ${exitCode}. ${stderrBuf}`);
  }

  console.log(
    `[seed] Done: ${totalCount.toLocaleString()} events + feed_items + ${facetValues.length} facets in ${totalSec.toFixed(2)}s (${Math.round(totalCount / Math.max(totalSec, 0.001)).toLocaleString()} rows/s)`
  );
}

run().catch((err) => fail(err.stack || String(err)));
