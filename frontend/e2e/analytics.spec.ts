import { expect, test } from "@playwright/test";
import {
  BACKEND_URL,
  adminToken,
  createUniqueRunId,
  localDateString,
  localDayTimeIso,
  sendTestEvent,
  signInThroughUi,
  userToken,
} from "./helpers";

test("analytics strip: displays trailing 24h counts by source on Live feed", async ({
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
      const res = await request.get(`${BACKEND_URL}/api/feed/analytics?hours=24`, {
        headers: { Authorization: `Bearer ${viewerTok}` },
      });
      if (!res.ok()) return false;
      const body = (await res.json()) as { buckets: Array<{ source: string; count: number }> };
      return body.buckets.some((b) => b.source === source && b.count >= 1);
    })
    .toBe(true);

  await signInThroughUi(page, viewerTok);
  const strip = page.getByRole("region", { name: "Last 24 hours" });
  await expect(strip).toBeVisible();
  await expect(strip).toContainText(source);
  await expect(strip).toContainText(/event/);
});
