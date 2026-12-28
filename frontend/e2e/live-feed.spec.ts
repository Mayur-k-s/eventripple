import { expect, test } from "@playwright/test";
import {
  adminToken,
  createTemplate,
  createUniqueRunId,
  sendTestEvent,
  signInThroughUi,
  userToken,
} from "./helpers";

declare global {
  interface Window {
    __e2eNoReload?: boolean;
  }
}

test("key flow: created template renders new event on live feed without reload", async ({
  page,
  request,
}) => {
  const runId = createUniqueRunId();
  const source = `e2e-live-${runId}`;
  const eventType = `e2e.live_${runId}`;
  const subject = `E2E-LIVE-${runId}`;
  const expectedSentence = `Asha Rao completed ${subject} for Acme (₹12,000)`;

  const adminTok = adminToken();
  const viewerTok = userToken();

  // 1. Create a notable template for this unique event type before sending.
  await createTemplate(request, adminTok, {
    eventType,
    template:
      "{{actor|title}} completed {{subject}} for {{data.customer}} ({{data.amount|money:data.currency}})",
    icon: "trophy",
    notable: true,
  });

  // 2. Open the Live feed and wait for the SSE connection status to reach "Live".
  await signInThroughUi(page, viewerTok);
  await expect(page.getByText("Live", { exact: true }).first()).toBeVisible();

  // 3. Mark the page instance so we can prove no reload occurred.
  await page.evaluate(() => {
    window.__e2eNoReload = true;
  });
  await expect(page.getByText(expectedSentence)).toHaveCount(0);

  // 4. Send the event while the Live feed stays open.
  await sendTestEvent(request, adminTok, {
    id: `evt-live-${runId}`,
    source,
    type: eventType,
    occurredAt: new Date().toISOString(),
    actor: "asha rao",
    actorId: `e2e-live-actor-${runId}`,
    subject,
    data: {
      customer: "Acme",
      amount: 12000,
      currency: "INR",
    },
  });

  // 5. Wait for the live new-events button, reveal it, and assert the rendered sentence appears.
  const showNewButton = page.getByRole("button", { name: /Show \d+ new events?/ });
  await expect(showNewButton).toBeVisible();
  await showNewButton.click();

  const row = page.locator("article", { hasText: expectedSentence });
  await expect(row).toBeVisible();
  await expect(row.getByText("Notable", { exact: true })).toBeVisible();
  await expect(row.getByText(source, { exact: true }).filter({ visible: true })).toBeVisible();

  // 6. Confirm the page never reloaded.
  expect(await page.evaluate(() => window.__e2eNoReload)).toBe(true);
});
