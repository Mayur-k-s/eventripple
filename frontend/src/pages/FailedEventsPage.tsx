import { useEffect, useState } from "react";
import { AlertTriangle, CheckCircle2, RotateCcw } from "lucide-react";
import { ApiError, apiClient } from "../api/client";
import type { FailedEventResponse, FailedEventStatus } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { Button } from "../components/Button";
import { ICON_SIZE, ICON_STROKE } from "../components/Icon";
import { Select } from "../components/Input";
import { SourceBadge } from "../components/SourceBadge";
import { StatePanel } from "../components/StatePanel";
import styles from "./FailedEventsPage.module.css";

type LoadState = "loading" | "ready" | "error";

const PAGE_SIZE = 20;

function formatDateTime(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return iso;
  }
  return date.toLocaleString([], {
    day: "numeric",
    month: "short",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hour12: false,
  });
}

export function FailedEventsPage() {
  const { session, signOut } = useAuth();
  const token = session?.token ?? "";

  const [statusFilter, setStatusFilter] = useState<"" | FailedEventStatus>("");
  const [page, setPage] = useState(0);
  const [reloadNonce, setReloadNonce] = useState(0);

  const [loadState, setLoadState] = useState<LoadState>("loading");
  const [loadError, setLoadError] = useState<string | null>(null);
  const [items, setItems] = useState<FailedEventResponse[]>([]);
  const [totalElements, setTotalElements] = useState(0);
  const [totalPages, setTotalPages] = useState(0);

  const [confirmingId, setConfirmingId] = useState<number | null>(null);
  const [replayingId, setReplayingId] = useState<number | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  useEffect(() => {
    if (!token) {
      return;
    }
    const controller = new AbortController();
    setLoadState("loading");
    setLoadError(null);

    apiClient
      .listFailedEvents(
        token,
        {
          status: statusFilter || undefined,
          page,
          size: PAGE_SIZE,
        },
        controller.signal,
      )
      .then((res) => {
        if (controller.signal.aborted) {
          return;
        }
        setItems(res.items);
        setTotalElements(res.totalElements);
        setTotalPages(res.totalPages);
        setLoadState("ready");
      })
      .catch((err: unknown) => {
        if (controller.signal.aborted) {
          return;
        }
        if (err instanceof ApiError && err.status === 401) {
          signOut("Your session has ended. Paste a new token to continue.");
          return;
        }
        if (err instanceof ApiError && err.status === 403) {
          setLoadError("Only admins can view failed events.");
          setLoadState("error");
          return;
        }
        setLoadError("Can't load failed events right now.");
        setLoadState("error");
      });

    return () => controller.abort();
  }, [token, statusFilter, page, reloadNonce, signOut]);

  async function handleConfirmReplay(item: FailedEventResponse) {
    if (replayingId !== null) {
      return;
    }
    setNotice(null);
    setActionError(null);
    setReplayingId(item.id);
    try {
      const result = await apiClient.replayFailedEvent(token, item.id);
      setConfirmingId(null);
      setNotice(`Replay queued for event #${result.eventId}. Status is now ${result.status}.`);
      setReloadNonce((n) => n + 1);
    } catch (err: unknown) {
      setConfirmingId(null);
      if (err instanceof ApiError && err.status === 401) {
        signOut("Your session has ended. Paste a new token to continue.");
        return;
      }
      if (err instanceof ApiError && err.status === 403) {
        setActionError("Only admins can replay failed events.");
        return;
      }
      if (err instanceof ApiError && err.status === 409) {
        setActionError(err.message || "This event can't be replayed.");
        setReloadNonce((n) => n + 1);
        return;
      }
      setActionError(err instanceof ApiError ? err.message : "Couldn't replay this event.");
    } finally {
      setReplayingId(null);
    }
  }

  return (
    <section className={styles.page} aria-labelledby="failed-events-heading">
      <header className={styles.header}>
        <h1 id="failed-events-heading">Failed events</h1>
        <div className={styles.filterGroup}>
          <Select
            id="failed-status-filter"
            label="Status"
            value={statusFilter}
            onChange={(event) => {
              setStatusFilter(event.target.value as "" | FailedEventStatus);
              setPage(0);
              setConfirmingId(null);
            }}
          >
            <option value="">All statuses</option>
            <option value="FAILED">Failed</option>
            <option value="REPLAYED">Replayed</option>
          </Select>
        </div>
      </header>

      {notice ? (
        <div className={styles.notice} role="status">
          {notice}
        </div>
      ) : null}

      {actionError ? (
        <div className={styles.errorBanner} role="alert">
          <strong>Error:</strong> {actionError}
        </div>
      ) : null}

      {loadState === "loading" ? (
        <StatePanel kind="loading" />
      ) : loadState === "error" ? (
        <StatePanel
          kind="error"
          message={loadError ?? "Can't load failed events right now."}
          actionLabel="Retry"
          onAction={() => setReloadNonce((n) => n + 1)}
        />
      ) : items.length === 0 ? (
        <StatePanel
          kind="empty"
          message={statusFilter ? "No failed events match this status." : "No failed events."}
          actionLabel={statusFilter ? "Show all" : undefined}
          onAction={
            statusFilter
              ? () => {
                  setStatusFilter("");
                  setPage(0);
                }
              : undefined
          }
        />
      ) : (
        <>
          <div className={styles.list} aria-label="Failed event list">
            {items.map((item) => {
              const isBroken = item.eventId === null;
              const canReplay = !isBroken && item.status === "FAILED";
              const isConfirming = confirmingId === item.id;
              const isReplaying = replayingId === item.id;
              const titleText = isBroken
                ? `Broken message #${item.id}`
                : `${item.source ?? "unknown"} event #${item.eventId}`;

              return (
                <article key={item.id} className={styles.row}>
                  <div className={styles.rowTop}>
                    <div className={styles.identity}>
                      {!isBroken ? <SourceBadge source={item.source} /> : null}
                      <span className={styles.eventTitle}>{titleText}</span>
                    </div>
                    <span
                      className={[
                        styles.statusBadge,
                        item.status === "REPLAYED" ? styles.statusReplayed : styles.statusFailed,
                      ].join(" ")}
                    >
                      {item.status === "REPLAYED" ? (
                        <CheckCircle2 size={ICON_SIZE} strokeWidth={ICON_STROKE} aria-hidden="true" />
                      ) : (
                        <AlertTriangle size={ICON_SIZE} strokeWidth={ICON_STROKE} aria-hidden="true" />
                      )}
                      {item.status}
                    </span>
                  </div>

                  <p className={styles.reason}>Reason: {item.reason}</p>

                  <div className={`${styles.metaRow} tabular`}>
                    <span>
                      Attempts: {item.attempts === null ? "—" : item.attempts}
                    </span>
                    {item.externalId ? <span>ID: {item.externalId}</span> : null}
                    <span>Failed: {formatDateTime(item.failedAt)}</span>
                    {item.replayedAt ? <span>Replayed: {formatDateTime(item.replayedAt)}</span> : null}
                  </div>

                  <div className={styles.actions}>
                    {isBroken ? (
                      <span className={styles.brokenNote}>
                        Malformed message with no linked event. Cannot be replayed.
                      </span>
                    ) : canReplay ? (
                      isConfirming ? (
                        <div className={styles.confirmBox} role="group" aria-label="Confirm replay">
                          <span>Replay event #{item.eventId}?</span>
                          <Button
                            variant="primary"
                            loading={isReplaying}
                            loadingLabel="Replaying..."
                            onClick={() => void handleConfirmReplay(item)}
                          >
                            Confirm replay
                          </Button>
                          <Button
                            variant="secondary"
                            disabled={isReplaying}
                            onClick={() => setConfirmingId(null)}
                          >
                            Cancel
                          </Button>
                        </div>
                      ) : (
                        <Button
                          variant="secondary"
                          disabled={replayingId !== null}
                          onClick={() => {
                            setNotice(null);
                            setActionError(null);
                            setConfirmingId(item.id);
                          }}
                        >
                          <RotateCcw size={ICON_SIZE} strokeWidth={ICON_STROKE} aria-hidden="true" />
                          Replay
                        </Button>
                      )
                    ) : null}
                  </div>
                </article>
              );
            })}
          </div>

          {totalPages > 1 ? (
            <nav className={styles.pagination} aria-label="Failed events pagination">
              <span className={`${styles.pageInfo} tabular`}>
                Page {page + 1} of {totalPages} ({totalElements} total)
              </span>
              <div className={styles.pageButtons}>
                <Button
                  variant="secondary"
                  disabled={page === 0}
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                >
                  Previous
                </Button>
                <Button
                  variant="secondary"
                  disabled={page + 1 >= totalPages}
                  onClick={() => setPage((p) => p + 1)}
                >
                  Next
                </Button>
              </div>
            </nav>
          ) : null}
        </>
      )}
    </section>
  );
}
