import { useMemo, useState } from "react";
import type { FeedAnalyticsResponse } from "../api/types";
import { getLocalDateKey } from "../lib/format";
import { formatAppName, getAppColor, normalizeAppKey } from "../lib/labels";
import styles from "./ActivityChart.module.css";

const CANONICAL_APP_ORDER = ["billing", "crm", "support", "mail", "hr"];

function formatHourLabel(hour: number): string {
  return `${String(hour).padStart(2, "0")}:00`;
}

export interface ActivityAppSeries {
  id: string;
  name: string;
  color: string;
  today: number[];
  yesterday: number[];
  todaySoFar: number;
  yesterdaySoFar: number;
  diff: number;
}

export interface ActivitySummaryModel {
  total: number;
  diff: number;
  apps: ActivityAppSeries[];
  currentHour: number;
}

export function buildActivitySummary(
  data: FeedAnalyticsResponse | null,
  selectedSource: string,
  now: Date = new Date(),
): ActivitySummaryModel {
  const todayKey = getLocalDateKey(now);
  const yesterdayDate = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1);
  const yesterdayKey = getLocalDateKey(yesterdayDate);
  const currentHour = now.getHours();

  const sourceSet = new Set<string>();
  const todayMap = new Map<string, number[]>();
  const yesterdayMap = new Map<string, number[]>();

  const ensure = (source: string) => {
    const key = normalizeAppKey(source) || "unknown";
    if (!sourceSet.has(key)) {
      sourceSet.add(key);
      todayMap.set(key, Array.from({ length: 24 }, () => 0));
      yesterdayMap.set(key, Array.from({ length: 24 }, () => 0));
    }
    return key;
  };

  for (const bucket of data?.buckets ?? []) {
    const key = ensure(bucket.source);
    const dt = new Date(bucket.hour);
    if (Number.isNaN(dt.getTime())) {
      continue;
    }
    const dayKey = getLocalDateKey(dt);
    const hour = dt.getHours();
    if (dayKey === todayKey) {
      todayMap.get(key)![hour] += bucket.count;
    } else if (dayKey === yesterdayKey) {
      yesterdayMap.get(key)![hour] += bucket.count;
    }
  }

  const normalizedFilter = normalizeAppKey(selectedSource);
  if (normalizedFilter) {
    ensure(normalizedFilter);
  }

  const sortedIds = Array.from(sourceSet).sort((a, b) => {
    const ia = CANONICAL_APP_ORDER.indexOf(a);
    const ib = CANONICAL_APP_ORDER.indexOf(b);
    if (ia !== -1 && ib !== -1) return ia - ib;
    if (ia !== -1) return -1;
    if (ib !== -1) return 1;
    return a.localeCompare(b);
  });

  const apps: ActivityAppSeries[] = sortedIds.map((id) => {
    const today = todayMap.get(id)!;
    const yesterday = yesterdayMap.get(id)!;
    let todaySoFar = 0;
    let yesterdaySoFar = 0;
    for (let h = 0; h <= currentHour; h += 1) {
      todaySoFar += today[h];
      yesterdaySoFar += yesterday[h];
    }
    return {
      id,
      name: formatAppName(id),
      color: getAppColor(id),
      today,
      yesterday,
      todaySoFar,
      yesterdaySoFar,
      diff: todaySoFar - yesterdaySoFar,
    };
  });

  const shown = normalizedFilter ? apps.filter((a) => a.id === normalizedFilter) : apps;
  const total = shown.reduce((sum, a) => sum + a.todaySoFar, 0);
  const prevTotal = shown.reduce((sum, a) => sum + a.yesterdaySoFar, 0);

  return {
    total,
    diff: total - prevTotal,
    apps,
    currentHour,
  };
}

export interface ActivityChartProps {
  data: FeedAnalyticsResponse | null;
  loading: boolean;
  error: string | null;
  selectedSource: string;
  onSelectSource: (source: string) => void;
  onRetry: () => void;
  now?: Date;
}

