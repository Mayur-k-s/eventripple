import type { FeedItemResponse } from "../api/types";
import { getFeedRowDetails } from "../lib/feedDetails";
import { formatShortTime } from "../lib/format";
import { FeedItemIcon } from "./Icon";
import { SourceBadge } from "./SourceBadge";
import styles from "./FeedRow.module.css";

export interface FeedRowProps {
  item: FeedItemResponse;
  isNew?: boolean;
}

export function FeedRow({ item, isNew = false }: FeedRowProps) {
  const details = getFeedRowDetails(item);
  const sourceLower = item.source.trim().toLowerCase();
  const extras = details.filter((part) => part.toLowerCase() !== sourceLower);
  const formattedTime = formatShortTime(item.occurredAt);

  const rowClasses = [
    styles.row,
    item.notable ? styles.notable : "",
    isNew ? styles.rowNew : "",
  ]
    .filter(Boolean)
    .join(" ");

  return (
    <article
      className={rowClasses}
      data-notable={item.notable ? "true" : "false"}
      data-new={isNew ? "true" : "false"}
    >
      <div className={styles.mobileMeta}>
        <time className="tabular" dateTime={item.occurredAt} title={item.occurredAt}>
          {formattedTime}
        </time>
        <span className={styles.mobileSource}>
          <SourceBadge source={item.source} />
        </span>
      </div>

      <time className={`${styles.time} tabular`} dateTime={item.occurredAt} title={item.occurredAt}>
        {formattedTime}
      </time>

      <div className={styles.body}>
        <div className={styles.lineWrap}>
          <span className={styles.rowIcon} aria-hidden="true">
            <FeedItemIcon name={item.icon} eventType={item.type} />
          </span>
          <p className={styles.line}>
            {item.renderedText}
            {item.notable ? <span className={styles.notableLabel}>Notable</span> : null}
          </p>
        </div>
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

      <span className={styles.source}>
        <SourceBadge source={item.source} />
      </span>
    </article>
  );
}
