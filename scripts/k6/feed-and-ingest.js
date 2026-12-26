import http from "k6/http";
import { check } from "k6";
import { Trend, Counter } from "k6/metrics";

const BASE_URL = __ENV.BASE_URL || "http://127.0.0.1:8081";
const USER_TOKEN = __ENV.USER_TOKEN || "";
const BILLING_TOKEN = __ENV.BILLING_TOKEN || "";
const CRM_TOKEN = __ENV.CRM_TOKEN || "";
const SUPPORT_TOKEN = __ENV.SUPPORT_TOKEN || "";
const DEEP_CURSOR = __ENV.DEEP_CURSOR || "";
const WATERMARK_ID = __ENV.WATERMARK_ID || "0";
const FROM_ISO = __ENV.FROM_ISO || "2026-11-01T00:00:00Z";
const TO_ISO = __ENV.TO_ISO || "2026-12-01T00:00:00Z";
const RUN_ID = __ENV.RUN_ID || String(Date.now());
const MODE = __ENV.MODE || "both"; // both | feed | ingest

const feedFirstPage = new Trend("feed_first_page_ms", true);
const feedDeepPage = new Trend("feed_deep_page_ms", true);
const feedFiltered = new Trend("feed_filtered_ms", true);
const feedUpdates = new Trend("feed_updates_ms", true);
const ingestDuration = new Trend("ingest_req_ms", true);
const ingestCount = new Counter("ingest_accepted");

const scenarios = {};
const thresholds = {};

if (MODE === "both" || MODE === "feed") {
  scenarios.feed_reads = {
    executor: "constant-vus",
    exec: "readFeed",
    vus: Number(__ENV.FEED_VUS || 10),
    duration: __ENV.FEED_DURATION || "30s",
  };
  thresholds["http_req_duration{scenario:feed_reads}"] = ["p(95)<200"];
  thresholds["http_req_failed{scenario:feed_reads}"] = ["rate<0.01"];
}

if (MODE === "both" || MODE === "ingest") {
  scenarios.event_ingest = {
    executor: "constant-arrival-rate",
    exec: "ingestEvent",
    rate: Number(__ENV.INGEST_RATE || 100),
    timeUnit: "1s",
    duration: __ENV.INGEST_DURATION || "20s",
    preAllocatedVUs: 20,
    maxVUs: 100,
    startTime: MODE === "both" ? "32s" : "0s",
  };
  thresholds["http_req_duration{scenario:event_ingest}"] = ["p(95)<150"];
  thresholds["http_req_failed{scenario:event_ingest}"] = ["rate<0.01"];
}

export const options = {
  scenarios,
  thresholds,
  summaryTrendStats: ["avg", "min", "med", "p(90)", "p(95)", "p(99)", "max"],
};

const READ_HEADERS = {
  Authorization: `Bearer ${USER_TOKEN}`,
};

const SOURCE_CONFIGS = [
  { source: "billing", token: BILLING_TOKEN, types: ["invoice.created", "payment.received"] },
  { source: "crm", token: CRM_TOKEN, types: ["deal.stage_changed", "lead.created"] },
  { source: "support", token: SUPPORT_TOKEN, types: ["ticket.created", "ticket.resolved"] },
];

export function readFeed() {
  const roll = Math.random();
  let url;
  let metric;
  let name;

  if (roll < 0.30) {
    url = `${BASE_URL}/api/feed?limit=50`;
    metric = feedFirstPage;
    name = "feed_first_page";
  } else if (roll < 0.50 && DEEP_CURSOR) {
    url = `${BASE_URL}/api/feed?limit=50&cursor=${encodeURIComponent(DEEP_CURSOR)}`;
    metric = feedDeepPage;
    name = "feed_deep_page";
  } else if (roll < 0.65) {
    url = `${BASE_URL}/api/feed?source=billing&limit=50`;
    metric = feedFiltered;
    name = "feed_filter_source";
  } else if (roll < 0.78) {
    url = `${BASE_URL}/api/feed?type=invoice.created&from=${encodeURIComponent(FROM_ISO)}&to=${encodeURIComponent(TO_ISO)}&limit=50`;
    metric = feedFiltered;
    name = "feed_filter_type_date";
  } else if (roll < 0.90) {
    url = `${BASE_URL}/api/feed?actorId=u-seed-001&limit=50`;
    metric = feedFiltered;
    name = "feed_filter_actor_id";
  } else {
    url = `${BASE_URL}/api/feed/updates?since=${WATERMARK_ID}&limit=50`;
    metric = feedUpdates;
    name = "feed_updates";
  }

  const res = http.get(url, { headers: READ_HEADERS, tags: { name } });
  metric.add(res.timings.duration);
  check(res, { "feed status 200": (r) => r.status === 200 });
}

export function ingestEvent() {
  const cfg = SOURCE_CONFIGS[__ITER % SOURCE_CONFIGS.length];
  const type = cfg.types[__ITER % cfg.types.length];
  const externalId = `k6-v1-${RUN_ID}-${__VU}-${__ITER}`;
  const occurredAt = new Date(Date.now() - 1000).toISOString();

  const payload = JSON.stringify({
    id: externalId,
    source: cfg.source,
    type,
    actor: "Aarav Sharma",
    actorId: "u-seed-001",
    subject: `K6-${__ITER}`,
    occurredAt,
    data: { amount: 123.45, currency: "USD" },
  });

  const res = http.post(`${BASE_URL}/api/events`, payload, {
    headers: {
      "Content-Type": "application/json",
      Authorization: `Bearer ${cfg.token}`,
    },
    tags: { name: "ingest_event" },
  });
  ingestDuration.add(res.timings.duration);
  if (res.status === 202) {
    ingestCount.add(1);
  } else {
    console.warn(`ingest non-202 status=${res.status} source=${cfg.source} error=${res.error || "none"}`);
  }
  check(res, { "ingest status 202": (r) => r.status === 202 });
}
