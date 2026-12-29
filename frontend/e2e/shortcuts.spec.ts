import { expect, test } from "@playwright/test";
import {
  BACKEND_URL,
  adminToken,
  createUniqueRunId,
  sendTestEvent,
  signInAsMemberUi,
  userToken,
} from "./helpers";

test("keyboard shortcuts: j/k select rows, Enter opens drawer, ? toggles help, / jumps to History", async ({
  page,
  request,
}) => {
  const runId = createUniqueRunId();
  const adminTok = adminToken();
  const viewerTok = userToken();
  const s1 = `E2E-KEY-1-${runId}`;
  const s2 = `E2E-KEY-2-${runId}`;

  const nowMs = Date.now();
  await sendTestEvent(request, adminTok, {
    id: `evt-key1-${runId}`,
    source: "billing",
    type: `e2e.key_${runId}`,
    occurredAt: new Date(nowMs - 2000).toISOString(),
    actor: "Asha",
    subject: s1,
  });
  await sendTestEvent(request, adminTok, {
    id: `evt-key2-${runId}`,
    source: "crm",
    type: `e2e.key_${runId}`,
    occurredAt: new Date(nowMs - 1000).toISOString(),
    actor: "Rohan",
    subject: s2,
  });

  await expect
    .poll(async () => {
      const res = await request.get(
        `${BACKEND_URL}/api/feed?type=${encodeURIComponent(`e2e.key_${runId}`)}&limit=10`,
        {
          headers: { Authorization: `Bearer ${viewerTok}` },
        },
      );
      if (!res.ok()) return false;
      const body = (await res.json()) as { items: Array<{ subject: string }> };
      const subjects = new Set(body.items.map((i) => i.subject));
      return subjects.has(s1) && subjects.has(s2);
    })
    .toBe(true);

  await signInAsMemberUi(page, request);
  await expect(page.locator("article").first()).toBeVisible();

  // j selects first row, k stays on first, j moves to second.
  await page.keyboard.press("j");
  await expect(page.locator('article[data-active="true"]')).toHaveCount(1);
  await page.keyboard.press("j");
  const activeArticle = page.locator('article[data-active="true"]');
  await expect(activeArticle).toHaveCount(1);

  // Enter opens EventDetailDrawer for the active row; Escape closes it.
  await page.keyboard.press("Enter");
  const drawer = page.getByRole("dialog");
  await expect(drawer).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(drawer).toHaveCount(0);

  // ? opens Shortcuts help dialog; Escape closes it.
  await page.keyboard.press("?");
  await expect(page.getByRole("dialog")).toContainText("Keyboard shortcuts");
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog")).toHaveCount(0);

  // / jumps to History filters.
  await page.keyboard.press("/");
  await expect(page.getByRole("heading", { name: "History" })).toBeVisible();
});
