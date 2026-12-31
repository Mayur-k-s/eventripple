import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router-dom";
import { ApiError, apiClient } from "../api/client";
import type {
  FailedEventResponse,
  FeedAnalyticsResponse,
  FeedItemResponse,
  NotificationResponse,
} from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { ActivityChart } from "../components/ActivityChart";
import type { ConnectionState } from "../components/AppShell";
import { Button } from "../components/Button";
import { EventDetailDrawer } from "../components/EventDetailDrawer";
import { FeedRow } from "../components/FeedRow";
import { ShortcutsDialog } from "../components/ShortcutsDialog";
import { StatePanel } from "../components/StatePanel";
import { useFeedShortcuts } from "../hooks/useFeedShortcuts";
import {
  formatShortTime,
  getLocalDateKey,
  groupItemsByLocalDay,
  msUntilNextLocalMidnight,
} from "../lib/format";
import {
  SESSION_ENDED_MESSAGE,
  formatAppName,
  normalizeAppKey,
} from "../lib/labels";
import styles from "./LiveFeedPage.module.css";

type LoadState = "loading" | "ready" | "error";

const RECONNECT_DELAYS_MS = [1000, 2000, 4000, 8000, 15000];
const PAGE_LIMIT = 50;
const ANALYTICS_REFRESH_MS = 60_000;
const FULL_DATE_FORMATTER = new Intl.DateTimeFormat("en-GB", {
  weekday: "long",
  day: "numeric",
  month: "long",
});

