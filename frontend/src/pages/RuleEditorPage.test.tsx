import { act, fireEvent, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError, apiClient } from "../api/client";
import type { FeedTemplateResponse, TemplatePreviewResponse } from "../api/types";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { renderWithDataRouter } from "../test/renderApp";

function makeRule(id: number, overrides: Partial<FeedTemplateResponse> = {}): FeedTemplateResponse {
  return {
    id,
    eventType: id === 1 ? "payment.received" : "invoice.created",
    template: "Payment of {{data.amount|money:data.currency}} received from {{data.customer}}",
    icon: "receipt",
    notable: id === 1,
    version: 2,
    updatedAt: "2026-12-28T10:00:00.000Z",
    ...overrides,
  };
}

function seedToken(roles: string[]) {
  const token = makeFakeJwt({ sub: "tester", roles, exp: futureExp() });
  window.sessionStorage.setItem("eventripple.jwt", token);
}

afterEach(() => {
  vi.useRealTimers();
});

describe("RuleEditorPage (Feed wording)", () => {
  it("shows loading, empty, and error states with Retry", async () => {
    seedToken(["ADMIN"]);
    const listSpy = vi.spyOn(apiClient, "listTemplates").mockReturnValueOnce(new Promise(() => {}));

    const { unmount } = renderWithDataRouter("/rules");
    expect(screen.getByRole("status", { name: "Loading events" })).toBeInTheDocument();
    unmount();

    listSpy
      .mockClear()
      .mockRejectedValueOnce(new NetworkError())
      .mockResolvedValueOnce({ items: [], page: 0, size: 50, totalElements: 0, totalPages: 0 });

    const user = userEvent.setup();
    renderWithDataRouter("/rules");

    expect(await screen.findByRole("alert")).toHaveTextContent("Can't load feed wording right now.");
    await user.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText("No rules yet.")).toBeInTheDocument();
    expect(listSpy).toHaveBeenCalledTimes(2);
  });

  it("shows read-only view for members with notice and live preview enabled", async () => {
    seedToken(["USER"]);
    vi.spyOn(apiClient, "listTemplates").mockResolvedValue({
      items: [makeRule(1)],
      page: 0,
      size: 50,
      totalElements: 1,
      totalPages: 1,
    });
    vi.spyOn(apiClient, "previewTemplateDraft").mockResolvedValue({
      text: "Payment of ₹12,000 received from Acme",
      icon: "receipt",
      notable: true,
    });

    renderWithDataRouter("/rules");

    expect(await screen.findByText("Only admins can change rules.")).toBeInTheDocument();
    expect(await screen.findByLabelText("Event type")).toBeDisabled();
    expect(screen.getByLabelText("Template")).toBeDisabled();
    expect(screen.queryByRole("button", { name: "New rule" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Save changes" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Delete rule" })).not.toBeInTheDocument();

    expect(await screen.findByText("₹12,000")).toBeInTheDocument();
  });

  it("prefills payment sample data under disclosure, inserts variables, and shows plain icon names", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listTemplates").mockResolvedValue({
      items: [],
      page: 0,
      size: 50,
      totalElements: 0,
      totalPages: 0,
    });

    const user = userEvent.setup();
    renderWithDataRouter("/rules");
    await screen.findByText("No rules yet.");

    await user.click(screen.getAllByRole("button", { name: "New rule" })[0]);
    expect(
      screen.getByText(
        "Example: Payment of {{data.amount|money:data.currency}} received from {{data.customer}}",
      ),
    ).toBeInTheDocument();

    // Template variable insertion button works.
    await user.click(screen.getByRole("button", { name: "Customer" }));
    expect(screen.getByLabelText("Template")).toHaveValue("{{data.customer}}");

    // Plain icon names (no raw DollarSign identifier).
    expect(screen.getByRole("button", { name: "Money" })).toBeInTheDocument();
    expect(screen.queryByText("DollarSign")).not.toBeInTheDocument();

    // Sample data sits inside disclosure.
    await user.click(await screen.findByText("Change sample data"));
    expect(screen.getByLabelText("Sample person")).toHaveValue("Asha");
    expect(screen.getByLabelText("Sample data (JSON)")).toHaveValue(
      '{"amount":12000,"currency":"INR","customer":"Acme"}',
    );
  });

  it("creates, edits, and deletes a rule with inline confirmation (no browser dialog)", async () => {
    seedToken(["ADMIN"]);
    const createdRule = makeRule(10, { eventType: "order.paid", version: 0 });
    const updatedRule = { ...createdRule, template: "Order paid", version: 1 };

    vi.spyOn(apiClient, "listTemplates").mockResolvedValue({
      items: [],
      page: 0,
      size: 50,
      totalElements: 0,
      totalPages: 0,
    });
    vi.spyOn(apiClient, "previewTemplateDraft").mockResolvedValue({
      text: "Preview text",
      icon: null,
      notable: false,
    });
    const createSpy = vi.spyOn(apiClient, "createTemplate").mockResolvedValue(createdRule);
    const updateSpy = vi.spyOn(apiClient, "updateTemplate").mockResolvedValue(updatedRule);
    const deleteSpy = vi.spyOn(apiClient, "deleteTemplate").mockResolvedValue(undefined);
    const confirmSpy = vi.spyOn(window, "confirm");

    const user = userEvent.setup();
    renderWithDataRouter("/rules");
    await screen.findByText("No rules yet.");

    await user.click(screen.getAllByRole("button", { name: "New rule" })[0]);
    await user.type(screen.getByLabelText("Event type"), "order.paid");
    fireEvent.change(screen.getByLabelText("Template"), { target: { value: "{{actor}} paid" } });
    await user.click(screen.getByRole("button", { name: "Create rule" }));

    expect(await screen.findByText("Wording created.")).toBeInTheDocument();
    expect(createSpy).toHaveBeenCalledWith(expect.any(String), {
      eventType: "order.paid",
      template: "{{actor}} paid",
      icon: null,
      notable: false,
    });

    fireEvent.change(screen.getByLabelText("Template"), { target: { value: "Order paid" } });
    await user.click(screen.getByRole("button", { name: "Save changes" }));
    expect(await screen.findByText("Wording saved.")).toBeInTheDocument();
    expect(updateSpy).toHaveBeenCalledWith(expect.any(String), 10, {
      eventType: "order.paid",
      template: "Order paid",
      icon: "receipt",
      notable: false,
      version: 0,
    });

    await user.click(screen.getByRole("button", { name: "Delete rule" }));
    expect(
      screen.getByText("Delete this rule? Existing feed lines won't change."),
    ).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Cancel" }));
    expect(deleteSpy).not.toHaveBeenCalled();

    await user.click(screen.getByRole("button", { name: "Delete rule" }));
    await user.click(screen.getByRole("button", { name: "Confirm delete" }));
    expect(await screen.findByText("Wording deleted.")).toBeInTheDocument();
    expect(deleteSpy).toHaveBeenCalledWith(expect.any(String), 10);
    expect(confirmSpy).not.toHaveBeenCalled();
  });

  it("shows field errors, duplicate event type, and stale version reload", async () => {
    seedToken(["ADMIN"]);
    const initial = makeRule(1, { version: 2 });
    const reloaded = makeRule(1, { template: "Fresh server template", version: 3 });

    vi.spyOn(apiClient, "listTemplates").mockResolvedValue({
      items: [initial],
      page: 0,
      size: 50,
      totalElements: 1,
      totalPages: 1,
    });
    vi.spyOn(apiClient, "previewTemplateDraft").mockResolvedValue({
      text: "Preview",
      icon: "receipt",
      notable: true,
    });
    vi.spyOn(apiClient, "updateTemplate")
      .mockRejectedValueOnce(
        new ApiError(400, "VALIDATION_ERROR", "Validation failed", [
          { field: "eventType", message: "must be lowercase dotted" },
        ]),
      )
      .mockRejectedValueOnce(
        new ApiError(409, "CONFLICT", "Template already exists for eventType: invoice.created"),
      )
      .mockRejectedValueOnce(
        new ApiError(409, "CONFLICT", "Template was modified by another request. Reload and try again."),
      );
    const getSpy = vi.spyOn(apiClient, "getTemplate").mockResolvedValue(reloaded);

    const user = userEvent.setup();
    renderWithDataRouter("/rules");
    await screen.findByLabelText("Event type");

    fireEvent.change(screen.getByLabelText("Event type"), { target: { value: "BAD" } });
    await user.click(screen.getByRole("button", { name: "Save changes" }));
    expect(await screen.findByText("Error: must be lowercase dotted")).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText("Event type"), { target: { value: "invoice.created" } });
    await user.click(screen.getByRole("button", { name: "Save changes" }));
    expect(await screen.findByText("Error: already exists")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Save changes" }));
    await user.click(await screen.findByRole("button", { name: "Reload rule" }));

    expect(await screen.findByText("Reloaded the latest version of this rule.")).toBeInTheDocument();
    expect(getSpy).toHaveBeenCalledWith(expect.any(String), 1);
    expect(screen.getByLabelText("Template")).toHaveValue("Fresh server template");
    expect(screen.getByText(/Version 3/)).toBeInTheDocument();
  });

  it("guards unsaved changes when switching rules, clicking menu, and pressing Back", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listTemplates").mockResolvedValue({
      items: [makeRule(1), makeRule(2, { eventType: "invoice.created", template: "Inv {{subject}}" })],
      page: 0,
      size: 50,
      totalElements: 2,
      totalPages: 1,
    });
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({ items: [], nextCursor: null, watermark: 0 });
    vi.spyOn(apiClient, "getFeedAnalytics").mockResolvedValue({
      hours: 72,
      from: "2026-12-28T00:00:00Z",
      to: "2026-12-31T00:00:00Z",
      buckets: [],
      total: 0,
    });
    vi.spyOn(apiClient, "listFailedEvents").mockResolvedValue({
      items: [],
      page: 0,
      size: 10,
      totalElements: 0,
      totalPages: 0,
    });
    vi.spyOn(apiClient, "listNotifications").mockResolvedValue({
      items: [],
      page: 0,
      size: 10,
      totalElements: 0,
      totalPages: 0,
    });
    vi.spyOn(apiClient, "getFacets").mockResolvedValue({ types: [], sources: [], actors: [] });
    vi.spyOn(apiClient, "previewTemplateDraft").mockResolvedValue({
      text: "Preview",
      icon: "receipt",
      notable: true,
    });

    const user = userEvent.setup();
    const { router } = renderWithDataRouter("/live");
    await screen.findByRole("heading", { name: "Latest" });

    await user.click(screen.getByRole("link", { name: "Feed wording" }));
    await screen.findByRole("heading", { name: "Feed wording" });
    await screen.findByLabelText("Template");

    fireEvent.change(screen.getByLabelText("Template"), { target: { value: "Edited unsaved" } });

    await user.click(screen.getByRole("button", { name: /Invoice created/i }));
    expect(screen.getByText("You have unsaved changes.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Keep editing" }));
    expect(screen.getByLabelText("Template")).toHaveValue("Edited unsaved");

    await user.click(screen.getByRole("link", { name: "History" }));
    expect(await screen.findByText("You have unsaved changes.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Keep editing" }));
    expect(screen.getByRole("heading", { name: "Feed wording" })).toBeInTheDocument();

    await act(async () => {
      await router.navigate(-1);
    });
    expect(await screen.findByText("You have unsaved changes.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Discard changes" }));
    expect(await screen.findByRole("heading", { name: "Latest" })).toBeInTheDocument();
  });

  it("debounces live preview, validates sample JSON, and ignores stale responses", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    seedToken(["ADMIN"]);

    vi.spyOn(apiClient, "listTemplates").mockResolvedValue({
      items: [],
      page: 0,
      size: 50,
      totalElements: 0,
      totalPages: 0,
    });

    let resolveFirst!: (val: TemplatePreviewResponse) => void;
    let resolveSecond!: (val: TemplatePreviewResponse) => void;

    const previewSpy = vi
      .spyOn(apiClient, "previewTemplateDraft")
      .mockImplementationOnce(
        () => new Promise<TemplatePreviewResponse>((resolve) => { resolveFirst = resolve; }),
      )
      .mockImplementationOnce(
        () => new Promise<TemplatePreviewResponse>((resolve) => { resolveSecond = resolve; }),
      );

    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    renderWithDataRouter("/rules");
    await screen.findByText("No rules yet.");
    await user.click(screen.getAllByRole("button", { name: "New rule" })[0]);

    fireEvent.change(screen.getByLabelText("Template"), { target: { value: "First draft" } });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(320);
    });
    expect(previewSpy).toHaveBeenCalledTimes(1);
    expect(previewSpy.mock.calls[0][1].eventType).toBeUndefined();

    fireEvent.change(screen.getByLabelText("Template"), { target: { value: "Second draft" } });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(320);
    });
    expect(previewSpy).toHaveBeenCalledTimes(2);

    resolveSecond({ text: "Newer preview", icon: null, notable: false });
    expect(await screen.findByText("Newer preview")).toBeInTheDocument();

    resolveFirst({ text: "Stale preview", icon: null, notable: false });
    await Promise.resolve();
    expect(screen.getByText("Newer preview")).toBeInTheDocument();
    expect(screen.queryByText("Stale preview")).not.toBeInTheDocument();

    await user.click(await screen.findByText("Change sample data"));
    fireEvent.change(screen.getByLabelText("Sample data (JSON)"), { target: { value: "[1,2]" } });
    expect(await screen.findByText("Error: must be a JSON object")).toBeInTheDocument();
    expect(previewSpy).toHaveBeenCalledTimes(2);
  });

  it("cancels delete, shows delete error, handles preview error, and handles 401 on delete", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listTemplates").mockResolvedValue({
      items: [makeRule(1)],
      page: 0,
      size: 50,
      totalElements: 1,
      totalPages: 1,
    });
    vi.spyOn(apiClient, "previewTemplateDraft").mockRejectedValue(
      new ApiError(400, "VALIDATION_ERROR", "Bad placeholder"),
    );
    vi.spyOn(apiClient, "deleteTemplate")
      .mockRejectedValueOnce(new NetworkError())
      .mockRejectedValueOnce(new ApiError(401, "UNAUTHORIZED", "Expired"));

    const user = userEvent.setup();
    renderWithDataRouter("/rules");
    await screen.findByLabelText("Template");
    expect(await screen.findByText(/Bad placeholder/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Delete rule" }));
    await user.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.queryByRole("button", { name: "Confirm delete" })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Delete rule" }));
    await user.click(screen.getByRole("button", { name: "Confirm delete" }));
    expect(await screen.findByRole("alert")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Delete rule" }));
    await user.click(screen.getByRole("button", { name: "Confirm delete" }));
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Your session has ended. Sign in again.");
  });

  it("handles sample JSON syntax error, network save error, and 401 on initial list", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listTemplates").mockResolvedValue({
      items: [makeRule(1)],
      page: 0,
      size: 50,
      totalElements: 1,
      totalPages: 1,
    });
    vi.spyOn(apiClient, "previewTemplateDraft").mockResolvedValue({ text: "ok", icon: null, notable: false });
    vi.spyOn(apiClient, "updateTemplate").mockRejectedValueOnce(new NetworkError());

    const user = userEvent.setup();
    renderWithDataRouter("/rules");
    await screen.findByLabelText("Template");

    await user.click(await screen.findByText("Change sample data"));
    fireEvent.change(screen.getByLabelText("Sample data (JSON)"), { target: { value: "{bad" } });
    expect(await screen.findByText(/must be valid JSON/i)).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText("Sample data (JSON)"), { target: { value: "{}" } });
    fireEvent.change(screen.getByLabelText("Template"), { target: { value: "Changed" } });
    await user.click(screen.getByRole("button", { name: "Save changes" }));
    expect(await screen.findByRole("alert")).toBeInTheDocument();
  });

  it("signs out on 401 when loading templates", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listTemplates").mockRejectedValueOnce(
      new ApiError(401, "UNAUTHORIZED", "Expired"),
    );
    renderWithDataRouter("/rules");
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
  });

  it("handles beforeunload guard, Revert, icon buttons, and save 401", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listTemplates").mockResolvedValue({
      items: [makeRule(1)],
      page: 0,
      size: 50,
      totalElements: 1,
      totalPages: 1,
    });
    vi.spyOn(apiClient, "previewTemplateDraft").mockResolvedValue({ text: "ok", icon: null, notable: false });
    vi.spyOn(apiClient, "updateTemplate").mockRejectedValueOnce(
      new ApiError(401, "UNAUTHORIZED", "Expired"),
    );

    const user = userEvent.setup();
    renderWithDataRouter("/rules");
    await screen.findByLabelText("Template");

    fireEvent.change(screen.getByLabelText("Template"), { target: { value: "Dirty" } });
    const ev = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(ev);
    expect(ev.defaultPrevented).toBe(true);

    await user.click(await screen.findByText("Change sample data"));
    fireEvent.change(screen.getByLabelText("Sample app"), { target: { value: "crm" } });
    fireEvent.change(screen.getByLabelText("Sample person"), { target: { value: "Rohan" } });
    fireEvent.change(screen.getByLabelText("Sample person ID"), { target: { value: "u-2" } });
    fireEvent.change(screen.getByLabelText("Sample subject"), { target: { value: "Acme Corp" } });
    fireEvent.change(screen.getByLabelText("Sample time (ISO-8601)"), { target: { value: "2026-12-28T10:00:00Z" } });
    await user.click(screen.getByRole("button", { name: "Money" }));
    await user.click(screen.getByRole("button", { name: "Revert" }));
    expect(screen.getByLabelText("Template")).toHaveValue(makeRule(1).template);

    await user.click(screen.getByLabelText("Mark as Notable"));
    await user.click(screen.getByRole("button", { name: "Save changes" }));
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
  });

  it("handles conflict reload failure and 401, and selects next rule after deleting one of multiple", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listTemplates").mockResolvedValue({
      items: [makeRule(1), makeRule(2, { eventType: "invoice.created", template: "Inv {{subject}}" })],
      page: 0,
      size: 50,
      totalElements: 2,
      totalPages: 1,
    });
    vi.spyOn(apiClient, "previewTemplateDraft").mockResolvedValue({ text: "ok", icon: null, notable: false });
    vi.spyOn(apiClient, "updateTemplate").mockRejectedValue(
      new ApiError(409, "CONFLICT", "Template was modified by another request. Reload and try again."),
    );
    vi.spyOn(apiClient, "getTemplate")
      .mockRejectedValueOnce(new NetworkError())
      .mockRejectedValueOnce(new ApiError(401, "UNAUTHORIZED", "Expired"));
    vi.spyOn(apiClient, "deleteTemplate").mockResolvedValueOnce(undefined);

    const user = userEvent.setup();
    renderWithDataRouter("/rules");
    await screen.findByLabelText("Template");

    await user.click(screen.getByRole("button", { name: "Delete rule" }));
    await user.click(screen.getByRole("button", { name: "Confirm delete" }));
    expect(await screen.findByLabelText("Event type")).toHaveValue("invoice.created");

    fireEvent.change(screen.getByLabelText("Template"), { target: { value: "Stale edit" } });
    await user.click(screen.getByRole("button", { name: "Save changes" }));
    await user.click(await screen.findByRole("button", { name: "Reload rule" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(/Couldn't reload/i);

    await user.click(screen.getByRole("button", { name: "Reload rule" }));
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
  });

  it("maps 500 error and shows sample field errors from preview", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "listTemplates").mockResolvedValue({
      items: [makeRule(1)],
      page: 0,
      size: 50,
      totalElements: 1,
      totalPages: 1,
    });
    vi.spyOn(apiClient, "previewTemplateDraft").mockRejectedValue(
      new ApiError(400, "VALIDATION_ERROR", "Validation failed", [
        { field: "sample.source", message: "too long" },
        { field: "sample.occurredAtValidOffsetTimestamp", message: "bad timestamp" },
      ]),
    );
    vi.spyOn(apiClient, "updateTemplate").mockRejectedValueOnce(new ApiError(500, "INTERNAL", "Server error"));

    const user = userEvent.setup();
    renderWithDataRouter("/rules");
    await user.click(await screen.findByText("Change sample data"));
    expect(await screen.findByText("Error: too long")).toBeInTheDocument();
    expect(screen.getByText("Error: bad timestamp")).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText("Template"), { target: { value: "New text" } });
    await user.click(screen.getByRole("button", { name: "Save changes" }));
    expect(await screen.findByText(/Server error/)).toBeInTheDocument();
  });
});
