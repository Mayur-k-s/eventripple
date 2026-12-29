import { useEffect, useMemo, useRef, useState } from "react";
import { useSearchParams } from "react-router-dom";
import { ApiError, apiClient } from "../api/client";
import type { FeedFacetsResponse, FeedItemResponse } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { Button } from "../components/Button";
import { EventDetailDrawer } from "../components/EventDetailDrawer";
import { FeedRow } from "../components/FeedRow";
import { Input, Select } from "../components/Input";
import { ShortcutsDialog } from "../components/ShortcutsDialog";
import { StatePanel } from "../components/StatePanel";
import { useFeedShortcuts } from "../hooks/useFeedShortcuts";
import { getLocalDateKey, groupItemsByLocalDay } from "../lib/format";
import {
  EMPTY_HISTORY_FILTERS,
  buildHistorySearchParams,
  countActiveFilters,
  decodePersonOption,
  encodePersonOption,
  isDateRangeInvalid,
  parseHistorySearchParams,
  toApiFeedParams,
  type HistoryFilterState,
} from "../lib/historyFilters";
import styles from "./HistoryPage.module.css";

type LoadState = "loading" | "ready" | "error";

const PAGE_LIMIT = 50;

export function HistoryPage() {
  const { session, signOut } = useAuth();
  const token = session?.token ?? "";
  const [searchParams, setSearchParams] = useSearchParams();

  const filters = useMemo(() => parseHistorySearchParams(searchParams), [searchParams]);
  const filterKey = useMemo(() => buildHistorySearchParams(filters).toString(), [filters]);
  const activeCount = useMemo(() => countActiveFilters(filters), [filters]);
  const rangeInvalid = useMemo(() => isDateRangeInvalid(filters), [filters]);

  const [mobilePanelOpen, setMobilePanelOpen] = useState(false);
  const [facets, setFacets] = useState<FeedFacetsResponse | null>(null);
  const [facetsFailed, setFacetsFailed] = useState(false);

  const [loadState, setLoadState] = useState<LoadState>("loading");
  const [loadError, setLoadError] = useState<string | null>(null);
  const [items, setItems] = useState<FeedItemResponse[]>([]);
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [olderError, setOlderError] = useState<string | null>(null);
  const [reloadNonce, setReloadNonce] = useState(0);
  const [selectedItem, setSelectedItem] = useState<FeedItemResponse | null>(null);
  const [activeIndex, setActiveIndex] = useState<number | null>(null);
  const [helpOpen, setHelpOpen] = useState(false);

  const requestIdRef = useRef(0);
  const seenIdsRef = useRef<Set<number>>(new Set());
  const todayKey = useMemo(() => getLocalDateKey(new Date()), []);
  const dayGroups = useMemo(() => groupItemsByLocalDay(items, todayKey), [items, todayKey]);

  // Load filter facets independently so a facet error never blocks feed results.
  useEffect(() => {
    if (!token) {
      return;
    }
    const controller = new AbortController();
    setFacetsFailed(false);

    apiClient
      .getFacets(token, controller.signal)
      .then((response) => {
        if (!controller.signal.aborted) {
          setFacets(response);
        }
      })
      .catch((err: unknown) => {
        if (controller.signal.aborted) {
          return;
        }
        if (err instanceof ApiError && err.status === 401) {
          signOut("Your session has ended. Paste a new token to continue.");
          return;
        }
        setFacetsFailed(true);
      });

    return () => controller.abort();
  }, [token, signOut]);

  // Fetch filtered history page whenever URL filters change.
  useEffect(() => {
    if (!token) {
      return;
    }

    const thisRequestId = requestIdRef.current + 1;
    requestIdRef.current = thisRequestId;

    setOlderError(null);
    setLoadingOlder(false);
    setItems([]);
    setNextCursor(null);
    seenIdsRef.current = new Set();

    if (rangeInvalid) {
      setLoadError(null);
      setLoadState("ready");
      return;
    }

    const controller = new AbortController();
    setLoadState("loading");
    setLoadError(null);

    const apiParams = toApiFeedParams(filters, undefined, PAGE_LIMIT);
    apiClient
      .getFeed(token, apiParams, controller.signal)
      .then((page) => {
        if (controller.signal.aborted || requestIdRef.current !== thisRequestId) {
          return;
        }
        for (const item of page.items) {
          seenIdsRef.current.add(item.id);
        }
        setItems(page.items);
        setNextCursor(page.nextCursor);
        setLoadState("ready");
      })
      .catch((err: unknown) => {
        if (controller.signal.aborted || requestIdRef.current !== thisRequestId) {
          return;
        }
        if (err instanceof ApiError && err.status === 401) {
          signOut("Your session has ended. Paste a new token to continue.");
          return;
        }
        setLoadError("Can't load events right now.");
        setLoadState("error");
      });

    return () => controller.abort();
  }, [token, filterKey, rangeInvalid, reloadNonce, signOut]);

  function updateFilters(patch: Partial<HistoryFilterState>) {
    const next: HistoryFilterState = { ...filters, ...patch };
    setSearchParams(buildHistorySearchParams(next), { replace: true });
  }

  function handleClearFilters() {
    setSearchParams(buildHistorySearchParams(EMPTY_HISTORY_FILTERS), { replace: true });
  }

  async function handleLoadOlder() {
    if (!nextCursor || loadingOlder || rangeInvalid) {
      return;
    }
    const thisRequestId = requestIdRef.current;
    setLoadingOlder(true);
    setOlderError(null);

    try {
      const page = await apiClient.getFeed(
        token,
        toApiFeedParams(filters, nextCursor, PAGE_LIMIT),
      );
      if (requestIdRef.current !== thisRequestId) {
        return;
      }
      const fresh: FeedItemResponse[] = [];
      for (const item of page.items) {
        if (!seenIdsRef.current.has(item.id)) {
          seenIdsRef.current.add(item.id);
          fresh.push(item);
        }
      }
      setItems((current) => [...current, ...fresh]);
      setNextCursor(page.nextCursor);
    } catch (err: unknown) {
      if (requestIdRef.current !== thisRequestId) {
        return;
      }
      if (err instanceof ApiError && err.status === 401) {
        signOut("Your session has ended. Paste a new token to continue.");
        return;
      }
      setOlderError("Couldn't load older events. Try again.");
    } finally {
      if (requestIdRef.current === thisRequestId) {
        setLoadingOlder(false);
      }
    }
  }

  const selectedPersonValue =
    filters.actorKind && filters.actorValue ? `${filters.actorKind}:${filters.actorValue}` : "";

  const actorOptions = useMemo(() => {
    const list = facets?.actors ? [...facets.actors] : [];
    if (
      filters.actorKind &&
      filters.actorValue &&
      !list.some((a) => a.kind === filters.actorKind && a.value === filters.actorValue)
    ) {
      list.unshift({
        kind: filters.actorKind,
        value: filters.actorValue,
        label: filters.actorValue,
      });
    }
    return list;
  }, [facets, filters.actorKind, filters.actorValue]);

  const sourceOptions = useMemo(() => {
    const list = facets?.sources ? [...facets.sources] : [];
    if (filters.source && !list.includes(filters.source)) {
      list.unshift(filters.source);
    }
    return list;
  }, [facets, filters.source]);

  const typeOptions = useMemo(() => {
    const list = facets?.types ? [...facets.types] : [];
    if (filters.type && !list.includes(filters.type)) {
      list.unshift(filters.type);
    }
    return list;
  }, [facets, filters.type]);

  const filtersButtonLabel = activeCount > 0 ? `Filters (${activeCount})` : "Filters";
  const orderedItems = useMemo(() => dayGroups.flatMap((g) => g.items), [dayGroups]);
  const activeItemId = activeIndex !== null ? orderedItems[activeIndex]?.id ?? null : null;

  useFeedShortcuts({
    itemCount: orderedItems.length,
    activeIndex,
    disabled: selectedItem !== null || helpOpen,
    onActiveIndexChange: setActiveIndex,
    onOpenActive: () => {
      if (activeIndex !== null && orderedItems[activeIndex]) {
        setSelectedItem(orderedItems[activeIndex]);
      }
    },
    onJumpToFilters: () => {
      setMobilePanelOpen(true);
      document.getElementById("history-filter-person")?.focus();
    },
    onToggleHelp: () => setHelpOpen((open) => !open),
  });

  return (
    <section className={styles.page} aria-labelledby="history-heading">
      <header className={styles.header}>
        <h1 id="history-heading">History</h1>
        <Button
          variant="secondary"
          className={styles.mobileToggle}
          aria-expanded={mobilePanelOpen}
          aria-controls="history-filters-panel"
          onClick={() => setMobilePanelOpen((open) => !open)}
        >
          {filtersButtonLabel}
        </Button>
      </header>

      <div className={styles.layout}>
        <div className={styles.results}>
          {rangeInvalid ? (
            <div className={styles.rangeError} role="alert">
              <strong>Error:</strong> Start date must be on or before end date.
            </div>
          ) : loadState === "loading" ? (
            <StatePanel kind="loading" />
          ) : loadState === "error" ? (
            <StatePanel
              kind="error"
              message={loadError ?? "Can't load events right now."}
              actionLabel="Retry"
              onAction={() => setReloadNonce((n) => n + 1)}
            />
          ) : items.length === 0 ? (
            activeCount > 0 ? (
              <StatePanel
                kind="empty"
                message="No events match these filters."
                actionLabel="Clear filters"
                onAction={handleClearFilters}
              />
            ) : (
              <StatePanel kind="empty" message="No events yet." />
            )
          ) : (
            <>
              <div className={styles.list} aria-label="History events">
                <div className={styles.columnHead} aria-hidden="true">
                  <span>Time</span>
                  <span>Event</span>
                  <span className={styles.columnSource}>Source</span>
                </div>
                {dayGroups.map((group) => (
                  <section
                    key={group.dateKey}
                    className={styles.dayGroup}
                    aria-labelledby={`history-day-${group.dateKey}`}
                  >
                    <h2 id={`history-day-${group.dateKey}`} className={styles.dayHeading}>
                      {group.heading}
                    </h2>
                    {group.items.map((item) => (
                      <FeedRow
                        key={item.id}
                        item={item}
                        isActive={item.id === activeItemId}
                        onSelect={setSelectedItem}
                      />
                    ))}
                  </section>
                ))}
              </div>

              {olderError ? (
                <div className={styles.loadOlderError} role="alert">
                  <strong>Error:</strong> {olderError}
                </div>
              ) : null}

              {nextCursor ? (
                <div className={styles.footerActions}>
                  <Button
                    variant="secondary"
                    onClick={() => void handleLoadOlder()}
                    loading={loadingOlder}
                    loadingLabel="Loading..."
                  >
                    Load older
                  </Button>
                </div>
              ) : null}
            </>
          )}
        </div>

        <aside
          id="history-filters-panel"
          className={[styles.filterPanel, mobilePanelOpen ? styles.filterPanelOpen : ""]
            .filter(Boolean)
            .join(" ")}
          aria-label="Filters"
        >
          <span className={styles.filterHeading}>Filters</span>

          {facetsFailed ? (
            <div className={styles.filterNotice} role="status">
              Filter options couldn't load. You can still filter by date.
            </div>
          ) : null}

          <div className={styles.filterFields}>
            <Select
              id="history-filter-person"
              label="Person"
              value={selectedPersonValue}
              onChange={(event) => {
                const decoded = decodePersonOption(event.target.value);
                updateFilters(decoded);
              }}
            >
              <option value="">All people</option>
              {actorOptions.map((actor) => {
                const optionValue = encodePersonOption(actor);
                const text = actor.label?.trim() ? actor.label : actor.value;
                return (
                  <option key={optionValue} value={optionValue}>
                    {text}
                  </option>
                );
              })}
            </Select>

            <Select
              id="history-filter-source"
              label="Source"
              value={filters.source}
              onChange={(event) => updateFilters({ source: event.target.value })}
            >
              <option value="">All sources</option>
              {sourceOptions.map((source) => (
                <option key={source} value={source}>
                  {source}
                </option>
              ))}
            </Select>

            <Select
              id="history-filter-type"
              label="Type"
              value={filters.type}
              onChange={(event) => updateFilters({ type: event.target.value })}
            >
              <option value="">All types</option>
              {typeOptions.map((type) => (
                <option key={type} value={type}>
                  {type}
                </option>
              ))}
            </Select>

            <Input
              id="history-filter-from"
              type="date"
              label="From"
              value={filters.from}
              onChange={(event) => updateFilters({ from: event.target.value })}
            />

            <Input
              id="history-filter-to"
              type="date"
              label="To"
              value={filters.to}
              onChange={(event) => updateFilters({ to: event.target.value })}
            />
          </div>

          <Button
            variant="secondary"
            className={styles.clearButton}
            onClick={handleClearFilters}
            disabled={activeCount === 0}
          >
            Clear filters
          </Button>
        </aside>
      </div>

      {selectedItem ? (
        <EventDetailDrawer item={selectedItem} onClose={() => setSelectedItem(null)} />
      ) : null}
      {helpOpen ? <ShortcutsDialog onClose={() => setHelpOpen(false)} /> : null}
    </section>
  );
}
