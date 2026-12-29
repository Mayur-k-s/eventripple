import { useEffect, useState } from "react";
import { AlertTriangle, CheckCircle2, Clock } from "lucide-react";
import { ApiError, apiClient } from "../api/client";
import type { NotificationResponse, NotificationStatus } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { Button } from "../components/Button";
import { FeedItemIcon, ICON_SIZE, ICON_STROKE } from "../components/Icon";
import { Select } from "../components/Input";
import { SourceBadge } from "../components/SourceBadge";
import { StatePanel } from "../components/StatePanel";
import styles from "./SlackDeliveriesPage.module.css";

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

function StatusBadge({ status }: { status: NotificationStatus }) {
  if (status === "SENT") {
    return (
      <span className={`${styles.statusBadge} ${styles.statusSent}`}>
        <CheckCircle2 size={ICON_SIZE} strokeWidth={ICON_STROKE} aria-hidden="true" />
        SENT
      </span>
    );
  }
  if (status === "FAILED") {
    return (
      <span className={`${styles.statusBadge} ${styles.statusFailed}`}>
        <AlertTriangle size={ICON_SIZE} strokeWidth={ICON_STROKE} aria-hidden="true" />
        FAILED
      </span>
    );
  }
  return (
    <span className={`${styles.statusBadge} ${styles.statusPending}`}>
      <Clock size={ICON_SIZE} strokeWidth={ICON_STROKE} aria-hidden="true" />
      PENDING
    </span>
  );
}

export function SlackDeliveriesPage() {
  const { session, signOut } = useAuth();
  const token = session?.token ?? "";

  const [statusFilter, setStatusFilter] = useState<"" | NotificationStatus>("");
  const [page, setPage] = useState(0);
  const [reloadNonce, setReloadNonce] = useState(0);

  const [loadState, setLoadState] = useState<LoadState>("loading");
  const [loadError, setLoadError] = useState<string | null>(null);
  const [items, setItems] = useState<NotificationResponse[]>([]);
  const [totalElements, setTotalElements] = useState(0);
  const [totalPages, setTotalPages] = useState(0);

  useEffect(() => {
    if (!token) {
      return;
    }
    const controller = new AbortController();
    setLoadState("loading");
    setLoadError(null);

    apiClient
      .listNotifications(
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
          setLoadError("Only admins can view Slack deliveries.");
          setLoadState("error");
          return;
        }
        setLoadError("Can't load Slack deliveries right now.");
        setLoadState("error");
      });

    return () => controller.abort();
  }, [token, statusFilter, page, reloadNonce, signOut]);

  return (
    <section className={styles.page} aria-labelledby="slack-deliveries-heading">
      <header className={styles.header}>
        <h1 id="slack-deliveries-heading">Slack deliveries</h1>
        <div className={styles.filterGroup}>
          <Select
            id="deliveries-status-filter"
            label="Status"
            value={statusFilter}
            onChange={(event) => {
              setStatusFilter(event.target.value as "" | NotificationStatus);
              setPage(0);
            }}
          >
            <option value="">All statuses</option>
            <option value="PENDING">Pending</option>
            <option value="SENT">Sent</option>
            <option value="FAILED">Failed</option>
          </Select>
        </div>
      </header>

      {loadState === "loading" ? (
        <StatePanel kind="loading" />
      ) : loadState === "error" ? (
        <StatePanel
          kind="error"
          message={loadError ?? "Can't load Slack deliveries right now."}
          actionLabel="Retry"
          onAction={() => setReloadNonce((n) => n + 1)}
        />
      ) : items.length === 0 ? (
        <StatePanel
          kind="empty"
          message={
            statusFilter ? "No Slack deliveries match this status." : "No Slack deliveries yet."
          }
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
          <div className={styles.list} aria-label="Slack delivery list">
            {items.map((item) => (
              <article key={item.id} className={styles.row}>
                <div className={styles.rowTop}>
                  <div className={styles.identity}>
                    <SourceBadge source={item.eventSource} />
                    <FeedItemIcon eventType={item.eventType} />
                    <span className={styles.eventTitle}>
                      {item.eventSource} event #{item.eventId}
                    </span>
                    <span className={styles.eventType}>{item.eventType}</span>
                  </div>
                  <StatusBadge status={item.status} />
                </div>

                <p className={styles.message}>{item.message}</p>

                {item.lastError ? (
                  <p className={styles.errorText}>Last error: {item.lastError}</p>
                ) : null}

                <div className={`${styles.metaRow} tabular`}>
                  <span>Attempts: {item.attempts}</span>
                  {item.sentAt ? (
                    <span>Sent: {formatDateTime(item.sentAt)}</span>
                  ) : (
                    <span>Next attempt: {formatDateTime(item.nextAttemptAt)}</span>
                  )}
                </div>
              </article>
            ))}
          </div>

          {totalPages > 1 ? (
            <nav className={styles.pagination} aria-label="Slack deliveries pagination">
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
