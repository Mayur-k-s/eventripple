#!/usr/bin/env node
// Non-destructively reads messages currently in eventripple.events.dlq.parking
// via RabbitMQ's management HTTP API (ackmode=ack_requeue_true) and imports them
// into MySQL's failed_event table when --apply is passed. Default is --dry-run.

import { execFileSync } from "node:child_process";

const apply = process.argv.includes("--apply");
const mgmtPort = process.env.RABBITMQ_MANAGEMENT_PORT || "15672";
const rabbitUser = process.env.RABBITMQ_USER;
const rabbitPassword = process.env.RABBITMQ_PASSWORD;
const dbName = process.env.DB_NAME || "eventripple";
const dbUser = process.env.DB_USER;
const dbPassword = process.env.DB_PASSWORD;
const mysqlContainer = process.env.MYSQL_CONTAINER || "eventripple-mysql-1";
const queueName = "eventripple.events.dlq.parking";

if (!rabbitUser || !rabbitPassword) {
  console.error("Set RABBITMQ_USER and RABBITMQ_PASSWORD (source .env first).");
  process.exit(1);
}
if (apply && (!dbUser || !dbPassword)) {
  console.error("Set DB_USER and DB_PASSWORD when using --apply (source .env first).");
  process.exit(1);
}

const auth = Buffer.from(`${rabbitUser}:${rabbitPassword}`).toString("base64");
const res = await fetch(
  `http://127.0.0.1:${mgmtPort}/api/queues/%2F/${encodeURIComponent(queueName)}/get`,
  {
    method: "POST",
    headers: {
      Authorization: `Basic ${auth}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      count: 1000,
      ackmode: "ack_requeue_true",
      encoding: "auto",
    }),
  }
);

if (!res.ok) {
  console.error(`Failed to read ${queueName}: HTTP ${res.status}`);
  process.exit(1);
}

const messages = await res.json();
console.log(`Found ${messages.length} message(s) in ${queueName} (left requeued in RabbitMQ).`);
if (messages.length === 0) {
  process.exit(0);
}

function sqlEscape(value) {
  return `'${String(value).replace(/\\/g, "\\\\").replace(/'/g, "\\'")}'`;
}

for (const msg of messages) {
  const payload = String(msg.payload ?? "").trim();
  const parsedId = /^\d+$/.test(payload) ? payload : null;
  if (!apply) {
    console.log(parsedId ? `[dry-run] would upsert event_id=${parsedId}` : `[dry-run] would insert broken message (length=${payload.length})`);
    continue;
  }

  const sql = parsedId
    ? `INSERT INTO failed_event (event_id, source, external_id, payload, reason, status, failed_at, replayed_at)
       SELECT id, source, external_id, NULL, 'Imported from dlq.parking', 'FAILED', UTC_TIMESTAMP(3), NULL
       FROM activity_event WHERE id = ${parsedId}
       ON DUPLICATE KEY UPDATE reason = VALUES(reason), status = 'FAILED', failed_at = VALUES(failed_at), replayed_at = NULL;`
    : `INSERT INTO failed_event (event_id, source, external_id, payload, reason, status, failed_at, replayed_at)
       VALUES (NULL, NULL, NULL, ${sqlEscape(payload.slice(0, 16000))}, 'Imported broken message from dlq.parking', 'FAILED', UTC_TIMESTAMP(3), NULL);`;

  execFileSync(
    "docker",
    ["exec", "-i", mysqlContainer, "mysql", `-u${dbUser}`, `-p${dbPassword}`, dbName],
    { input: sql, stdio: ["pipe", "inherit", "inherit"] }
  );
}

if (!apply) {
  console.log("Dry run complete. Re-run with --apply to write rows to failed_event.");
}
