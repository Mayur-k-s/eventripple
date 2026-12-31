import { useEffect, useRef, useState } from "react";
import { X } from "lucide-react";
import { ApiError, apiClient } from "../api/client";
import type { EventDetailResponse, FeedItemResponse } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { ICON_STROKE } from "./Icon";
import { SourceBadge } from "./SourceBadge";
import { StatePanel } from "./StatePanel";
import {
  SESSION_ENDED_MESSAGE,
  formatDeliveryStatus,
  formatEventStatus,
  formatEventType,
} from "../lib/labels";
import styles from "./EventDetailDrawer.module.css";

type LoadState = "loading" | "ready" | "error";

function formatDateTime(iso: string | null): string {
  if (!iso) return "—";
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return iso;
  }
  return date.toLocaleString([], {
    day: "numeric",
    month: "short",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hour12: false,
  });
}

export interface EventDetailDrawerProps {
  item: FeedItemResponse;
  onClose: () => void;
}

export function EventDetailDrawer({ item, onClose }: EventDetailDrawerProps) {
  const { session, isAdmin, signOut } = useAuth();
  const token = session?.token ?? "";
  const closeRef = useRef<HTMLButtonElement | null>(null);
  const previousFocusRef = useRef<HTMLElement | null>(null);

  const [loadState, setLoadState] = useState<LoadState>("loading");
  const [loadError, setLoadError] = useState<string | null>(null);
  const [detail, setDetail] = useState<EventDetailResponse | null>(null);
  const [reloadNonce, setReloadNonce] = useState(0);

  useEffect(() => {
    previousFocusRef.current =
      document.activeElement instanceof HTMLElement ? document.activeElement : null;
    closeRef.current?.focus();
    return () => {
      previousFocusRef.current?.focus();
    };
  }, []);

  useEffect(() => {
    function onKeyDown(event: KeyboardEvent) {
      if (event.key === "Escape") {
        event.preventDefault();
        onClose();
      }
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [onClose]);

  useEffect(() => {
    if (!token) {
      return;
    }
    const controller = new AbortController();
    setLoadState("loading");
    setLoadError(null);

    apiClient
      .getEventDetail(token, item.eventId, controller.signal)
      .then((res) => {
        if (controller.signal.aborted) {
          return;
        }
        setDetail(res);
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
        if (err instanceof ApiError && err.status === 404) {
          setLoadError("This event could not be found.");
          setLoadState("error");
          return;
        }
        setLoadError("Can't load event details right now.");
        setLoadState("error");
      });

    return () => controller.abort();
  }, [token, item.eventId, reloadNonce, signOut]);

  return (
    <div
      className={styles.backdrop}
      onClick={(event) => {
        if (event.target === event.currentTarget) {
          onClose();
        }
      }}
    >
      <div
        className={styles.drawer}
        role="dialog"
        aria-modal="true"
        aria-labelledby="event-detail-title"
      >
        <header className={styles.header}>
          <div className={styles.titleGroup}>
            <h2 id="event-detail-title" className={styles.title}>
              {formatEventType(item.type)}
            </h2>
            <SourceBadge source={item.source} />
          </div>
          <button
            ref={closeRef}
            type="button"
            className={styles.closeButton}
            aria-label="Close event details"
            onClick={onClose}
          >
            <X size={20} strokeWidth={ICON_STROKE} aria-hidden="true" />
          </button>
        </header>

        <div className={styles.body}>
          <p className={styles.summaryText}>
            {item.renderedText}
            {item.notable ? <span className={styles.notableTag}>Notable</span> : null}
          </p>

          {loadState === "loading" ? (
            <StatePanel kind="loading" />
          ) : loadState === "error" ? (
            <StatePanel
              kind="error"
              message={loadError ?? "Can't load event details right now."}
              actionLabel="Retry"
              onAction={() => setReloadNonce((n) => n + 1)}
            />
          ) : detail ? (
            <>
              <section className={styles.section} aria-labelledby="event-processing-heading">
                <h3 id="event-processing-heading" className={styles.sectionTitle}>
                  Details
                </h3>
                <dl className={styles.metaGrid}>
                  <dt>Status</dt>
                  <dd>{formatEventStatus(detail.status)}</dd>
                  <dt>Event</dt>
                  <dd>
                    {formatEventType(detail.type)}
                    {isAdmin ? <span className={styles.rawSub}> ({detail.type})</span> : null}
                  </dd>
                  <dt>Person</dt>
                  <dd>{detail.actor ?? "—"}</dd>
                  {detail.actorId ? (
                    <>
                      <dt>Person ID</dt>
                      <dd>{detail.actorId}</dd>
                    </>
                  ) : null}
                  <dt>Subject</dt>
                  <dd>{detail.subject ?? "—"}</dd>
                  <dt>Occurred</dt>
                  <dd>{formatDateTime(detail.occurredAt)}</dd>
                  <dt>Received</dt>
                  <dd>{formatDateTime(detail.receivedAt)}</dd>
                  <dt>Attempts</dt>
                  <dd>{detail.attempts}</dd>
                  <dt>External ID</dt>
                  <dd>{detail.externalId}</dd>
                </dl>
                {detail.failureReason ? (
                  <p className={styles.errorBox}>Why it failed: {detail.failureReason}</p>
                ) : null}
              </section>

              <section className={styles.section} aria-labelledby="event-slack-heading">
                <h3 id="event-slack-heading" className={styles.sectionTitle}>
                  Slack delivery
                </h3>
                {detail.notification ? (
                  <>
                    <dl className={styles.metaGrid}>
                      <dt>Status</dt>
                      <dd>{formatDeliveryStatus(detail.notification.status)}</dd>
                      <dt>Attempts</dt>
                      <dd>{detail.notification.attempts}</dd>
                      <dt>{detail.notification.sentAt ? "Sent" : "Next try"}</dt>
                      <dd>
                        {formatDateTime(
                          detail.notification.sentAt ?? detail.notification.nextAttemptAt,
                        )}
                      </dd>
                    </dl>
                    {detail.notification.lastError ? (
                      <p className={styles.errorBox}>
                        Error: {detail.notification.lastError}
                      </p>
                    ) : null}
                  </>
                ) : (
                  <p className={styles.mutedText}>No Slack message for this event.</p>
                )}
              </section>

              {detail.data !== null ? (
                <section className={styles.section} aria-labelledby="event-payload-heading">
                  <h3 id="event-payload-heading" className={styles.sectionTitle}>
                    Event data
                  </h3>
                  <pre className={styles.jsonBlock}>
                    {JSON.stringify(detail.data, null, 2)}
                  </pre>
                </section>
              ) : null}
            </>
          ) : null}
        </div>
      </div>
    </div>
  );
}
