import type { SseFrame } from "./types";

/**
 * Incremental parser for Server-Sent Events streams returned by fetch().
 * Supports split chunks, CRLF/LF line endings, comments, and multi-line data.
 */
export function createSseParser(onFrame: (frame: SseFrame) => void) {
  let buffer = "";
  let eventName = "message";
  let eventId: string | null = null;
  let dataLines: string[] = [];

  function dispatchEvent() {
    if (dataLines.length === 0 && eventId === null && eventName === "message") {
      return;
    }
    onFrame({
      event: eventName,
      id: eventId,
      data: dataLines.length > 0 ? dataLines.join("\n") : null,
      comment: null,
    });
    eventName = "message";
    eventId = null;
    dataLines = [];
  }

  function processLine(rawLine: string) {
    const line = rawLine.endsWith("\r") ? rawLine.slice(0, -1) : rawLine;
    if (line === "") {
      dispatchEvent();
      return;
    }
    if (line.startsWith(":")) {
      const comment = line.slice(1).startsWith(" ") ? line.slice(2) : line.slice(1);
      onFrame({ event: "comment", id: null, data: null, comment });
      return;
    }
    const colonIndex = line.indexOf(":");
    const field = colonIndex === -1 ? line : line.slice(0, colonIndex);
    const rawValue = colonIndex === -1 ? "" : line.slice(colonIndex + 1);
    const value = rawValue.startsWith(" ") ? rawValue.slice(1) : rawValue;

    if (field === "event") {
      eventName = value || "message";
    } else if (field === "id") {
      if (!value.includes("\0")) {
        eventId = value;
      }
    } else if (field === "data") {
      dataLines.push(value);
    }
  }

  return {
    push(chunk: string) {
      buffer += chunk;
      let newlineIndex = buffer.indexOf("\n");
      while (newlineIndex !== -1) {
        const line = buffer.slice(0, newlineIndex);
        buffer = buffer.slice(newlineIndex + 1);
        processLine(line);
        newlineIndex = buffer.indexOf("\n");
      }
    },
    finish() {
      if (buffer.length > 0) {
        processLine(buffer);
        buffer = "";
      }
      dispatchEvent();
    },
  };
}
