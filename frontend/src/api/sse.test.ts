import { describe, expect, it } from "vitest";
import { createSseParser } from "./sse";
import type { SseFrame } from "./types";

describe("createSseParser", () => {
  it("parses comment heartbeats and feed_item frames across split chunks", () => {
    const frames: SseFrame[] = [];
    const parser = createSseParser((frame) => frames.push(frame));

    parser.push(":connected\n\n:heartbeat\n");
    parser.push("event: feed_item\r\nid: 42\r\n");
    parser.push('data: {"id":42,');
    parser.push('"renderedText":"Payment received"}\r\n\r\n');
    parser.finish();

    expect(frames).toEqual([
      { event: "comment", id: null, data: null, comment: "connected" },
      { event: "comment", id: null, data: null, comment: "heartbeat" },
      {
        event: "feed_item",
        id: "42",
        data: '{"id":42,"renderedText":"Payment received"}',
        comment: null,
      },
    ]);
  });

  it("joins multi-line data fields with newline", () => {
    const frames: SseFrame[] = [];
    const parser = createSseParser((frame) => frames.push(frame));

    parser.push("event: feed_item\ndata: line1\ndata: line2\n\n");
    expect(frames).toEqual([
      { event: "feed_item", id: null, data: "line1\nline2", comment: null },
    ]);
  });

  it("handles trailing frame without newline, ignores null-byte id, and skips empty dispatch", () => {
    const frames: SseFrame[] = [];
    const parser = createSseParser((frame) => frames.push(frame));

    parser.push("\n\n");
    parser.push("id: bad\0id\nevent: custom\ndata: tail");
    parser.finish();

    expect(frames).toEqual([
      { event: "custom", id: null, data: "tail", comment: null },
    ]);
  });

  it("handles leading-space comments, empty event name reset, unknown fields, and bare lines", () => {
    const frames: SseFrame[] = [];
    const parser = createSseParser((frame) => frames.push(frame));

    parser.push(": spaced comment\n");
    parser.push("event:\nunknown: ignored\nbareline\ndata: msg\n\n");
    parser.finish();

    expect(frames).toEqual([
      { event: "comment", id: null, data: null, comment: "spaced comment" },
      { event: "message", id: null, data: "msg", comment: null },
    ]);
  });
});
