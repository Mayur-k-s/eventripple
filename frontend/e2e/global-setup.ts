import { request } from "@playwright/test";
import {
  BACKEND_URL,
  EXPECTED_E2E_DB,
  getE2eDbName,
  queryE2eDb,
  userToken,
} from "./helpers";

interface FeedPage {
  items: Array<{ id: number }>;
  watermark: number;
}

interface Facets {
  types: string[];
  sources: string[];
}

export default async function globalSetup(): Promise<void> {
  // 1. Refuse any database name other than eventripple_e2e.
  const dbName = getE2eDbName();

  // 2. Verify backend health is UP.
  const api = await request.newContext({ baseURL: BACKEND_URL });
  try {
    const healthRes = await api.get("/actuator/health");
    if (!healthRes.ok()) {
      throw new Error(
        `Backend at ${BACKEND_URL} is not healthy (HTTP ${healthRes.status()}). ` +
          `Start it with DB_NAME=${EXPECTED_E2E_DB}.`,
      );
    }

    // 3. Read current state of eventripple_e2e directly from MySQL.
    const dbStatsRaw = queryE2eDb(
      "SELECT COUNT(*), COALESCE(MAX(id), 0) FROM feed_item;",
    );
    const [dbCountStr, dbMaxIdStr] = dbStatsRaw.split(/\s+/);
    const dbCount = Number(dbCountStr);
    const dbMaxId = Number(dbMaxIdStr);
    if (!Number.isFinite(dbCount) || !Number.isFinite(dbMaxId)) {
      throw new Error(`Could not read feed_item stats from ${dbName}: '${dbStatsRaw}'`);
    }

    const dbSourcesRaw = queryE2eDb(
      "SELECT value FROM feed_facet WHERE kind = 'source' ORDER BY value;",
    );
    const dbSources = new Set(dbSourcesRaw ? dbSourcesRaw.split(/\r?\n/).filter(Boolean) : []);
    const dbTypesRaw = queryE2eDb(
      "SELECT value FROM feed_facet WHERE kind = 'type' ORDER BY value;",
    );
    const dbTypes = new Set(dbTypesRaw ? dbTypesRaw.split(/\r?\n/).filter(Boolean) : []);

    // 4. Compare live backend API output against eventripple_e2e without writing a single row.
    const tok = userToken();
    const feedRes = await api.get("/api/feed?limit=1", {
      headers: { Authorization: `Bearer ${tok}` },
    });
    if (!feedRes.ok()) {
      throw new Error(
        `GET /api/feed?limit=1 failed with HTTP ${feedRes.status()}: ${await feedRes.text()}`,
      );
    }
    const feed = (await feedRes.json()) as FeedPage;

    const facetsRes = await api.get("/api/feed/facets", {
      headers: { Authorization: `Bearer ${tok}` },
    });
    if (!facetsRes.ok()) {
      throw new Error(
        `GET /api/feed/facets failed with HTTP ${facetsRes.status()}: ${await facetsRes.text()}`,
      );
    }
    const facets = (await facetsRes.json()) as Facets;

    const fail = (reason: string): never => {
      throw new Error(
        `E2E safety guard aborted: backend at ${BACKEND_URL} does NOT appear to be connected to '${dbName}'. ` +
          `${reason}\n` +
          `Stop the dev backend and restart with: DB_NAME=${EXPECTED_E2E_DB} EVENTRIPPLE_NOTIFY_MODE=mock ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev`,
      );
    };

    if (feed.watermark > dbMaxId) {
      fail(`API watermark (${feed.watermark}) exceeds ${dbName} MAX(id) (${dbMaxId}).`);
    }

    if (dbCount === 0 && (feed.items.length > 0 || feed.watermark > 0)) {
      fail(`${dbName}.feed_item is empty, but API returned ${feed.items.length} item(s) (watermark=${feed.watermark}).`);
    }

    if (dbCount > 0 && feed.items.length > 0) {
      const topId = feed.items[0].id;
      const existsRaw = queryE2eDb(
        `SELECT COUNT(*) FROM feed_item WHERE id = ${Number(topId)};`,
      );
      if (Number(existsRaw) !== 1) {
        fail(`API top feed_item id=${topId} does not exist in ${dbName}.`);
      }
    }

    for (const source of facets.sources) {
      if (!dbSources.has(source)) {
        fail(`API facet source '${source}' is not present in ${dbName}.feed_facet.`);
      }
    }
    for (const type of facets.types) {
      if (!dbTypes.has(type)) {
        fail(`API facet type '${type}' is not present in ${dbName}.feed_facet.`);
      }
    }

    // 5. Prove the API can see an empty-or-matching count (guard catches stale/wrong DB too).
    if (facets.sources.length !== dbSources.size || facets.types.length !== dbTypes.size) {
      fail(
        `Facet counts differ between API (${facets.sources.length} sources, ${facets.types.length} types) ` +
          `and ${dbName} (${dbSources.size} sources, ${dbTypes.size} types).`,
      );
    }
  } finally {
    await api.dispose();
  }
}
