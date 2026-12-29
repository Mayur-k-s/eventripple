import fs from "node:fs";
import path from "node:path";
import { expect, test, type Page } from "@playwright/test";
import {
  BACKEND_URL,
  createUniqueRunId,
  getAdminCredentials,
  queryE2eDb,
  signInAsAdminUi,
  signInAsMemberUi,
  signInSampleAppUi,
} from "./helpers";

const SCREENSHOT_DIR = path.resolve(import.meta.dirname, "..", "test-results", "screenshots");
const BASE_URL = (process.env.E2E_BASE_URL ?? "http://localhost:5173").replace(/\/+$/, "");
const BILLING_URL = (process.env.E2E_BILLING_URL ?? "http://127.0.0.1:8091").replace(/\/+$/, "");
const CRM_URL = (process.env.E2E_CRM_URL ?? "http://127.0.0.1:8092").replace(/\/+$/, "");
const SUPPORT_URL = (process.env.E2E_SUPPORT_URL ?? "http://127.0.0.1:8093").replace(/\/+$/, "");

function ensureScreenshotDir(): void {
  fs.mkdirSync(SCREENSHOT_DIR, { recursive: true });
}

interface NoiseTracker {
  consoleErrors: string[];
  pageErrors: string[];
  unexpectedFailures: string[];
  allowStatus: (url: string, status: number) => boolean;
}

function attachNoiseTracker(page: Page, allowStatus: (url: string, status: number) => boolean = () => false): NoiseTracker {
  const tracker: NoiseTracker = {
    consoleErrors: [],
    pageErrors: [],
    unexpectedFailures: [],
    allowStatus,
  };
  page.on("console", (msg) => {
    if (msg.type() === "error") {
      const text = msg.text();
      // Ignore browser's automatic console message for intentionally allowed HTTP error responses.
      if (text.includes("Failed to load resource")) {
        return;
      }
      tracker.consoleErrors.push(text);
    }
  });
  page.on("pageerror", (err) => {
    tracker.pageErrors.push(err.message);
  });
  page.on("response", (res) => {
    const status = res.status();
    if (status >= 400 && !tracker.allowStatus(res.url(), status)) {
      tracker.unexpectedFailures.push(`${status} ${res.request().method()} ${res.url()}`);
    }
  });
  return tracker;
}

async function assertCleanAndCapture(page: Page, tracker: NoiseTracker, name: string): Promise<void> {
  ensureScreenshotDir();
  // Desktop 1440px
  await page.setViewportSize({ width: 1440, height: 900 });
  const desktopOverflow = await page.evaluate(
    () => document.documentElement.scrollWidth - window.innerWidth,
  );
  expect(desktopOverflow, `${name} 1440px horizontal overflow`).toBeLessThanOrEqual(1);
  await page.screenshot({
    path: path.join(SCREENSHOT_DIR, `${name}-1440.png`),
    fullPage: true,
    animations: "disabled",
  });

  // Mobile 360px
  await page.setViewportSize({ width: 360, height: 780 });
  const mobileOverflow = await page.evaluate(
    () => document.documentElement.scrollWidth - window.innerWidth,
  );
  expect(mobileOverflow, `${name} 360px horizontal overflow`).toBeLessThanOrEqual(1);
  await page.screenshot({
    path: path.join(SCREENSHOT_DIR, `${name}-360.png`),
    fullPage: true,
    animations: "disabled",
  });

  // Restore desktop viewport
  await page.setViewportSize({ width: 1440, height: 900 });

  expect(tracker.pageErrors, `${name} pageerrors`).toEqual([]);
  expect(tracker.consoleErrors, `${name} console errors`).toEqual([]);
  expect(tracker.unexpectedFailures, `${name} unexpected HTTP errors`).toEqual([]);
}

test("ports and health endpoints are up", async ({ request }) => {
  const checks = [
    ["vite", `${BASE_URL}/`],
    ["backend", `${BACKEND_URL}/actuator/health`],
    ["billing", `${BILLING_URL}/api/app-info`],
    ["crm", `${CRM_URL}/api/app-info`],
    ["support", `${SUPPORT_URL}/api/app-info`],
  ] as const;

  for (const [label, url] of checks) {
    const res = await request.get(url);
    expect(res.status(), `${label} (${url})`).toBe(200);
  }
});

