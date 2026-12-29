import { useEffect, useMemo, useState } from "react";
import { apiClient } from "../api/client";
import type { FeedAnalyticsResponse } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { SourceBadge, getSourceTone, type SourceTone } from "./SourceBadge";
import styles from "./AnalyticsStrip.module.css";

const HOURS = 24;

function segmentClass(tone: SourceTone): string {
  if (tone === "billing") return styles.segBilling;
  if (tone === "crm") return styles.segCrm;
  if (tone === "support") return styles.segSupport;
  return styles.segNeutral;
}

function buildHourlySlots(data: FeedAnalyticsResponse) {
  const toMs = Date.parse(data.to);
  const fromMs = Date.parse(data.from);
  const slotMap = new Map<string, Array<{ source: string; tone: SourceTone; count: number }>>();
  const sourceTotals = new Map<string, number>();

  for (const bucket of data.buckets) {
    const key = new Date(bucket.hour).toISOString();
    const list = slotMap.get(key) ?? [];
    list.push({
      source: bucket.source,
      tone: getSourceTone(bucket.source),
      count: bucket.count,
    });
    slotMap.set(key, list);
    sourceTotals.set(bucket.source, (sourceTotals.get(bucket.source) ?? 0) + bucket.count);
  }

  const slots: Array<{ key: string; total: number; segments: Array<{ source: string; tone: SourceTone; count: number }> }> = [];
  if (Number.isFinite(fromMs) && Number.isFinite(toMs) && toMs > fromMs) {
    for (let t = fromMs; t < toMs; t += 3600_000) {
      const key = new Date(t).toISOString();
      const segments = slotMap.get(key) ?? [];
      const total = segments.reduce((sum, s) => sum + s.count, 0);
      slots.push({ key, total, segments });
    }
  }

  const maxTotal = Math.max(1, ...slots.map((s) => s.total));
  const summary = Array.from(sourceTotals.entries()).sort((a, b) => b[1] - a[1]);
  return { slots, maxTotal, summary };
}

export function AnalyticsStrip() {
  const { session } = useAuth();
  const token = session?.token ?? "";
  const [data, setData] = useState<FeedAnalyticsResponse | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    if (!token) {
      return;
    }
    const controller = new AbortController();
    apiClient
      .getFeedAnalytics(token, HOURS, controller.signal)
      .then((res) => {
        if (!controller.signal.aborted) {
          setData(res);
          setFailed(false);
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) {
          setFailed(true);
        }
      });
    return () => controller.abort();
  }, [token]);

  const computed = useMemo(() => (data ? buildHourlySlots(data) : null), [data]);

  return (
    <section className={styles.strip} aria-labelledby="analytics-strip-heading">
      <div className={styles.header}>
        <h2 id="analytics-strip-heading" className={styles.title}>
          Last 24 hours
        </h2>
        {data ? (
          <span className={`${styles.total} tabular`}>
            {data.total === 1 ? "1 event" : `${data.total} events`}
          </span>
        ) : null}
      </div>

      {failed ? (
        <p className={styles.muted}>Activity summary is unavailable right now.</p>
      ) : !data || !computed ? (
        <p className={styles.muted}>Loading activity summary...</p>
      ) : data.total === 0 ? (
        <p className={styles.muted}>No events recorded in the last 24 hours.</p>
      ) : (
        <>
          <div className={styles.bars} aria-hidden="true">
            {computed.slots.map((slot) => (
              <div
                key={slot.key}
                className={styles.barColumn}
                title={`${slot.key}: ${slot.total}`}
              >
                {slot.total > 0 ? (
                  <div
                    className={styles.barStack}
                    style={{ height: `${Math.max(8, Math.round((slot.total / computed.maxTotal) * 100))}%` }}
                  >
                    {slot.segments.map((seg) => (
                      <div
                        key={`${slot.key}-${seg.source}`}
                        className={segmentClass(seg.tone)}
                        style={{ flexGrow: seg.count }}
                      />
                    ))}
                  </div>
                ) : null}
              </div>
            ))}
          </div>
          <div className={styles.legend} aria-label="Events by source">
            {computed.summary.map(([source, count]) => (
              <span key={source} className={`${styles.legendItem} tabular`}>
                <SourceBadge source={source} />
                <span>{count}</span>
              </span>
            ))}
          </div>
        </>
      )}
    </section>
  );
}