function formatTodayHeading(dateKey: string): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateKey);
  if (!match) {
    return "Today";
  }
  const date = new Date(Number(match[1]), Number(match[2]) - 1, Number(match[3]));
  return FULL_DATE_FORMATTER.format(date);
}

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
  const { session, isAdmin, signOut } = useAuth();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const token = session?.token ?? "";

  const selectedSource = normalizeAppKey(searchParams.get("source"));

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
  const [freshIds, setFreshIds] = useState<Set<number>>(() => new Set());
  const [selectedItem, setSelectedItem] = useState<FeedItemResponse | null>(null);
  const [activeIndex, setActiveIndex] = useState<number | null>(null);
  const [helpOpen, setHelpOpen] = useState(false);

  // Analytics state (independent from feed so errors/loading never block the feed)
  const [analyticsData, setAnalyticsData] = useState<FeedAnalyticsResponse | null>(null);
  const [analyticsLoading, setAnalyticsLoading] = useState(true);
  const [analyticsError, setAnalyticsError] = useState<string | null>(null);
  const [analyticsNonce, setAnalyticsNonce] = useState(0);

  // Needs attention state (admins only)
  const [failedItems, setFailedItems] = useState<FailedEventResponse[]>([]);
  const [waitingNotifications, setWaitingNotifications] = useState<NotificationResponse[]>([]);
  const [failedNotifications, setFailedNotifications] = useState<NotificationResponse[]>([]);
  const [attentionLoading, setAttentionLoading] = useState(false);
  const [attentionError, setAttentionError] = useState<string | null>(null);
  const [attentionNonce, setAttentionNonce] = useState(0);
  const [confirmReplayId, setConfirmReplayId] = useState<number | null>(null);
  const [replayingId, setReplayingId] = useState<number | null>(null);
  const [attentionNotice, setAttentionNotice] = useState<string | null>(null);
  const [attentionActionError, setAttentionActionError] = useState<string | null>(null);

  const seenIdsRef = useRef<Set<number>>(new Set());
  const watermarkRef = useRef<number>(0);
  const hasConnectedOnceRef = useRef<boolean>(false);
  const freshTimersRef = useRef<number[]>([]);
  const selectedSourceRef = useRef<string>(selectedSource);
  selectedSourceRef.current = selectedSource;

  useEffect(() => {
    return () => {
      for (const timer of freshTimersRef.current) {
        window.clearTimeout(timer);
      }
      freshTimersRef.current = [];
    };
  }, []);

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
    signOut(SESSION_ENDED_MESSAGE);
  }, [signOut]);

  const queueIncomingItems = useCallback((incoming: FeedItemResponse[]) => {
    if (incoming.length === 0) {
      return;
    }
    const activeFilter = selectedSourceRef.current;
    const fresh: FeedItemResponse[] = [];
    for (const item of incoming) {
      if (activeFilter && normalizeAppKey(item.source) !== activeFilter) {
        continue;
      }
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
          {
            since,
            source: selectedSourceRef.current || undefined,
            limit: PAGE_LIMIT,
          },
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

  // Fetch initial feed page whenever source filter or reload changes.
  useEffect(() => {
    if (!token) {
      return;
    }
    const controller = new AbortController();
    setLoadState("loading");
    setLoadError(null);
    setOlderError(null);
    setPendingItems([]);
    setFreshIds(new Set());
    setActiveIndex(null);
    seenIdsRef.current = new Set();
    watermarkRef.current = 0;
    hasConnectedOnceRef.current = false;

    apiClient
      .getFeed(
        token,
        {
          source: selectedSource || undefined,
          limit: PAGE_LIMIT,
        },
        controller.signal,
      )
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
  }, [token, selectedSource, reloadNonce, handleUnauthorized]);

  // Load hourly analytics independently and refresh every 60s or when events are revealed.
  useEffect(() => {
    if (!token) {
      return;
    }
    const controller = new AbortController();
    setAnalyticsError(null);
    if (!analyticsData) {
      setAnalyticsLoading(true);
    }

    apiClient
      .getFeedAnalytics(token, 72, controller.signal)
      .then((res) => {
        if (!controller.signal.aborted) {
          setAnalyticsData(res);
          setAnalyticsLoading(false);
        }
      })
      .catch((err: unknown) => {
        if (controller.signal.aborted) {
          return;
        }
        if (err instanceof ApiError && err.status === 401) {
          handleUnauthorized();
          return;
        }
        setAnalyticsError("Activity graph couldn't load.");
        setAnalyticsLoading(false);
      });

    return () => controller.abort();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [token, analyticsNonce, handleUnauthorized]);

  useEffect(() => {
    if (!token) {
      return;
    }
    const timer = window.setInterval(() => {
      setAnalyticsNonce((n) => n + 1);
    }, ANALYTICS_REFRESH_MS);
    return () => window.clearInterval(timer);
  }, [token]);

  // Load Needs attention column for admins only.
  useEffect(() => {
    if (!token || !isAdmin) {
      return;
    }
    const controller = new AbortController();
    setAttentionLoading(true);
    setAttentionError(null);

    Promise.all([
      apiClient.listFailedEvents(token, { status: "FAILED", page: 0, size: 10 }, controller.signal),
      apiClient.listNotifications(token, { status: "PENDING", page: 0, size: 10 }, controller.signal),
      apiClient.listNotifications(token, { status: "FAILED", page: 0, size: 10 }, controller.signal),
    ])
      .then(([failedRes, pendingNotifRes, failedNotifRes]) => {
        if (controller.signal.aborted) {
          return;
        }
        setFailedItems(failedRes.items);
        setWaitingNotifications(pendingNotifRes.items);
        setFailedNotifications(failedNotifRes.items);
        setAttentionLoading(false);
      })
      .catch((err: unknown) => {
        if (controller.signal.aborted) {
          return;
        }
        if (err instanceof ApiError && err.status === 401) {
          handleUnauthorized();
          return;
        }
        setAttentionError("Couldn't load attention items.");
        setAttentionLoading(false);
      });

    return () => controller.abort();
  }, [token, isAdmin, attentionNonce, handleUnauthorized]);

  // Open SSE stream for live updates.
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

  function handleSelectSource(source: string) {
    const next = new URLSearchParams(searchParams);
    const key = normalizeAppKey(source);
    if (key) {
      next.set("source", key);
    } else {
      next.delete("source");
    }
    setSearchParams(next, { replace: true });
  }

  function handleShowPending() {
    const revealedIds = pendingItems.map((item) => item.id);
    setItems((current) => [...pendingItems, ...current].sort(compareNewestFirst));
    setPendingItems([]);
    setLastUpdated(new Date().toISOString());
    setAnalyticsNonce((n) => n + 1);

    if (revealedIds.length > 0) {
      setFreshIds((prev) => {
        const next = new Set(prev);
        for (const id of revealedIds) {
          next.add(id);
        }
        return next;
      });
      const timer = window.setTimeout(() => {
        setFreshIds((prev) => {
          const next = new Set(prev);
          for (const id of revealedIds) {
            next.delete(id);
          }
          return next;
        });
      }, 2200);
      freshTimersRef.current.push(timer);
    }
  }

  async function handleLoadOlder() {
    if (!nextCursor || loadingOlder) {
      return;
    }
    setLoadingOlder(true);
    setOlderError(null);
    try {
      const page = await apiClient.getFeed(token, {
        cursor: nextCursor,
        source: selectedSource || undefined,
        limit: PAGE_LIMIT,
      });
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
      setOlderError("Couldn't load earlier events. Try again.");
    } finally {
      setLoadingOlder(false);
    }
  }

  async function handleReplayFailed(item: FailedEventResponse) {
    if (replayingId !== null) {
      return;
    }
    setAttentionNotice(null);
    setAttentionActionError(null);
    setReplayingId(item.id);
    try {
      const res = await apiClient.replayFailedEvent(token, item.id);
      setConfirmReplayId(null);
      setAttentionNotice(`Tried event #${res.eventId} again.`);
      setAttentionNonce((n) => n + 1);
    } catch (err: unknown) {
      setConfirmReplayId(null);
      if (err instanceof ApiError && err.status === 401) {
        handleUnauthorized();
        return;
      }
      setAttentionActionError(
        err instanceof ApiError ? err.message : "Couldn't try this event again.",
      );
      if (err instanceof ApiError && err.status === 409) {
        setAttentionNonce((n) => n + 1);
      }
    } finally {
      setReplayingId(null);
    }
  }

  const orderedItems = useMemo(() => dayGroups.flatMap((g) => g.items), [dayGroups]);
  const activeItemId = activeIndex !== null ? orderedItems[activeIndex]?.id ?? null : null;

  function handleRevealOrRefresh() {
    if (pendingItems.length > 0) {
      handleShowPending();
    } else if (connectionState === "disconnected") {
      setReloadNonce((n) => n + 1);
    }
  }

  useFeedShortcuts({
    itemCount: orderedItems.length,
    activeIndex,
    disabled: selectedItem !== null || helpOpen,
    onActiveIndexChange: setActiveIndex,
    onOpenActive: () => {
      if (activeIndex !== null && orderedItems[activeIndex]) {
        setSelectedItem(orderedItems[activeIndex]);
      }
    },
    onRevealOrRefresh: handleRevealOrRefresh,
    onJumpToFilters: () => navigate("/history"),
    onToggleHelp: () => setHelpOpen((open) => !open),
  });

  const pendingLabel =
    pendingItems.length === 1
      ? "Show 1 new event"
      : `Show ${pendingItems.length} new events`;

  const statusLine =
    connectionState === "live"
      ? lastUpdated
        ? `Live. Last update ${formatShortTime(lastUpdated)}`
        : "Live"
      : connectionState === "connecting"
        ? "Connecting"
        : "Disconnected";

  const activeAppLabel = selectedSource ? formatAppName(selectedSource) : null;
  const attentionNotifications = useMemo(
    () => [...failedNotifications, ...waitingNotifications],
    [failedNotifications, waitingNotifications],
  );
  const hasAttentionItems = failedItems.length > 0 || attentionNotifications.length > 0;

  return (
    <div className={styles.page}>
      <section className={styles.activitySection} aria-label="Activity today">
        <div className={styles.topRow}>
          <h1 className={styles.dateTitle}>{formatTodayHeading(todayKey)}</h1>
          <div className={styles.statusArea}>
            <span
              role="status"
              className={[
                styles.statusText,
                connectionState === "disconnected" ? styles.statusDisconnected : "",
              ]
                .filter(Boolean)
                .join(" ")}
            >
              {statusLine}
            </span>
            {loadState === "ready" && connectionState === "disconnected" ? (
              <Button variant="secondary" onClick={() => setReloadNonce((n) => n + 1)}>
                Refresh
              </Button>
            ) : null}
          </div>
        </div>

        <ActivityChart
          data={analyticsData}
          loading={analyticsLoading}
          error={analyticsError}
          selectedSource={selectedSource}
          onSelectSource={handleSelectSource}
          onRetry={() => setAnalyticsNonce((n) => n + 1)}
        />
      </section>

      <div
        className={[
          styles.contentGrid,
          isAdmin ? styles.contentGridWithAside : styles.contentGridFull,
        ].join(" ")}
      >
        <section className={styles.feedColumn} aria-label="Feed events">
          <div className={styles.columnHeader}>
            <h2 className={styles.columnTitle}>
              {activeAppLabel ? `${activeAppLabel} events` : "Latest"}
            </h2>
            <div className={styles.columnHeaderActions}>
              {activeAppLabel ? (
                <button
                  type="button"
                  className={styles.textLinkButton}
                  onClick={() => handleSelectSource("")}
                >
                  Show all apps
                </button>
              ) : null}
              <button
                type="button"
                className={styles.textLinkButton}
                onClick={() => setHelpOpen(true)}
              >
                Shortcuts (?)
              </button>
            </div>
          </div>

          {connectionState === "disconnected" && loadState === "ready" ? (
            <div className={styles.disconnectedBanner} role="alert">
              <strong>Disconnected:</strong> Connection lost. New events will appear when you reconnect.
            </div>
          ) : null}

          {pendingItems.length > 0 ? (
            <div className={styles.newEventsBar}>
              <Button variant="primary" onClick={handleShowPending}>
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
              message={
                activeAppLabel ? `No events from ${activeAppLabel} yet.` : "No events yet."
              }
              actionLabel={activeAppLabel ? "Show all apps" : "Refresh"}
              onAction={() =>
                activeAppLabel ? handleSelectSource("") : setReloadNonce((n) => n + 1)
              }
            />
          ) : (
            <>
              <div className={styles.list}>
                {dayGroups.map((group) => (
                  <section
                    key={group.dateKey}
                    className={styles.dayGroup}
                    aria-labelledby={`day-heading-${group.dateKey}`}
                  >
                    <h3 id={`day-heading-${group.dateKey}`} className={styles.dayHeading}>
                      {group.heading}
                    </h3>
                    {group.items.map((item) => (
                      <FeedRow
                        key={item.id}
                        item={item}
                        isNew={freshIds.has(item.id)}
                        isActive={item.id === activeItemId}
                        onSelect={setSelectedItem}
                      />
                    ))}
                  </section>
                ))}
              </div>

              {olderError ? (
                <div className={styles.inlineError} role="alert">
                  {olderError}
                </div>
              ) : null}

              {nextCursor ? (
                <div className={styles.footerActions}>
                  <Button
                    variant="secondary"
                    onClick={() => void handleLoadOlder()}
                    loading={loadingOlder}
                    loadingLabel="Loading..."
                  >
                    Load earlier events
                  </Button>
                </div>
              ) : null}
            </>
          )}
        </section>

        {isAdmin ? (
          <aside className={styles.attentionColumn} aria-label="Needs attention">
            <h2 className={styles.attentionHeading}>Needs attention</h2>

            {attentionNotice ? (
              <div className={styles.attentionNotice} role="status">
                {attentionNotice}
              </div>
            ) : null}

            {attentionActionError ? (
              <div className={styles.inlineError} role="alert">
                {attentionActionError}
              </div>
            ) : null}

            {attentionLoading ? (
              <p className={styles.attentionMuted} role="status">
                Checking for problems...
              </p>
            ) : attentionError ? (
              <div className={styles.attentionItem}>
                <p className={styles.inlineError} role="alert">
                  {attentionError}
                </p>
                <button
                  type="button"
                  className={styles.textLinkButton}
                  onClick={() => setAttentionNonce((n) => n + 1)}
                >
                  Retry
                </button>
              </div>
            ) : !hasAttentionItems ? (
              <p className={styles.attentionMuted}>Nothing needs attention.</p>
            ) : (
              <>
                {failedItems.map((failed) => {
                  const isBroken = failed.eventId === null;
                  const appName = failed.source ? formatAppName(failed.source) : "An";
                  const heading = isBroken
                    ? "A broken message couldn't be read"
                    : `A ${appName} event couldn't be processed`;
                  const isConfirming = confirmReplayId === failed.id;
                  const isReplaying = replayingId === failed.id;

                  return (
                    <div key={`failed-${failed.id}`} className={styles.attentionItem}>
                      <div className={styles.attentionTitleError}>{heading}</div>
                      <p className={styles.attentionDetail}>
                        {failed.attempts !== null
                          ? `Failed ${failed.attempts} ${failed.attempts === 1 ? "time" : "times"}, last at ${formatShortTime(failed.failedAt)}.`
                          : `Failed at ${formatShortTime(failed.failedAt)}.`}{" "}
                        {isBroken
                          ? "It has no event and can't be retried."
                          : "It isn't in the feed."}
                      </p>
                      {!isBroken ? (
                        isConfirming ? (
                          <div className={styles.confirmRow} role="group" aria-label="Confirm try again">
                            <Button
                              variant="primary"
                              loading={isReplaying}
                              loadingLabel="Retrying..."
                              onClick={() => void handleReplayFailed(failed)}
                            >
                              Confirm try again
                            </Button>
                            <Button
                              variant="secondary"
                              disabled={isReplaying}
                              onClick={() => setConfirmReplayId(null)}
                            >
                              Cancel
                            </Button>
                          </div>
                        ) : (
                          <Button
                            variant="primary"
                            disabled={replayingId !== null}
                            onClick={() => {
                              setAttentionNotice(null);
                              setAttentionActionError(null);
                              setConfirmReplayId(failed.id);
                            }}
                          >
                            Try again
                          </Button>
                        )
                      ) : null}
                    </div>
                  );
                })}

                {attentionNotifications.map((notif) => {
                  const isFailed = notif.status === "FAILED";
                  return (
                    <div key={`notif-${notif.id}`} className={styles.attentionItem}>
                      <div className={isFailed ? styles.attentionTitleError : styles.attentionTitle}>
                        {isFailed ? "A Slack message failed" : "A Slack message is waiting"}
                      </div>
                      <p className={styles.attentionDetail}>
                        &ldquo;{notif.message}&rdquo;{" "}
                        {notif.lastError ? `${notif.lastError}. ` : ""}
                        {isFailed
                          ? `Stopped after ${notif.attempts} attempts.`
                          : `Next try at ${formatShortTime(notif.nextAttemptAt)}.`}
                      </p>
                      <Link className={styles.attentionLink} to="/deliveries">
                        See Slack deliveries
                      </Link>
                    </div>
                  );
                })}
              </>
            )}

            <p className={styles.shortcutHint}>
              Keyboard: J and K move through the feed, Enter opens an event.
            </p>
          </aside>
        ) : null}
      </div>

      {selectedItem ? (
        <EventDetailDrawer item={selectedItem} onClose={() => setSelectedItem(null)} />
      ) : null}
      {helpOpen ? <ShortcutsDialog onClose={() => setHelpOpen(false)} /> : null}
    </div>
  );
}
