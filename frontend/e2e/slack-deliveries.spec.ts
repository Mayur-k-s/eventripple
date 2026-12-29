import { expect, test } from "@playwright/test";
import {
  BACKEND_URL,
  adminToken,
  createTemplate,
  createUniqueRunId,
  localDateString,
  localDayTimeIso,
  sendTestEvent,
  signInThroughUi,
  userToken,
} from "./helpers";

test("slack deliveries: member denied; admin sees notable delivery and filters by status", async ({
  page,
  request,
}) => {
  const runId = createUniqueRunId();
  const eventType = `e2e.notify_${runId}`;
  const subject = `E2E-SLACK-${runId}`;
  const source = `e2e-slack-${runId}`;
  const adminTok = adminToken();
  const viewerTok = userToken();

  // Member denied in UI and API.
  await signInThroughUi(page, viewerTok);
  await page.goto("/deliveries");
  await expect(page.getByText("Only admins can view this page.")).toBeVisible();
  const memberRes = await request.get(`${BACKEND_URL}/api/notifications`, {
    headers: { Authorization: `Bearer ${viewerTok}` },
  });
  expect(memberRes.status()).toBe(403);

  // Create a notable template and send an event so mock Slack creates & sends a delivery row.
  await createTemplate(request, adminTok, {
    eventType,
    template: `Slack check for {{subject}}`,
    icon: "alert",
    notable: true,
  });

  const accepted = await sendTestEvent(request, adminTok, {
    id: `evt-slack-${runId}`,
    source,
    type: eventType,
    occurredAt: localDayTimeIso(localDateString(0), 12, 0),
    actor: `E2E Notifier`,
    subject,
  });

  await expect
    .poll(async () => {
      const res = await request.get(`${BACKEND_URL}/api/notifications?page=0&size=50`, {
        headers: { Authorization: `Bearer ${adminTok}` },
      });
      if (!res.ok()) return null;
      const body = (await res.json()) as {
        items: Array<{ eventId: number; status: string }>;
      };
      return body.items.find((row) => row.eventId === accepted.eventId)?.status ?? null;
    })
    .toBe("SENT");

  // Sign in as admin and open /deliveries.
  await page.getByRole("button", { name: "Sign out" }).click();
  await page.locator("#access-token-input").fill(adminTok);
  await page.getByRole("button", { name: "Continue" }).click();
  await expect(page.getByRole("heading", { name: "Live feed" })).toBeVisible();

  await page.getByRole("link", { name: "Slack deliveries" }).click();
  await expect(page.getByRole("heading", { name: "Slack deliveries" })).toBeVisible();

  const row = page.locator("article", { hasText: `Slack check for ${subject}` });
  await expect(row).toBeVisible();
  await expect(row).toContainText("SENT");
  await expect(row).toContainText(source);
  await expect(row).toContainText("Attempts:");

  // Filter by SENT keeps it; filter by FAILED excludes it.
  await page.locator("#deliveries-status-filter").selectOption("SENT");
  await expect(row).toBeVisible();

  await page.locator("#deliveries-status-filter").selectOption("FAILED");
  await expect(page.locator("article", { hasText: `Slack check for ${subject}` })).toHaveCount(0);
});
