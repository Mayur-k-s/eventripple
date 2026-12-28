import { Fragment } from "react";
import type { FeedItemResponse } from "../api/types";
import { getFeedRowDetails } from "../lib/feedDetails";
import { formatShortTime } from "../lib/format";
import styles from "./FeedRow.module.css";

export interface FeedRowProps {
  item: FeedItemResponse;
}

export function FeedRow({ item }: FeedRowProps) {
  const details = getFeedRowDetails(item);

  return (
    <article
      className={[styles.row, item.notable ? styles.notable : ""].filter(Boolean).join(" ")}
      data-notable={item.notable ? "true" : "false"}
    >
      <time className={`${styles.time} tabular`} dateTime={item.occurredAt} title={item.occurredAt}>
        {formatShortTime(item.occurredAt)}
      </time>
      <div className={styles.body}>
        <p className={styles.line}>
          {item.renderedText}
          {item.notable ? <span className={styles.notableLabel}>Notable</span> : null}
        </p>
        {details.length > 0 ? (
          <div className={styles.meta}>
            {details.map((part, index) => (
              <Fragment key={`${index}-${part}`}>
                {index > 0 ? (
                  <span className={styles.metaSep} aria-hidden="true">
                    ·
                  </span>
                ) : null}
                <span className={styles.metaItem}>{part}</span>
              </Fragment>
            ))}
          </div>
        ) : null}
      </div>
    </article>
  );
}
