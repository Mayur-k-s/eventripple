import type { FeedItemResponse } from "../api/types";

const WORD_CHAR_RE = /[\p{L}\p{N}]/u;

function isWordChar(ch: string | undefined): boolean {
  return ch !== undefined && WORD_CHAR_RE.test(ch);
}

/**
 * Checks whether a candidate string appears in the title with non-word boundaries,
 * avoiding false matches like "u-1" inside "u-10" or "INV-10" inside "INV-104".
 */
export function titleContainsDetail(title: string, candidate: string): boolean {
  const needle = candidate.trim().toLowerCase();
  if (!needle) {
    return true;
  }
  const haystack = title.toLowerCase();
  let startIndex = 0;

  while (startIndex <= haystack.length - needle.length) {
    const foundAt = haystack.indexOf(needle, startIndex);
    if (foundAt === -1) {
      return false;
    }
    const before = foundAt === 0 ? undefined : haystack[foundAt - 1];
    const afterIndex = foundAt + needle.length;
    const after = afterIndex >= haystack.length ? undefined : haystack[afterIndex];
    if (!isWordChar(before) && !isWordChar(after)) {
      return true;
    }
    startIndex = foundAt + 1;
  }
  return false;
}

/**
 * Returns the compact details line under an event title:
 * source, plus person (actor or actorId) and subject/ID only when missing from the title.
 */
export function getFeedRowDetails(item: FeedItemResponse): string[] {
  const details: string[] = [];
  const seenLower = new Set<string>();

  const pushUnique = (raw: string | null | undefined) => {
    const value = raw?.trim() ?? "";
    if (!value) {
      return;
    }
    const lower = value.toLowerCase();
    if (seenLower.has(lower)) {
      return;
    }
    seenLower.add(lower);
    details.push(value);
  };

  pushUnique(item.source);

  const person = (item.actor ?? item.actorId)?.trim() ?? "";
  if (person && !titleContainsDetail(item.renderedText, person)) {
    pushUnique(person);
  }

  const subject = item.subject?.trim() ?? "";
  if (subject && !titleContainsDetail(item.renderedText, subject)) {
    pushUnique(subject);
  }

  return details;
}
