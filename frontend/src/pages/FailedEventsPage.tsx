import { useEffect, useState } from "react";
import { ApiError, apiClient } from "../api/client";
import type { FailedEventResponse, FailedEventStatus } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { Button } from "../components/Button";
import { Select } from "../components/Input";
import { SourceBadge } from "../components/SourceBadge";
import { StatePanel } from "../components/StatePanel";
import {
  SESSION_ENDED_MESSAGE,
  formatAppName,
  formatFailedStatus,
} from "../lib/labels";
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
          signOut(SESSION_ENDED_MESSAGE);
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
      setNotice(`Tried event #${result.eventId} again. Status is now ${formatFailedStatus(result.status)}.`);
      setReloadNonce((n) => n + 1);
    } catch (err: unknown) {
      setConfirmingId(null);
      if (err instanceof ApiError && err.status === 401) {
        signOut(SESSION_ENDED_MESSAGE);
        return;
      }
      if (err instanceof ApiError && err.status === 403) {
        setActionError("Only admins can try failed events again.");
        return;
      }
      if (err instanceof ApiError && err.status === 409) {
        setActionError(err.message || "This event can't be tried again.");
        setReloadNonce((n) => n + 1);
        return;
      }
      setActionError(err instanceof ApiError ? err.message : "Couldn't try this event again.");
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
            <option value="FAILED">Needs retry</option>
            <option value="REPLAYED">Tried again</option>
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
          {actionError}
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
              const whatHappened = isBroken
                ? `A broken message (#${item.id}) couldn't be read`
                : `A ${formatAppName(item.source)} event (#${item.eventId}) couldn't be processed`;

              return (
                <article key={item.id} className={styles.row}>
                  <div className={styles.rowMain}>
                    <div className={styles.rowTop}>
                      <h2 className={isBroken || item.status === "FAILED" ? styles.titleError : styles.title}>
                        {whatHappened}
                      </h2>
                      <span
                        className={
                          item.status === "REPLAYED" ? styles.statusDone : styles.statusFailed
                        }
                      >
                        {formatFailedStatus(item.status)}
                      </span>
                    </div>

                    <p className={styles.reason}>Why: {item.reason}</p>

                    <div className={styles.metaRow}>
                      {!isBroken ? <SourceBadge source={item.source} /> : null}
                      <span>When: {formatDateTime(item.failedAt)}</span>
                      <span>
                        Attempts: {item.attempts === null ? "Unknown" : item.attempts}
                      </span>
                      {item.externalId ? <span>ID: {item.externalId}</span> : null}
                      {item.replayedAt ? (
                        <span>Tried again: {formatDateTime(item.replayedAt)}</span>
                      ) : null}
                    </div>
                  </div>

                  <div className={styles.actions}>
                    {isBroken ? (
                      <span className={styles.brokenNote}>
                        No linked event. Cannot be retried.
                      </span>
                    ) : canReplay ? (
                      isConfirming ? (
                        <div className={styles.confirmBox} role="group" aria-label="Confirm try again">
                          <span>Try event #{item.eventId} again?</span>
                          <Button
                            variant="primary"
                            loading={isReplaying}
                            loadingLabel="Retrying..."
                            onClick={() => void handleConfirmReplay(item)}
                          >
                            Confirm try again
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
                          variant="primary"
                          disabled={replayingId !== null}
                          onClick={() => {
                            setNotice(null);
                            setActionError(null);
                            setConfirmingId(item.id);
                          }}
                        >
                          Try again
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
              <span className={styles.pageInfo}>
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
