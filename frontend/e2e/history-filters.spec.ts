import { expect, test, type Page } from "@playwright/test";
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

async function waitForHistoryFeedResponse(
  page: Page,
  action: () => Promise<void>,
  expectedQueryCheck: (url: URL) => boolean,
): Promise<void> {
  const responsePromise = page.waitForResponse((response) => {
    if (response.request().method() !== "GET") {
      return false;
    }
    const url = new URL(response.url());
    return (
      url.pathname === "/api/feed" &&
      response.status() === 200 &&
      expectedQueryCheck(url)
    );
  });
  await action();
  await responsePromise;
}

test("history filters: each filter and combination show matching rows and exclude others", async ({
  page,
  request,
}) => {
  const runId = createUniqueRunId();
  const srcA = `e2e-${runId}-a`;
  const srcB = `e2e-${runId}-b`;
  const typeA = `e2e.a_${runId}`;
  const typeB = `e2e.b_${runId}`;
  const aliceName = `E2E Alice ${runId}`;
  const aliceId = `e2e-alice-${runId}`;
  const bobName = `E2E Bob ${runId}`;

  // Use fixed local calendar days strictly in the past (at midday) so runs near midnight never drift.
  const dateD4 = localDateString(-4);
  const dateD2 = localDateString(-2);
  const dateD1 = localDateString(-1);

  const e1Subject = `E2E-H1-${runId}`;
  const e2Subject = `E2E-H2-${runId}`;
  const e3Subject = `E2E-H3-${runId}`;
  const e4Subject = `E2E-H4-${runId}`;

  const adminTok = adminToken();
  const viewerTok = userToken();

  // Seed 4 uniquely named events across 2 sources, 2 types, 2 people (actorId & actor-only), and 3 dates.
  await sendTestEvent(request, adminTok, {
    id: `evt-h1-${runId}`,
    source: srcA,
    type: typeA,
    occurredAt: localDayTimeIso(dateD2, 12, 0),
    actor: aliceName,
    actorId: aliceId,
    subject: e1Subject,
  });
  await sendTestEvent(request, adminTok, {
    id: `evt-h2-${runId}`,
    source: srcA,
    type: typeB,
    occurredAt: localDayTimeIso(dateD2, 12, 5),
    actor: bobName,
    actorId: null,
    subject: e2Subject,
  });
  await sendTestEvent(request, adminTok, {
    id: `evt-h3-${runId}`,
    source: srcB,
    type: typeA,
    occurredAt: localDayTimeIso(dateD4, 12, 0),
    actor: aliceName,
    actorId: aliceId,
    subject: e3Subject,
  });
  await sendTestEvent(request, adminTok, {
    id: `evt-h4-${runId}`,
    source: srcB,
    type: typeB,
    occurredAt: localDayTimeIso(dateD1, 12, 0),
    actor: bobName,
    actorId: null,
    subject: e4Subject,
  });

  // Poll until all 4 events and their facets are committed before opening History.
  await expect
    .poll(async () => {
      const [feedARes, feedBRes, facetRes] = await Promise.all([
        request.get(`${BACKEND_URL}/api/feed?source=${encodeURIComponent(srcA)}&limit=10`, {
          headers: { Authorization: `Bearer ${viewerTok}` },
        }),
        request.get(`${BACKEND_URL}/api/feed?source=${encodeURIComponent(srcB)}&limit=10`, {
          headers: { Authorization: `Bearer ${viewerTok}` },
        }),
        request.get(`${BACKEND_URL}/api/feed/facets`, {
          headers: { Authorization: `Bearer ${viewerTok}` },
        }),
      ]);
      if (!feedARes.ok() || !feedBRes.ok() || !facetRes.ok()) {
        return false;
      }
      const feedA = (await feedARes.json()) as { items: Array<{ subject: string }> };
      const feedB = (await feedBRes.json()) as { items: Array<{ subject: string }> };
      const facets = (await facetRes.json()) as {
        sources: string[];
        types: string[];
        actors: Array<{ kind: string; value: string }>;
      };
      const subjects = new Set([...feedA.items, ...feedB.items].map((item) => item.subject));
      const allSubjectsReady = [e1Subject, e2Subject, e3Subject, e4Subject].every((s) =>
        subjects.has(s),
      );
      const facetsReady =
        facets.sources.includes(srcA) &&
        facets.sources.includes(srcB) &&
        facets.types.includes(typeA) &&
        facets.types.includes(typeB) &&
        facets.actors.some((a) => a.kind === "actor_id" && a.value === aliceId) &&
        facets.actors.some((a) => a.kind === "actor" && a.value === bobName);
      return allSubjectsReady && facetsReady;
    })
    .toBe(true);

  const assertShownAndExcluded = async (shown: string[], excluded: string[]) => {
    for (const s of shown) {
      await expect(page.locator("article", { hasText: s })).toBeVisible();
    }
    for (const s of excluded) {
      await expect(page.locator("article", { hasText: s })).toHaveCount(0);
    }
  };

  // Sign in and navigate to History via the navigation rail.
  await signInAsMemberUi(page, request);
  await Promise.all([
    page.waitForResponse((res) => {
      const url = new URL(res.url());
      return url.pathname === "/api/feed/facets" && res.status() === 200;
    }),
    page.waitForResponse((res) => {
      const url = new URL(res.url());
      return url.pathname === "/api/feed" && res.status() === 200;
    }),
    page.getByRole("link", { name: "History" }).click(),
  ]);
  await expect(page.getByRole("heading", { name: "History" })).toBeVisible();

  const personSelect = page.locator("#history-filter-person");
  const sourceSelect = page.locator("#history-filter-source");
  const typeSelect = page.locator("#history-filter-type");
  const fromInput = page.locator("#history-filter-from");
  const toInput = page.locator("#history-filter-to");
  const clearButton = page.getByRole("button", { name: "Clear filters" });

  // Verify the options loaded into the UI dropdowns.
  await expect(personSelect.locator(`option[value="actor_id:${aliceId}"]`)).toHaveCount(1);
  await expect(personSelect.locator(`option[value="actor:${bobName}"]`)).toHaveCount(1);
  await expect(sourceSelect.locator(`option[value="${srcA}"]`)).toHaveCount(1);
  await expect(typeSelect.locator(`option[value="${typeA}"]`)).toHaveCount(1);

  const clearAndWait = async () => {
    await waitForHistoryFeedResponse(
      page,
      () => clearButton.click(),
      (url) =>
        !url.searchParams.has("actorId") &&
        !url.searchParams.has("actor") &&
        !url.searchParams.has("source") &&
        !url.searchParams.has("type") &&
        !url.searchParams.has("from") &&
        !url.searchParams.has("to"),
    );
    await expect(clearButton).toBeDisabled();
  };

  // 1. Person filter (actorId): Alice -> E1, E3 shown; E2, E4 excluded.
  await waitForHistoryFeedResponse(
    page,
    () => personSelect.selectOption(`actor_id:${aliceId}`),
    (url) => url.searchParams.get("actorId") === aliceId && !url.searchParams.has("actor"),
  );
  await assertShownAndExcluded([e1Subject, e3Subject], [e2Subject, e4Subject]);

  // 2. Person filter (actor with null actorId): Bob -> E2, E4 shown; E1, E3 excluded.
  await clearAndWait();
  await waitForHistoryFeedResponse(
    page,
    () => personSelect.selectOption(`actor:${bobName}`),
    (url) => url.searchParams.get("actor") === bobName && !url.searchParams.has("actorId"),
  );
  await assertShownAndExcluded([e2Subject, e4Subject], [e1Subject, e3Subject]);

  // 3. Source filter: srcA -> E1, E2 shown; E3, E4 excluded.
  await clearAndWait();
  await waitForHistoryFeedResponse(
    page,
    () => sourceSelect.selectOption(srcA),
    (url) => url.searchParams.get("source") === srcA,
  );
  await assertShownAndExcluded([e1Subject, e2Subject], [e3Subject, e4Subject]);

  // 4. Type filter: typeA -> E1, E3 shown; E2, E4 excluded.
  await clearAndWait();
  await waitForHistoryFeedResponse(
    page,
    () => typeSelect.selectOption(typeA),
    (url) => url.searchParams.get("type") === typeA,
  );
  await assertShownAndExcluded([e1Subject, e3Subject], [e2Subject, e4Subject]);

  // 5. Date range filter (purely through UI date inputs): From=D-2, To=D-2 -> E1, E2 shown; E3 (D-4), E4 (D-1) excluded.
  await clearAndWait();
  await waitForHistoryFeedResponse(
    page,
    () => fromInput.fill(dateD2),
    (url) => url.searchParams.has("from"),
  );
  await waitForHistoryFeedResponse(
    page,
    () => toInput.fill(dateD2),
    (url) => url.searchParams.has("from") && url.searchParams.has("to"),
  );
  await assertShownAndExcluded([e1Subject, e2Subject], [e3Subject, e4Subject]);

  // 6. Combined filter: Alice + srcA + typeA + From/To=D-2 -> E1 only; E2, E3, E4 excluded.
  await waitForHistoryFeedResponse(
    page,
    () => personSelect.selectOption(`actor_id:${aliceId}`),
    (url) =>
      url.searchParams.get("actorId") === aliceId &&
      url.searchParams.has("from") &&
      url.searchParams.has("to"),
  );
  await waitForHistoryFeedResponse(
    page,
    () => sourceSelect.selectOption(srcA),
    (url) =>
      url.searchParams.get("actorId") === aliceId &&
      url.searchParams.get("source") === srcA &&
      url.searchParams.has("from") &&
      url.searchParams.has("to"),
  );
  await waitForHistoryFeedResponse(
    page,
    () => typeSelect.selectOption(typeA),
    (url) =>
      url.searchParams.get("actorId") === aliceId &&
      url.searchParams.get("source") === srcA &&
      url.searchParams.get("type") === typeA &&
      url.searchParams.has("from") &&
      url.searchParams.has("to"),
  );
  await assertShownAndExcluded([e1Subject], [e2Subject, e3Subject, e4Subject]);

  // 7. Clear filters resets URL query string and disables the button.
  await clearAndWait();
  expect(new URL(page.url()).search).toBe("");
});
