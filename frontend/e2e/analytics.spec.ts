import { expect, test } from "@playwright/test";
import {
  BACKEND_URL,
  adminToken,
  createUniqueRunId,
  localDateString,
  localDayTimeIso,
  sendTestEvent,
  signInAsMemberUi,
  userToken,
} from "./helpers";

test("activity graph: displays today's events by app and table toggle on Live feed", async ({
  page,
  request,
}) => {
  const runId = createUniqueRunId();
  const source = `e2e-an-${runId}`;
  const adminTok = adminToken();
  const viewerTok = userToken();

  await sendTestEvent(request, adminTok, {
    id: `evt-an-${runId}`,
    source,
    type: `e2e.an_${runId}`,
    occurredAt: localDayTimeIso(localDateString(0), 12, 0),
    actor: "Asha",
    subject: `E2E-AN-${runId}`,
  });

  await expect
    .poll(async () => {
      const res = await request.get(`${BACKEND_URL}/api/feed/analytics?hours=72`, {
        headers: { Authorization: `Bearer ${viewerTok}` },
      });
      if (!res.ok()) return false;
      const body = (await res.json()) as { buckets: Array<{ source: string; count: number }> };
      return body.buckets.some((b) => b.source === source && b.count >= 1);
    })
    .toBe(true);

  await signInAsMemberUi(page, request);
  const section = page.getByRole("region", { name: "Activity today" });
  await expect(section).toBeVisible();
  await expect(section.getByRole("group", { name: "Filter by app" })).toBeVisible();
  await expect(section).toContainText(/events? today/i);
  await section.getByRole("button", { name: "Show as table" }).click();
  await expect(section.getByRole("table")).toBeVisible();
});