export function ActivityChart({
  data,
  loading,
  error,
  selectedSource,
  onSelectSource,
  onRetry,
  now,
}: ActivityChartProps) {
  const [hoveredHour, setHoveredHour] = useState<number | null>(null);
  const [showTable, setShowTable] = useState(false);

  const effectiveNow = now ?? new Date();
  const normalizedFilter = normalizeAppKey(selectedSource);

  const summary = useMemo(
    () => buildActivitySummary(data, selectedSource, effectiveNow),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [data, selectedSource, effectiveNow.getFullYear(), effectiveNow.getMonth(), effectiveNow.getDate(), effectiveNow.getHours()],
  );

  const shownApps = useMemo(
    () =>
      normalizedFilter
        ? summary.apps.filter((app) => app.id === normalizedFilter)
        : summary.apps,
    [summary.apps, normalizedFilter],
  );

  const hours = useMemo(() => Array.from({ length: 24 }, (_, i) => i), []);
  const hourTotals = useMemo(
    () => hours.map((h) => shownApps.reduce((sum, app) => sum + app.today[h], 0)),
    [hours, shownApps],
  );
  const prevHourTotals = useMemo(
    () => hours.map((h) => shownApps.reduce((sum, app) => sum + app.yesterday[h], 0)),
    [hours, shownApps],
  );

  const maxValue = Math.max(0, ...hourTotals, ...prevHourTotals);
  const top = Math.max(4, Math.ceil((maxValue + 1) / 4) * 4);
  const peakCount = Math.max(0, ...hourTotals);
  const peakHour = peakCount > 0 ? hourTotals.indexOf(peakCount) : -1;

  const gridLines = [0, 1, 2, 3, 4].map((step) => ({
    value: (top / 4) * step,
    bottomPct: `${step * 25}%`,
    isBase: step === 0,
  }));

  const activeAppName = normalizedFilter ? formatAppName(normalizedFilter) : null;
  const compareText =
    summary.diff === 0
      ? "the same as yesterday."
      : `${Math.abs(summary.diff)} ${summary.diff > 0 ? "more" : "fewer"} than yesterday.`;

  function toggleSource(sourceId: string) {
    setHoveredHour(null);
    if (normalizedFilter === sourceId) {
      onSelectSource("");
    } else {
      onSelectSource(sourceId);
    }
  }

  const tooltipData =
    hoveredHour === null
      ? null
      : {
          title: `${formatHourLabel(hoveredHour)} to ${formatHourLabel((hoveredHour + 1) % 24)}${hoveredHour === summary.currentHour ? ", so far" : ""}`,
          rows: shownApps.map((app) => ({
            id: app.id,
            name: app.name,
            color: app.color,
            count: app.today[hoveredHour],
          })),
          yesterday: prevHourTotals[hoveredHour],
          leftPct: `${((hoveredHour + 0.5) / 24) * 100}%`,
          shift:
            hoveredHour < 3
              ? "translateX(0)"
              : hoveredHour > 20
                ? "translateX(-100%)"
                : "translateX(-50%)",
        };

  const nonEmptyHours = hours.filter(
    (h) => hourTotals[h] > 0 || prevHourTotals[h] > 0,
  );

  return (
    <div className={styles.wrapper}>
      {!loading && !error ? (
        <p className={styles.summary}>
          <strong>
            {summary.total} {summary.total === 1 ? "event" : "events"}
          </strong>{" "}
          {activeAppName ? `from ${activeAppName} today` : "today"}, {compareText}
        </p>
      ) : null}

      <div className={styles.controlsRow}>
        <div className={styles.legendFilters} role="group" aria-label="Filter by app">
          <button
            type="button"
            aria-pressed={normalizedFilter === ""}
            className={[
              styles.appFilter,
              normalizedFilter === "" ? styles.appFilterSelected : "",
            ]
              .filter(Boolean)
              .join(" ")}
            onClick={() => {
              setHoveredHour(null);
              onSelectSource("");
            }}
          >
            <span className={styles.appName}>All apps</span>
          </button>

          {summary.apps.map((app) => {
            const isSelected = normalizedFilter === app.id;
            return (
              <button
                key={app.id}
                type="button"
                aria-pressed={isSelected}
                className={[
                  styles.appFilter,
                  isSelected ? styles.appFilterSelected : "",
                ]
                  .filter(Boolean)
                  .join(" ")}
                onClick={() => toggleSource(app.id)}
              >
                <span
                  className={styles.swatch}
                  style={{ backgroundColor: app.color }}
                  aria-hidden="true"
                />
                <span className={styles.appName}>{app.name}</span>{" "}
                <span className={styles.appCount}>{app.todaySoFar}</span>
              </button>
            );
          })}
        </div>

        <div className={styles.metaControls}>
          {!showTable ? (
            <span className={styles.yesterdayKey}>
              <span className={styles.yesterdayLine} aria-hidden="true" />
              Same hour yesterday
            </span>
          ) : null}
          <button
            type="button"
            className={styles.tableToggle}
            onClick={() => {
              setShowTable((prev) => !prev);
              setHoveredHour(null);
            }}
          >
            {showTable ? "Show as chart" : "Show as table"}
          </button>
        </div>
      </div>

      {loading ? (
        <div className={styles.stateBox} role="status">
          Loading hourly activity...
        </div>
      ) : error ? (
        <div className={styles.errorBox} role="alert">
          <span>{error}</span>
          <button type="button" className={styles.retryLink} onClick={onRetry}>
            Retry
          </button>
        </div>
      ) : maxValue === 0 && !showTable ? (
        <div className={styles.stateBox} role="status">
          No events recorded today or yesterday yet.
        </div>
      ) : showTable ? (
        <div className={styles.tableScroll}>
          <table className={styles.table}>
            <thead>
              <tr>
                <th className={styles.thLeft}>Hour</th>
                {summary.apps.map((app) => (
                  <th key={app.id}>
                    <span className={styles.thApp}>
                      <span
                        className={styles.thSwatch}
                        style={{ backgroundColor: app.color }}
                        aria-hidden="true"
                      />
                      {app.name}
                    </span>
                  </th>
                ))}
                <th>Total</th>
                <th>Yesterday</th>
              </tr>
            </thead>
            <tbody>
              {nonEmptyHours.length === 0 ? (
                <tr>
                  <td colSpan={summary.apps.length + 3} className={styles.tdEmpty}>
                    No events recorded today or yesterday.
                  </td>
                </tr>
              ) : (
                nonEmptyHours.map((h) => (
                  <tr key={h}>
                    <td className={styles.tdLeft}>
                      {formatHourLabel(h)}
                      {h === summary.currentHour ? " (so far)" : ""}
                    </td>
                    {summary.apps.map((app) => (
                      <td key={app.id} className="table-num">
                        {app.today[h]}
                      </td>
                    ))}
                    <td className={`table-num ${styles.tdTotal}`}>
                      {hourTotals[h]}
                    </td>
                    <td className="table-num">{prevHourTotals[h]}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      ) : (
        <div className={styles.chartOuter}>
          <div
            className={styles.chartPlot}
            onMouseLeave={() => setHoveredHour(null)}
          >
            {gridLines.map((line) => (
              <div
                key={line.value}
                aria-hidden="true"
                className={[styles.gridLine, line.isBase ? styles.baseLine : ""]
                  .filter(Boolean)
                  .join(" ")}
                style={{ bottom: line.bottomPct }}
              >
                <span className={styles.yLabel}>{line.value}</span>
              </div>
            ))}

            <div className={styles.barsGrid} role="list" aria-label="Hourly event counts">
              {hours.map((h) => {
                const count = hourTotals[h];
                const prevCount = prevHourTotals[h];
                const heightPct = `${(count / top) * 100}%`;
                const prevBottomPct = `${(prevCount / top) * 100}%`;
                const peakBottomPct = `calc(${(Math.max(count, prevCount) / top) * 100}% + 6px)`;
                const parts = shownApps
                  .map((app) => ({ id: app.id, name: app.name, color: app.color, count: app.today[h] }))
                  .filter((p) => p.count > 0);
                const isPeak = h === peakHour && hoveredHour === null;
                const isHovered = hoveredHour === h;
                const isCurrent = h === summary.currentHour;
                const ariaLabel = `${formatHourLabel(h)}, ${count} ${count === 1 ? "event" : "events"} today${isCurrent ? " so far" : ""}, ${prevCount} yesterday`;

                return (
                  <div
                    key={h}
                    role="listitem"
                    className={[
                      styles.hourSlot,
                      isHovered ? styles.hourSlotHover : "",
                    ]
                      .filter(Boolean)
                      .join(" ")}
                    tabIndex={0}
                    aria-label={ariaLabel}
                    onMouseEnter={() => setHoveredHour(h)}
                    onFocus={() => setHoveredHour(h)}
                    onBlur={() => setHoveredHour(null)}
                    onClick={() => setHoveredHour(h)}
                  >
                    {parts.length > 0 ? (
                      <div
                        className={[
                          styles.barStack,
                          isCurrent ? styles.barCurrent : "",
                        ]
                          .filter(Boolean)
                          .join(" ")}
                        style={{ height: heightPct }}
                      >
                        {parts.map((part) => (
                          <button
                            key={part.id}
                            type="button"
                            tabIndex={-1}
                            aria-label={`${formatHourLabel(h)} ${part.name}: ${part.count}`}
                            className={styles.barSegment}
                            style={{ flexGrow: part.count, backgroundColor: part.color }}
                            onClick={(event) => {
                              event.stopPropagation();
                              toggleSource(part.id);
                            }}
                          />
                        ))}
                      </div>
                    ) : null}

                    {prevCount > 0 ? (
                      <span
                        aria-hidden="true"
                        className={styles.yesterdayMarker}
                        style={{ bottom: prevBottomPct }}
                      />
                    ) : null}

                    {isPeak ? (
                      <span
                        aria-hidden="true"
                        className={styles.peakLabel}
                        style={{ bottom: peakBottomPct }}
                      >
                        Busiest: {count}
                      </span>
                    ) : null}
                  </div>
                );
              })}
            </div>

            {tooltipData ? (
              <div
                role="status"
                className={styles.tooltip}
                style={{ left: tooltipData.leftPct, transform: tooltipData.shift }}
              >
                <div className={styles.tooltipTitle}>{tooltipData.title}</div>
                {tooltipData.rows.map((row) => (
                  <div key={row.id} className={styles.tooltipRow}>
                    <span
                      className={styles.tooltipSwatch}
                      style={{ backgroundColor: row.color }}
                      aria-hidden="true"
                    />
                    <span className={styles.tooltipName}>{row.name}</span>
                    <span>{row.count}</span>
                  </div>
                ))}
                <div className={styles.tooltipFooter}>
                  Yesterday: {tooltipData.yesterday}
                </div>
              </div>
            ) : null}
          </div>

          <div className={styles.xTicks} aria-hidden="true">
            {hours.map((h) => (
              <span key={h} className={styles.xTick}>
                {h % 3 === 0 ? formatHourLabel(h) : ""}
              </span>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}