test("dashboard A-Z: login/register, member restrictions, admin screens, and screenshots", async ({
  page,
  request,
}) => {
  const tracker = attachNoiseTracker(page, (url, status) => {
    // Allow intentional 401/500 negative checks inside this test.
    if (status === 401 && url.includes("/api/")) return true;
    if (status === 500 && url.includes("/api/feed")) return true;
    return false;
  });

  // 1. Capture /login and /register screens at 1440px and 360px.
  await page.goto("/login");
  await expect(page.getByRole("heading", { name: "Sign in" })).toBeVisible();
  await assertCleanAndCapture(page, tracker, "login");

  await page.getByRole("link", { name: "Create an account" }).click();
  await expect(page.getByRole("heading", { name: "Create account" })).toBeVisible();
  await assertCleanAndCapture(page, tracker, "register");

  // 2. Invalid credentials produce a generic error.
  await page.getByRole("link", { name: "Sign in" }).click();
  await page.locator("#login-email").fill("wrong-user@example.com");
  await page.locator("#login-password").fill("WrongPassword1!");
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByRole("alert")).toContainText("Invalid email or password.");

  // 3. Member role: /live, /history, /rules (read-only), denied on /emit, /failed, /deliveries.
  await signInAsMemberUi(page, request);
  await expect(page.getByRole("region", { name: "Last 24 hours" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Emit test event" })).toHaveCount(0);
  await expect(page.getByRole("link", { name: "Failed events" })).toHaveCount(0);
  await expect(page.getByRole("link", { name: "Slack deliveries" })).toHaveCount(0);

  await page.goto("/rules");
  await expect(page.getByText("Only admins can change rules.")).toBeVisible();
  for (const deniedPath of ["/emit", "/failed", "/deliveries"]) {
    await page.goto(deniedPath);
    await expect(page.getByText("Only admins can view this page.")).toBeVisible();
  }

  // 4. Admin role: capture every dashboard screen at 1440px and 360px.
  await page.goto("/live");
  await page.getByRole("button", { name: "Sign out" }).click();
  await signInAsAdminUi(page, "Live feed", false);
  await expect(page.getByRole("region", { name: "Last 24 hours" })).toBeVisible();
  await assertCleanAndCapture(page, tracker, "live-feed");

  await page.getByRole("link", { name: "History" }).click();
  await expect(page.getByRole("heading", { name: "History" })).toBeVisible();
  await assertCleanAndCapture(page, tracker, "history");

  await page.getByRole("link", { name: "Rule editor" }).click();
  await expect(page.getByRole("heading", { name: "Rule editor" })).toBeVisible();
  await assertCleanAndCapture(page, tracker, "rule-editor");

  // Create, preview, edit, and delete a temporary rule cleanly.
  const runId = createUniqueRunId();
  const tempType = `e2e.rule_${runId}`;
  await page.getByRole("button", { name: "New rule" }).click();
  await page.locator("#rule-event-type").fill(tempType);
  await page.locator("#rule-template").fill("Rule test {{subject}}");
  await page.getByRole("button", { name: "Create rule" }).click();
  await expect(page.getByRole("button", { name: "Save changes" })).toBeVisible();
  await page.getByRole("button", { name: "Delete rule" }).click();
  await page.getByRole("button", { name: "Confirm delete" }).click();
  await expect(page.getByText(tempType)).toHaveCount(0);

  await page.getByRole("link", { name: "Emit test event" }).click();
  await expect(page.getByRole("heading", { name: "Emit test event" })).toBeVisible();
  await assertCleanAndCapture(page, tracker, "emit-test-event");

  // Submit test event via UI.
  await page.locator("#emit-source").fill(`e2e-ui-${runId}`);
  await page.locator("#emit-type").fill(`e2e.emit_${runId}`);
  await page.locator("#emit-subject").fill(`UI-EMIT-${runId}`);
  await page.getByRole("button", { name: "Send event" }).click();
  await expect(page.getByText(/Accepted|Event ID/i).first()).toBeVisible();

  await page.getByRole("link", { name: "Failed events" }).click();
  await expect(page.getByRole("heading", { name: "Failed events" })).toBeVisible();
  await assertCleanAndCapture(page, tracker, "failed-events");

  await page.getByRole("link", { name: "Slack deliveries" }).click();
  await expect(page.getByRole("heading", { name: "Slack deliveries" })).toBeVisible();
  await assertCleanAndCapture(page, tracker, "slack-deliveries");

  // Mocked 500 server error state on /live.
  await page.route("**/api/feed?*", (route) =>
    route.fulfill({
      status: 500,
      contentType: "application/json",
      body: JSON.stringify({
        timestamp: new Date().toISOString(),
        status: 500,
        code: "INTERNAL_ERROR",
        message: "Simulated failure",
        fieldErrors: [],
      }),
    }),
  );
  await page.goto("/live");
  await expect(page.getByText("Can't load events right now.")).toBeVisible();
  await page.unroute("**/api/feed?*");
});

test("sample apps A-Z: both buttons on billing, crm, support reach SENT and appear once", async ({
  page,
  request,
}) => {
  const runId = createUniqueRunId();
  const samplePassword = "SamplePass123!";

  const apps = [
    {
      name: "billing",
      url: `${BILLING_URL}/`,
      actor: "Asha",
      email: "e2e-billing@example.com",
      actions: [
        { button: "Create invoice", subject: `INV-E2E-${runId}`, notable: false },
        { button: "Record payment", subject: `PAY-E2E-${runId}`, notable: true },
      ],
    },
    {
      name: "crm",
      url: `${CRM_URL}/`,
      actor: "Rohan",
      email: "e2e-crm@example.com",
      actions: [
        { button: "Add customer", subject: `CUST-E2E-${runId}`, notable: false },
        { button: "Mark deal won", subject: `DEAL-E2E-${runId}`, notable: true },
      ],
    },
    {
      name: "support",
      url: `${SUPPORT_URL}/`,
      actor: "Neha",
      email: "e2e-support@example.com",
      actions: [
        { button: "Open ticket", subject: `TKT-OPEN-${runId}`, notable: false },
        { button: "Close ticket", subject: `TKT-CLOSE-${runId}`, notable: false },
      ],
    },
  ] as const;

  const tracker = attachNoiseTracker(page, (url, status) => {
    // Allow initial /api/auth/me 401 and first-run login 401 before registering on a fresh E2E DB.
    if (status === 401 && (url.includes("/api/auth/me") || url.includes("/api/auth/login"))) {
      return true;
    }
    return false;
  });

  for (const app of apps) {
    await signInSampleAppUi(page, app.url, app.actor, app.email, samplePassword);
    await expect(page.locator("body")).toHaveAttribute("data-source", app.name);
    await expect(page.locator("#source-badge")).toContainText(app.name);
    // Signed-in displayName should prefill Actor by default.
    await expect(page.locator("#sample-actor")).toHaveValue(app.actor);
    if (app.name === "support") {
      await expect(page.locator("#amount-field")).toBeHidden();
      await expect(page.locator("#currency-field")).toBeHidden();
    } else {
      await expect(page.locator("#amount-field")).toBeVisible();
      await expect(page.locator("#currency-field")).toBeVisible();
    }
    await assertCleanAndCapture(page, tracker, `sample-${app.name}`);

    for (const action of app.actions) {
      await page.locator("#sample-subject").fill(action.subject);
      await page.getByRole("button", { name: action.button }).click();
      const row = page.locator("article.row", { hasText: action.subject });
      await expect(row).toBeVisible();
      await expect(row).toContainText("SENT", { timeout: 15_000 });
    }
  }

  // Verify every single emitted event appears EXACTLY ONCE in eventripple_e2e.feed_item with right notable flag.
  for (const app of apps) {
    for (const action of app.actions) {
      await expect
        .poll(() =>
          queryE2eDb(
            `SELECT COUNT(*) FROM feed_item WHERE source = '${app.name}' AND rendered_text LIKE '%${action.subject}%';`,
          ),
        )
        .toBe("1");

      const notable = queryE2eDb(
        `SELECT notable FROM feed_item WHERE source = '${app.name}' AND rendered_text LIKE '%${action.subject}%' LIMIT 1;`,
      );
      expect(notable, `${app.name} ${action.subject} notable`).toBe(action.notable ? "1" : "0");
    }
  }

  // Also confirm they render on the dashboard with the right source tone badge.
  await signInAsAdminUi(page);
  for (const app of apps) {
    for (const action of app.actions) {
      const feedArticle = page.locator("article", { hasText: action.subject });
      await expect(feedArticle).toBeVisible();
      await expect(
        feedArticle.locator(`[data-source-tone="${app.name}"]`).filter({ visible: true }),
      ).toHaveCount(1);
      await expect(feedArticle).toHaveAttribute("data-notable", action.notable ? "true" : "false");
    }
  }

  // Silence unused lint on request / helper.
  expect(request).toBeDefined();
  expect(getAdminCredentials().email).toBeTruthy();
});
