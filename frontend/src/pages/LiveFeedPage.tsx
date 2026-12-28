import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { AlertCircle, WifiOff } from "lucide-react";
import { ApiError, apiClient } from "../api/client";
import type { FeedItemResponse } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import type { ConnectionState } from "../components/AppShell";
import { Button } from "../components/Button";
import { FeedRow } from "../components/FeedRow";
import { StatePanel } from "../components/StatePanel";
import {
  formatTime,
  getLocalDateKey,
  groupItemsByLocalDay,
  msUntilNextLocalMidnight,
} from "../lib/format";
import styles from "./LiveFeedPage.module.css";

type LoadState = "loading" | "ready" | "error";

const RECONNECT_DELAYS_MS = [1000, 2000, 4000, 8000, 15000];
const PAGE_LIMIT = 50;

function compareNewestFirst(a: FeedItemResponse, b: FeedItemResponse): number {
  const timeDiff = Date.parse(b.occurredAt) - Date.parse(a.occurredAt);
  if (timeDiff !== 0) {
    return timeDiff;
  }
  return b.id - a.id;
}

export interface LiveFeedPageProps {
  connectionState: ConnectionState;
  onConnectionStateChange: (state: ConnectionState) => void;
}

export function LiveFeedPage({
  connectionState,
  onConnectionStateChange,
}: LiveFeedPageProps) {
  const { session, signOut } = useAuth();
  const token = session?.token ?? "";

  const [loadState, setLoadState] = useState<LoadState>("loading");
  const [loadError, setLoadError] = useState<string | null>(null);
  const [items, setItems] = useState<FeedItemResponse[]>([]);
  const [pendingItems, setPendingItems] = useState<FeedItemResponse[]>([]);
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [olderError, setOlderError] = useState<string | null>(null);
  const [lastUpdated, setLastUpdated] = useState<string | null>(null);
  const [reloadNonce, setReloadNonce] = useState(0);
  const [todayKey, setTodayKey] = useState<string>(() => getLocalDateKey(new Date()));

  const seenIdsRef = useRef<Set<number>>(new Set());
  const watermarkRef = useRef<number>(0);
  const hasConnectedOnceRef = useRef<boolean>(false);

  // Keep "Today" / "Yesterday" headings accurate across local midnight and wake-from-sleep.
  useEffect(() => {
    const syncToday = () => {
      const nextKey = getLocalDateKey(new Date());
      setTodayKey((prev) => (prev === nextKey ? prev : nextKey));
    };

    const timer = window.setTimeout(syncToday, msUntilNextLocalMidnight());
    const handleVisibility = () => {
      if (document.visibilityState === "visible") {
        syncToday();
      }
    };
    document.addEventListener("visibilitychange", handleVisibility);

    return () => {
      window.clearTimeout(timer);
      document.removeEventListener("visibilitychange", handleVisibility);
    };
  }, [todayKey]);

  const dayGroups = useMemo(() => groupItemsByLocalDay(items, todayKey), [items, todayKey]);

  const handleUnauthorized = useCallback(() => {
    signOut("Your session has ended. Paste a new token to continue.");
  }, [signOut]);

  const queueIncomingItems = useCallback((incoming: FeedItemResponse[]) => {
    if (incoming.length === 0) {
      return;
    }
    const fresh: FeedItemResponse[] = [];
    for (const item of incoming) {
      if (!seenIdsRef.current.has(item.id)) {
        seenIdsRef.current.add(item.id);
        fresh.push(item);
      }
    }
    if (fresh.length === 0) {
      return;
    }
    setPendingItems((current) => [...fresh, ...current].sort(compareNewestFirst));
  }, []);

  const catchUpSinceWatermark = useCallback(
    async (signal: AbortSignal) => {
      let since = watermarkRef.current;
      let hasMore = true;

      while (hasMore && !signal.aborted) {
        const response = await apiClient.getFeedUpdates(
          token,
          { since, limit: PAGE_LIMIT },
          signal,
        );
        queueIncomingItems(response.items);
        if (response.watermark > watermarkRef.current) {
          watermarkRef.current = response.watermark;
        }
        since = response.watermark;
        hasMore = response.hasMore;
      }

      if (!signal.aborted) {
        setLastUpdated(new Date().toISOString());
      }
    },
    [token, queueIncomingItems],
  );

  // Initial feed fetch
  useEffect(() => {
    if (!token) {
      return;
    }
    const controller = new AbortController();
    setLoadState("loading");
    setLoadError(null);
    setOlderError(null);
    setPendingItems([]);
    seenIdsRef.current = new Set();
    watermarkRef.current = 0;
    hasConnectedOnceRef.current = false;

    apiClient
      .getFeed(token, { limit: PAGE_LIMIT }, controller.signal)
      .then((page) => {
        if (controller.signal.aborted) {
          return;
        }
        for (const item of page.items) {
          seenIdsRef.current.add(item.id);
        }
        watermarkRef.current = page.watermark;
        setItems(page.items);
        setNextCursor(page.nextCursor);
        setLastUpdated(new Date().toISOString());
        setLoadState("ready");
      })
      .catch((err: unknown) => {
        if (controller.signal.aborted) {
          return;
        }
        if (err instanceof ApiError && err.status === 401) {
          handleUnauthorized();
          return;
        }
        setLoadError("Can't load events right now.");
        setLoadState("error");
      });

    return () => controller.abort();
  }, [token, reloadNonce, handleUnauthorized]);

  // Live stream connection with reconnect & catch-up
  useEffect(() => {
    if (!token || loadState !== "ready") {
      return;
    }
    const controller = new AbortController();
    let reconnectTimer: number | null = null;
    let attempt = 0;
    let stopped = false;

    async function connect() {
      if (stopped || controller.signal.aborted) {
        return;
      }
      onConnectionStateChange(hasConnectedOnceRef.current ? "disconnected" : "connecting");

      try {
        await apiClient.openFeedStream(
          token,
          {
            onOpen: () => {
              const wasReconnect = hasConnectedOnceRef.current;
              hasConnectedOnceRef.current = true;
              attempt = 0;
              onConnectionStateChange("live");
              setLastUpdated(new Date().toISOString());
              if (wasReconnect) {
                catchUpSinceWatermark(controller.signal).catch((err: unknown) => {
                  if (controller.signal.aborted) {
                    return;
                  }
                  if (err instanceof ApiError && err.status === 401) {
                    stopped = true;
                    handleUnauthorized();
                  }
                });
              }
            },
            onItem: (item) => {
              queueIncomingItems([item]);
              setLastUpdated(new Date().toISOString());
            },
            onHeartbeat: () => {
              setLastUpdated(new Date().toISOString());
            },
          },
          controller.signal,
        );
      } catch (err: unknown) {
        if (stopped || controller.signal.aborted) {
          return;
        }
        if (err instanceof ApiError && err.status === 401) {
          stopped = true;
          handleUnauthorized();
          return;
        }
      }

      if (stopped || controller.signal.aborted) {
        return;
      }
      hasConnectedOnceRef.current = true;
      onConnectionStateChange("disconnected");
      const delay = RECONNECT_DELAYS_MS[Math.min(attempt, RECONNECT_DELAYS_MS.length - 1)];
      attempt += 1;
      reconnectTimer = window.setTimeout(() => {
        void connect();
      }, delay);
    }

    void connect();

    return () => {
      stopped = true;
      if (reconnectTimer !== null) {
        window.clearTimeout(reconnectTimer);
      }
      controller.abort();
    };
  }, [
    token,
    loadState,
    onConnectionStateChange,
    catchUpSinceWatermark,
    queueIncomingItems,
    handleUnauthorized,
  ]);

  function handleShowPending() {
    setItems((current) => [...pendingItems, ...current].sort(compareNewestFirst));
    setPendingItems([]);
    setLastUpdated(new Date().toISOString());
  }

  async function handleLoadOlder() {
    if (!nextCursor || loadingOlder) {
      return;
    }
    setLoadingOlder(true);
    setOlderError(null);
    try {
      const page = await apiClient.getFeed(token, { cursor: nextCursor, limit: PAGE_LIMIT });
      const fresh: FeedItemResponse[] = [];
      for (const item of page.items) {
        if (!seenIdsRef.current.has(item.id)) {
          seenIdsRef.current.add(item.id);
          fresh.push(item);
        }
      }
      setItems((current) => [...current, ...fresh]);
      setNextCursor(page.nextCursor);
      setLastUpdated(new Date().toISOString());
    } catch (err: unknown) {
      if (err instanceof ApiError && err.status === 401) {
        handleUnauthorized();
        return;
      }
      setOlderError("Couldn't load older events. Try again.");
    } finally {
      setLoadingOlder(false);
    }
  }

  const pendingLabel =
    pendingItems.length === 1 ? "1 new event" : `${pendingItems.length} new events`;

  return (
    <section className={styles.page} aria-labelledby="live-feed-heading">
      <header className={styles.header}>
        <div className={styles.titleGroup}>
          <h1 id="live-feed-heading" className={styles.title}>
            Live feed
          </h1>
          <p className={`${styles.statusLine} tabular`}>
            {connectionState === "live" ? (
              <span className={styles.liveLabel}>Live</span>
            ) : connectionState === "connecting" ? (
              <span>Connecting</span>
            ) : (
              <span>Disconnected</span>
            )}
            {lastUpdated ? ` · Updated ${formatTime(lastUpdated)}` : ""}
          </p>
        </div>
        {loadState === "ready" && items.length > 0 ? (
          <Button variant="ghost" onClick={() => setReloadNonce((n) => n + 1)}>
            Refresh
          </Button>
        ) : null}
      </header>

      {connectionState === "disconnected" && loadState === "ready" ? (
        <div className={styles.disconnectedBanner} role="alert">
          <WifiOff className={styles.bannerIcon} size={18} strokeWidth={1.75} aria-hidden="true" />
          <span>Connection lost. New events will appear when you reconnect.</span>
        </div>
      ) : null}

      {pendingItems.length > 0 ? (
        <div className={styles.newEventsBar}>
          <Button variant="accent" onClick={handleShowPending}>
            {pendingLabel}
          </Button>
        </div>
      ) : null}

      {loadState === "loading" ? (
        <StatePanel kind="loading" />
      ) : loadState === "error" ? (
        <StatePanel
          kind="error"
          message={loadError ?? "Can't load events right now."}
          actionLabel="Retry"
          onAction={() => setReloadNonce((n) => n + 1)}
        />
      ) : items.length === 0 ? (
        <StatePanel
          kind="empty"
          message="No events yet."
          actionLabel="Refresh"
          onAction={() => setReloadNonce((n) => n + 1)}
        />
      ) : (
        <>
          <div className={styles.list} aria-label="Feed events">
            {dayGroups.map((group) => (
              <section
                key={group.dateKey}
                className={styles.dayGroup}
                aria-labelledby={`day-heading-${group.dateKey}`}
              >
                <h2 id={`day-heading-${group.dateKey}`} className={styles.dayHeading}>
                  {group.heading}
                </h2>
                {group.items.map((item) => (
                  <FeedRow key={item.id} item={item} />
                ))}
              </section>
            ))}
          </div>

          {olderError ? (
            <div className={styles.loadOlderError} role="alert">
              <AlertCircle size={16} strokeWidth={1.75} aria-hidden="true" />
              <span>{olderError}</span>
            </div>
          ) : null}

          {nextCursor ? (
            <div className={styles.footerActions}>
              <Button variant="secondary" onClick={() => void handleLoadOlder()} disabled={loadingOlder}>
                {loadingOlder ? "Loading…" : "Load older"}
              </Button>
            </div>
          ) : null}
        </>
      )}
    </section>
  );
}
