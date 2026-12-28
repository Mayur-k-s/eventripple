import type { FacetActorResponse, FeedFilterParams } from "../api/types";

export type ActorFilterKind = "actor_id" | "actor" | "";

export interface HistoryFilterState {
  actorKind: ActorFilterKind;
  actorValue: string;
  source: string;
  type: string;
  from: string;
  to: string;
}

export const EMPTY_HISTORY_FILTERS: HistoryFilterState = {
  actorKind: "",
  actorValue: "",
  source: "",
  type: "",
  from: "",
  to: "",
};

export function isValidDateString(value: string): boolean {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value);
  if (!match) {
    return false;
  }
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const date = new Date(year, month - 1, day);
  return (
    date.getFullYear() === year &&
    date.getMonth() === month - 1 &&
    date.getDate() === day
  );
}

export function parseHistorySearchParams(params: URLSearchParams): HistoryFilterState {
  const rawActorId = (params.get("actorId") ?? "").trim();
  const rawActor = (params.get("actor") ?? "").trim();

  // Never keep both actorId and actor; if a URL contains both, ignore both cleanly.
  let actorKind: ActorFilterKind = "";
  let actorValue = "";
  if (rawActorId && !rawActor) {
    actorKind = "actor_id";
    actorValue = rawActorId;
  } else if (rawActor && !rawActorId) {
    actorKind = "actor";
    actorValue = rawActor;
  }

  const rawFrom = (params.get("from") ?? "").trim();
  const rawTo = (params.get("to") ?? "").trim();

  return {
    actorKind,
    actorValue,
    source: (params.get("source") ?? "").trim(),
    type: (params.get("type") ?? "").trim(),
    from: isValidDateString(rawFrom) ? rawFrom : "",
    to: isValidDateString(rawTo) ? rawTo : "",
  };
}

export function buildHistorySearchParams(filters: HistoryFilterState): URLSearchParams {
  const params = new URLSearchParams();

  if (filters.actorKind === "actor_id" && filters.actorValue.trim()) {
    params.set("actorId", filters.actorValue.trim());
  } else if (filters.actorKind === "actor" && filters.actorValue.trim()) {
    params.set("actor", filters.actorValue.trim());
  }

  if (filters.source.trim()) {
    params.set("source", filters.source.trim());
  }
  if (filters.type.trim()) {
    params.set("type", filters.type.trim());
  }
  if (isValidDateString(filters.from)) {
    params.set("from", filters.from);
  }
  if (isValidDateString(filters.to)) {
    params.set("to", filters.to);
  }

  return params;
}

export function isDateRangeInvalid(filters: HistoryFilterState): boolean {
  return Boolean(
    isValidDateString(filters.from) &&
      isValidDateString(filters.to) &&
      filters.from > filters.to,
  );
}

function localDayStartIso(dateStr: string, addDays = 0): string {
  const [yearStr, monthStr, dayStr] = dateStr.split("-");
  const date = new Date(Number(yearStr), Number(monthStr) - 1, Number(dayStr) + addDays, 0, 0, 0, 0);
  return date.toISOString();
}

export function toApiFeedParams(
  filters: HistoryFilterState,
  cursor?: string,
  limit = 50,
): FeedFilterParams {
  const params: FeedFilterParams = { limit };

  if (filters.actorKind === "actor_id" && filters.actorValue.trim()) {
    params.actorId = filters.actorValue.trim();
  } else if (filters.actorKind === "actor" && filters.actorValue.trim()) {
    params.actor = filters.actorValue.trim();
  }

  if (filters.source.trim()) {
    params.source = filters.source.trim();
  }
  if (filters.type.trim()) {
    params.type = filters.type.trim();
  }
  if (isValidDateString(filters.from)) {
    params.from = localDayStartIso(filters.from, 0);
  }
  if (isValidDateString(filters.to)) {
    // "to" is exclusive on the backend, so send local start of the next day.
    params.to = localDayStartIso(filters.to, 1);
  }
  if (cursor) {
    params.cursor = cursor;
  }

  return params;
}

export function countActiveFilters(filters: HistoryFilterState): number {
  let count = 0;
  if (filters.actorKind && filters.actorValue.trim()) count += 1;
  if (filters.source.trim()) count += 1;
  if (filters.type.trim()) count += 1;
  if (isValidDateString(filters.from)) count += 1;
  if (isValidDateString(filters.to)) count += 1;
  return count;
}

export function encodePersonOption(actor: FacetActorResponse): string {
  return `${actor.kind}:${actor.value}`;
}

export function decodePersonOption(
  raw: string,
): { actorKind: ActorFilterKind; actorValue: string } {
  if (!raw) {
    return { actorKind: "", actorValue: "" };
  }
  if (raw.startsWith("actor_id:")) {
    return { actorKind: "actor_id", actorValue: raw.slice("actor_id:".length) };
  }
  if (raw.startsWith("actor:")) {
    return { actorKind: "actor", actorValue: raw.slice("actor:".length) };
  }
  return { actorKind: "", actorValue: "" };
}
