import { expect, test } from "@playwright/test";
import {
  BACKEND_URL,
  adminToken,
  createTemplate,
  createUniqueRunId,
  sendTestEvent,
  signInThroughUi,
  userToken,
} from "./helpers";

test("event detail drawer: member sees status only; admin sees raw data and Slack status", async ({
  page,
  request,
}) => {
  const runId = createUniqueRunId();
  const eventType = `e2e.detail_${runId}`;
  const subject = `E2E-DETAIL-${runId}`;
  const secretValue = `secret-note-${runId}`;
  const adminTok = adminToken();
  const viewerTok = userToken();

  await createTemplate(request, adminTok, {
    eventType,
    template: `Detail event {{subject}}`,
    icon: "file",
    notable: true,
  });

  const accepted = await sendTestEvent(request, adminTok, {
    id: `evt-detail-${runId}`,
    source: "billing",
    type: eventType,
    occurredAt: new Date().toISOString(),
    actor: "Asha",
    subject,
    data: { note: secretValue, amount: 4500 },
  });

  await expect
    .poll(async () => {
      const res = await request.get(
        `${BACKEND_URL}/api/feed?type=${encodeURIComponent(eventType)}&limit=10`,
        {
          headers: { Authorization: `Bearer ${viewerTok}` },
        },
      );
      if (!res.ok()) return false;
      const body = (await res.json()) as { items: Array<{ eventId: number }> };
      return body.items.some((i) => i.eventId === accepted.eventId);
    })
    .toBe(true);

  // Member opens drawer -> sees processing & Slack status, NEVER raw data.
  await signInThroughUi(page, viewerTok);
  await page.locator(`article[data-event-id="${accepted.eventId}"]`).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog).toBeVisible();
  await expect(dialog).toContainText(`Event #${accepted.eventId}`);
  await expect(dialog).toContainText("PROCESSED");
  await expect(dialog).not.toContainText(secretValue);
  await expect(dialog).not.toContainText("Event data");

  await page.keyboard.press("Escape");
  await expect(dialog).toHaveCount(0);

  // Admin opens drawer -> sees raw event data JSON.
  await page.getByRole("button", { name: "Sign out" }).click();
  await page.locator("#access-token-input").fill(adminTok);
  await page.getByRole("button", { name: "Continue" }).click();
  await expect(page.getByRole("heading", { name: "Live feed" })).toBeVisible();

  await page.locator(`article[data-event-id="${accepted.eventId}"]`).click();
  await expect(dialog).toBeVisible();
  await expect(dialog).toContainText("Event data");
  await expect(dialog).toContainText(secretValue);
  await expect(dialog).toContainText("4500");

  await dialog.getByRole("button", { name: "Close event details" }).click();
  await expect(dialog).toHaveCount(0);
});
