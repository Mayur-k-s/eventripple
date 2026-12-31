#!/usr/bin/env node
/**
 * Creates EventRipple dashboard templates for the sample apps (billing, crm, support)
 * via the admin REST API (never modifies Flyway migrations).
 *
 * By default, existing templates are NOT overwritten so manual edits are preserved.
 * Pass --update to overwrite existing templates using their current version.
 *
 * Env:
 *   ADMIN_TOKEN      (required; never printed)
 *   AGGREGATOR_URL   (optional; default http://127.0.0.1:${SERVER_PORT || 8081})
 *
 * Flags:
 *   --app billing|crm|support|all   (default: all)
 *   --update                        (overwrite existing templates)
 */

const adminToken = process.env.ADMIN_TOKEN;
if (!adminToken || !adminToken.trim()) {
  console.error("ERROR: ADMIN_TOKEN must be set in the environment.");
  process.exit(1);
}

const aggregatorUrl = (
  process.env.AGGREGATOR_URL || `http://127.0.0.1:${process.env.SERVER_PORT || 8081}`
).replace(/\/+$/, "");

const args = process.argv.slice(2);
const updateExisting = args.includes("--update");
const appFlagIndex = args.indexOf("--app");
const targetApp = appFlagIndex !== -1 ? args[appFlagIndex + 1] : "all";

const TEMPLATES = [
  {
    app: "billing",
    eventType: "invoice.created",
    template: "{{actor|title}} created invoice {{subject}}",
    icon: "receipt",
    notable: false,
  },
  {
    app: "billing",
    eventType: "payment.received",
    template: "Payment of {{data.amount|money:data.currency}} received from {{subject}}",
    icon: "dollar",
    notable: true,
  },
  {
    app: "crm",
    eventType: "customer.added",
    template: "{{actor|title}} added customer {{subject}}",
    icon: "user-plus",
    notable: false,
  },
  {
    app: "crm",
    eventType: "deal.won",
    template: "{{actor|title}} won deal {{subject}} ({{data.amount|money:data.currency}})",
    icon: "trophy",
    notable: true,
  },
  {
    app: "support",
    eventType: "ticket.opened",
    template: "{{actor|title}} opened ticket {{subject}}",
    icon: "ticket",
    notable: false,
  },
  {
    app: "support",
    eventType: "ticket.closed",
    template: "{{actor|title}} closed ticket {{subject}}",
    icon: "check",
    notable: false,
  },
  {
    app: "mail",
    eventType: "mail.sent",
    template: "{{actor|title}} sent email to {{subject}}",
    icon: "mail",
    notable: false,
  },
  {
    app: "mail",
    eventType: "mail.bounced",
    template: "Email to {{subject}} bounced",
    icon: "alert",
    notable: true,
  },
  {
    app: "hr",
    eventType: "leave.requested",
    template: "{{actor|title}} requested leave for {{subject}}",
    icon: "file",
    notable: false,
  },
  {
    app: "hr",
    eventType: "leave.approved",
    template: "{{actor|title}} approved leave for {{subject}}",
    icon: "check",
    notable: true,
  },
  {
    app: "hr",
    eventType: "leave.rejected",
    template: "{{actor|title}} rejected leave for {{subject}}",
    icon: "alert",
    notable: false,
  },
];

const validApps = new Set(["all", "billing", "crm", "support", "mail", "hr"]);
if (!validApps.has(targetApp)) {
  console.error(`ERROR: Unknown --app '${targetApp}'. Use billing, crm, support, mail, hr, or all.`);
  process.exit(1);
}

async function api(method, path, body) {
  const res = await fetch(`${aggregatorUrl}${path}`, {
    method,
    headers: {
      Authorization: `Bearer ${adminToken}`,
      Accept: "application/json",
      ...(body !== undefined ? { "Content-Type": "application/json" } : {}),
    },
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  if (!res.ok) {
    throw new Error(`${method} ${path} failed with HTTP ${res.status}: ${text}`);
  }
  return text ? JSON.parse(text) : null;
}

async function verifyFormatters() {
  const titleCheck = await api("POST", "/api/feed-templates/preview", {
    template: "{{actor|title}} test",
    icon: "file",
    notable: false,
    sample: { actor: "asha rao", data: {} },
  });
  if (!titleCheck || titleCheck.text !== "Asha Rao test") {
    throw new Error(`title filter check failed: got ${JSON.stringify(titleCheck)}`);
  }

  const moneyCheck = await api("POST", "/api/feed-templates/preview", {
    template: "Paid {{data.amount|money:data.currency}}",
    icon: "dollar",
    notable: false,
    sample: { data: { amount: 12000, currency: "INR" } },
  });
  if (!moneyCheck || !moneyCheck.text.includes("12,000") || !moneyCheck.text.includes("₹")) {
    throw new Error(`money filter check failed: got ${JSON.stringify(moneyCheck)}`);
  }

  console.log(`Preview check OK: title='${titleCheck.text}', money='${moneyCheck.text}'`);
}

async function loadAllExistingTemplates() {
  const byType = new Map();
  let page = 0;
  while (true) {
    const res = await api("GET", `/api/feed-templates?page=${page}&size=100`);
    for (const item of res.items || []) {
      byType.set(item.eventType, item);
    }
    if (page + 1 >= (res.totalPages || 1)) {
      break;
    }
    page += 1;
  }
  return byType;
}

async function main() {
  await verifyFormatters();
  const existing = await loadAllExistingTemplates();
  const selected = TEMPLATES.filter((t) => targetApp === "all" || t.app === targetApp);

  for (const spec of selected) {
    const current = existing.get(spec.eventType);
    if (!current) {
      await api("POST", "/api/feed-templates", {
        eventType: spec.eventType,
        template: spec.template,
        icon: spec.icon,
        notable: spec.notable,
      });
      console.log(`CREATED ${spec.eventType} (notable=${spec.notable})`);
    } else if (updateExisting) {
      await api("PUT", `/api/feed-templates/${current.id}`, {
        eventType: spec.eventType,
        template: spec.template,
        icon: spec.icon,
        notable: spec.notable,
        version: current.version,
      });
      console.log(`UPDATED ${spec.eventType} (version ${current.version} -> ${current.version + 1}, notable=${spec.notable})`);
    } else {
      console.log(`SKIPPED ${spec.eventType} (already exists at version ${current.version}; pass --update to overwrite)`);
    }
  }
}

main().catch((err) => {
  console.error(`ERROR: ${err.message}`);
  process.exit(1);
});
