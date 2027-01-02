import type { FeedItemResponse } from "../api/types";
import { getFeedRowDetails } from "../lib/feedDetails";
import { formatShortTime } from "../lib/format";
import {
  formatAppName,
  getAppColor,
  highlightFeedText,
  normalizeAppKey,
} from "../lib/labels";
import styles from "./FeedRow.module.css";

export interface FeedRowProps {
  item: FeedItemResponse;
  isNew?: boolean;
  isActive?: boolean;
  onSelect?: (item: FeedItemResponse) => void;
}

export function FeedRow({
  item,
  isNew = false,
  isActive = false,
  onSelect,
}: FeedRowProps) {
  const appKey = normalizeAppKey(item.source) || "unknown";
  const appName = formatAppName(item.source);
  const appColor = getAppColor(item.source);
  const formattedTime = formatShortTime(item.occurredAt);
  const segments = highlightFeedText(item.renderedText, item.subject);

  const details = getFeedRowDetails(item);
  const sourceLower = item.source.trim().toLowerCase();
  const extras = details.filter((part) => part.toLowerCase() !== sourceLower);

  const rowClasses = [
    styles.row,
    isNew ? styles.rowNew : "",
    isActive ? styles.rowActive : "",
    onSelect ? styles.rowInteractive : "",
  ]
    .filter(Boolean)
    .join(" ");

  function handleKeyDown(event: React.KeyboardEvent<HTMLElement>) {
    if (!onSelect) {
      return;
    }
    if (event.key === "Enter" || event.key === " ") {
      event.preventDefault();
      onSelect(item);
    }
  }

  return (
    <article
      className={rowClasses}
      data-notable={item.notable ? "true" : "false"}
      data-new={isNew ? "true" : "false"}
      data-active={isActive ? "true" : "false"}
      data-event-id={item.eventId}
      data-source={appKey}
      tabIndex={onSelect ? 0 : undefined}
      aria-current={isActive ? "true" : undefined}
      onClick={onSelect ? () => onSelect(item) : undefined}
      onKeyDown={onSelect ? handleKeyDown : undefined}
    >
      <div className={styles.mobileMeta}>
        <span className={styles.mobileLeft}>
          <span
            className={styles.swatch}
            style={{ backgroundColor: appColor }}
            aria-hidden="true"
          />
          <time dateTime={item.occurredAt} title={item.occurredAt}>
            {formattedTime}
          </time>
        </span>
        <span className={styles.mobileApp}>{appName}</span>
      </div>

      <time className={styles.time} dateTime={item.occurredAt} title={item.occurredAt}>
        {formattedTime}
      </time>

      <span
        className={`${styles.swatch} ${styles.desktopSwatch}`}
        style={{ backgroundColor: appColor }}
        aria-hidden="true"
      />

      <div className={styles.body}>
        <p className={styles.sentence}>
          {segments.map((seg, index) =>
            seg.bold ? (
              <strong key={index} className={styles.bold}>
                {seg.text}
              </strong>
            ) : (
              <span key={index}>{seg.text}</span>
            ),
          )}
          {item.notable ? (
            <>
              {" "}
              <span className={styles.notable}>Notable</span>
            </>
          ) : null}
        </p>
        {extras.length > 0 ? (
          <div className={styles.extras}>
            {extras.map((part, index) => (
              <span key={`${index}-${part}`} className={styles.extraItem}>
                {part}
              </span>
            ))}
          </div>
        ) : null}
      </div>

      <span className={styles.app}>{appName}</span>
    </article>
  );
}
