import { expect, test } from "@playwright/test";
import {
  BACKEND_URL,
  adminToken,
  createUniqueRunId,
  localDateString,
  localDayTimeIso,
  queryE2eDb,
  sendTestEvent,
  signInThroughUi,
  userToken,
} from "./helpers";

test("failed events: member is denied; admin views reason/attempts and replays once", async ({
  page,
  request,
}) => {
  const runId = createUniqueRunId();
  const externalId = `evt-fail-${runId}`;
  const source = `e2e-fail-${runId}`;
  const subject = `E2E-REPLAY-${runId}`;
  const occurredAt = localDayTimeIso(localDateString(0), 12, 0);

  const adminTok = adminToken();
  const viewerTok = userToken();

  // 1. Member cannot access /failed in UI and gets 403 from API.
  await signInThroughUi(page, viewerTok);
  await page.goto("/failed");
  await expect(page.getByText("Only admins can view this page.")).toBeVisible();
  const memberApiRes = await request.get(`${BACKEND_URL}/api/failed-events`, {
    headers: { Authorization: `Bearer ${viewerTok}` },
  });
  expect(memberApiRes.status()).toBe(403);

  // 2. Send a valid event, wait for it to settle, then mark it FAILED in eventripple_e2e
  // so we can exercise the full admin replay flow without leaving broken state behind.
  const accepted = await sendTestEvent(request, adminTok, {
    id: externalId,
    source,
    type: `e2e.replay_${runId}`,
    occurredAt,
    actor: `E2E Replay ${runId}`,
    subject,
  });

  await expect
    .poll(() =>
      queryE2eDb(`SELECT status FROM activity_event WHERE id = ${accepted.eventId};`),
    )
    .toBe("PROCESSED");

  // Delete its feed row and simulate an exhausted failed event row in the isolated E2E DB.
  queryE2eDb(
    `DELETE FROM feed_item WHERE event_id = ${accepted.eventId}; ` +
      `UPDATE activity_event SET status = 'FAILED', attempts = 4, failure_reason = 'Simulated E2E failure' WHERE id = ${accepted.eventId}; ` +
      `INSERT INTO failed_event (event_id, source, external_id, reason, status, failed_at) ` +
      `VALUES (${accepted.eventId}, '${source}', '${externalId}', 'Simulated E2E failure', 'FAILED', UTC_TIMESTAMP(3));`,
  );

  // 3. Sign in as admin, open Failed events, verify row + attempts + reason, replay with inline confirm.
  await page.getByRole("button", { name: "Sign out" }).click();
  await expect(page.locator("#access-token-input")).toBeVisible();
  await page.locator("#access-token-input").fill(adminTok);
  await page.getByRole("button", { name: "Continue" }).click();
  await expect(page.getByRole("heading", { name: "Live feed" })).toBeVisible();

  await page.getByRole("link", { name: "Failed events" }).click();
  await expect(page.getByRole("heading", { name: "Failed events" })).toBeVisible();

  const row = page.locator("article", { hasText: externalId });
  await expect(row).toBeVisible();
  await expect(row).toContainText("Simulated E2E failure");
  await expect(row).toContainText("Attempts: 4");
  await expect(row).toContainText("FAILED");

  // Cancel confirmation leaves it FAILED.
  await row.getByRole("button", { name: "Replay" }).click();
  await row.getByRole("button", { name: "Cancel" }).click();
  await expect(row).toContainText("FAILED");

  // Confirm replay queues the event and transitions it to REPLAYED.
  await row.getByRole("button", { name: "Replay" }).click();
  await row.getByRole("button", { name: "Confirm replay" }).click();
  await expect(page.getByText(`Replay queued for event #${accepted.eventId}.`)).toBeVisible();
  await expect(row).toContainText("REPLAYED");

  // Wait until the replayed event is processed exactly once into feed_item.
  await expect
    .poll(() =>
      queryE2eDb(`SELECT COUNT(*) FROM feed_item WHERE event_id = ${accepted.eventId};`),
    )
    .toBe("1");
});
