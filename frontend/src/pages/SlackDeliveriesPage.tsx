import { useEffect, useState } from "react";
import { ApiError, apiClient } from "../api/client";
import type { NotificationResponse, NotificationStatus } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { Button } from "../components/Button";
import { Select } from "../components/Input";
import { SourceBadge } from "../components/SourceBadge";
import { StatePanel } from "../components/StatePanel";
import {
  SESSION_ENDED_MESSAGE,
  formatDeliveryStatus,
} from "../lib/labels";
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
    hour12: false,
  });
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
          signOut(SESSION_ENDED_MESSAGE);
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
            <option value="PENDING">Waiting</option>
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
          <table className={styles.table} aria-label="Slack delivery list">
            <thead>
              <tr>
                <th>Message</th>
                <th>App</th>
                <th>Status</th>
                <th className={styles.numCol}>Attempts</th>
                <th>Sent or next try</th>
                <th>Error</th>
              </tr>
            </thead>
            <tbody>
              {items.map((item) => {
                const whenText = item.sentAt
                  ? `Sent ${formatDateTime(item.sentAt)}`
                  : `Next try ${formatDateTime(item.nextAttemptAt)}`;
                return (
                  <tr key={item.id}>
                    <td data-label="Message" className={styles.messageCell}>
                      {item.message}
                    </td>
                    <td data-label="App">
                      <SourceBadge source={item.eventSource} />
                    </td>
                    <td
                      data-label="Status"
                      className={
                        item.status === "FAILED"
                          ? styles.statusFailed
                          : item.status === "SENT"
                            ? styles.statusSent
                            : styles.statusWaiting
                      }
                    >
                      {formatDeliveryStatus(item.status)}
                    </td>
                    <td data-label="Attempts" className={`${styles.numCol} table-num`}>
                      {item.attempts}
                    </td>
                    <td data-label="Sent or next try" className={styles.timeCell}>
                      {whenText}
                    </td>
                    <td data-label="Error" className={styles.errorCell}>
                      {item.lastError ?? "—"}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>

          {totalPages > 1 ? (
            <nav className={styles.pagination} aria-label="Slack deliveries pagination">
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
