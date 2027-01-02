import { fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError, apiClient } from "../api/client";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { renderWithDataRouter } from "../test/renderApp";

function seedToken(roles: string[]) {
  const token = makeFakeJwt({ sub: "tester", roles, exp: futureExp() });
  window.sessionStorage.setItem("eventripple.jwt", token);
}

describe("EmitTestEventPage", () => {
  it("blocks members with no-permission panel", async () => {
    seedToken(["USER"]);
    renderWithDataRouter("/emit");
    expect(await screen.findByRole("status")).toHaveTextContent("Only admins can view this page.");
  });

  it("submits prefilled payment.received sample with occurredAt set at send time", async () => {
    seedToken(["ADMIN"]);
    const sendSpy = vi
      .spyOn(apiClient, "sendTestEvent")
      .mockResolvedValue({ eventId: 42, status: "RECEIVED" });

    const user = userEvent.setup();
    renderWithDataRouter("/emit");

    expect(screen.getByLabelText("App")).toHaveValue("billing");
    expect(screen.getByLabelText("Event")).toHaveValue("payment.received");
    expect(screen.getByLabelText("Person")).toHaveValue("Asha");

    await user.click(screen.getByRole("button", { name: "Send test event" }));

    const heading = await screen.findByText("Test event accepted");
    const resultPanel = heading.closest("[role='status']") as HTMLElement;
    expect(within(resultPanel).getByText("42")).toBeInTheDocument();
    expect(within(resultPanel).getByText(/Waiting to process \(RECEIVED\)/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Open Live feed" })).toHaveAttribute("href", "/live");

    const sentPayload = sendSpy.mock.calls[0][1];
    expect(sentPayload.source).toBe("billing");
    expect(sentPayload.type).toBe("payment.received");
    expect(sentPayload.actor).toBe("Asha");
    expect(sentPayload.data).toEqual({ amount: 12000, currency: "INR", customer: "Acme" });
    expect(Number.isNaN(Date.parse(sentPayload.occurredAt))).toBe(false);
  });

  it("keeps id omitted and resends exact same payload on Send again when initial id was blank", async () => {
    seedToken(["ADMIN"]);
    const sendSpy = vi
      .spyOn(apiClient, "sendTestEvent")
      .mockResolvedValueOnce({ eventId: 77, status: "RECEIVED" })
      .mockResolvedValueOnce({ eventId: 77, status: "RECEIVED" });

    const user = userEvent.setup();
    renderWithDataRouter("/emit");

    await user.click(screen.getByText("Advanced"));
    fireEvent.change(screen.getByLabelText("Event ID"), { target: { value: "" } });
    await user.click(screen.getByRole("button", { name: "Send test event" }));

    await screen.findByText("Test event accepted");
    expect(screen.getByText(/ID sent: derived by server/)).toBeInTheDocument();
    expect("id" in sendSpy.mock.calls[0][1]).toBe(false);

    await user.click(screen.getByRole("button", { name: "Send again" }));
    expect(
      await screen.findByText("Same event sent again. Check Live feed: it should appear only once."),
    ).toBeInTheDocument();

    expect("id" in sendSpy.mock.calls[1][1]).toBe(false);
    expect(sendSpy.mock.calls[1][1]).toEqual(sendSpy.mock.calls[0][1]);
  });

  it("disables Send until New event and warns when form is edited after send (#2, #3)", async () => {
    seedToken(["ADMIN"]);
    const sendSpy = vi
      .spyOn(apiClient, "sendTestEvent")
      .mockResolvedValueOnce({ eventId: 50, status: "RECEIVED" })
      .mockResolvedValueOnce({ eventId: 50, status: "RECEIVED" });

    const user = userEvent.setup();
    renderWithDataRouter("/emit");

    await user.click(screen.getByText("Advanced"));
    const originalId = (screen.getByLabelText("Event ID") as HTMLInputElement).value;
    await user.click(screen.getByRole("button", { name: "Send test event" }));
    await screen.findByText("Test event accepted");

    const sendBtn = screen.getByRole("button", { name: "Send test event" });
    expect(sendBtn).toBeDisabled();

    fireEvent.change(screen.getByLabelText("Subject"), { target: { value: "Edited Corp" } });
    expect(sendBtn).toBeDisabled();
    expect(
      screen.getByText(
        "You edited the form. Send again will resend the previous payload, not your changes.",
      ),
    ).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Send again" }));
    expect(sendSpy.mock.calls[1][1].subject).toBe("Acme");
    expect(sendSpy.mock.calls[1][1].id).toBe(originalId);

    await user.click(screen.getByRole("button", { name: "New event" }));
    expect(screen.getByRole("button", { name: "Send test event" })).toBeEnabled();
    expect((screen.getByLabelText("Event ID") as HTMLInputElement).value).not.toBe(originalId);
  });

  it("retries with the exact same id and occurredAt after a network error (#5)", async () => {
    seedToken(["ADMIN"]);
    const sendSpy = vi
      .spyOn(apiClient, "sendTestEvent")
      .mockRejectedValueOnce(new NetworkError())
      .mockResolvedValueOnce({ eventId: 88, status: "RECEIVED" });

    const user = userEvent.setup();
    renderWithDataRouter("/emit");

    await user.click(screen.getByRole("button", { name: "Send test event" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Retrying sends the same event ID and time.",
    );

    await user.click(screen.getByRole("button", { name: "Retry send" }));
    expect(await screen.findByText("Test event accepted")).toBeInTheDocument();
    expect(sendSpy.mock.calls[1][1].id).toBe(sendSpy.mock.calls[0][1].id);
    expect(sendSpy.mock.calls[1][1].occurredAt).toBe(sendSpy.mock.calls[0][1].occurredAt);
  });

  it("shows field errors beside fields and unmatched 400 errors in general panel (#6)", async () => {
    seedToken(["ADMIN"]);
    vi.spyOn(apiClient, "sendTestEvent")
      .mockRejectedValueOnce(
        new ApiError(400, "VALIDATION_ERROR", "Validation failed", [
          { field: "type", message: "must be lowercase dotted" },
          { field: "dataObjectOrNull", message: "must be a JSON object" },
          { field: "unknownRule", message: "payload rejected" },
        ]),
      )
      .mockRejectedValueOnce(
        new ApiError(400, "VALIDATION_ERROR", "occurredAt must not be more than 5 minutes in the future", []),
      );

    const user = userEvent.setup();
    renderWithDataRouter("/emit");

    await user.click(screen.getByRole("button", { name: "Send test event" }));
    expect(await screen.findByText("Error: must be lowercase dotted")).toBeInTheDocument();
    expect(screen.getByText("Error: must be a JSON object")).toBeInTheDocument();
    expect(screen.getByText(/unknownRule: payload rejected/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Send test event" }));
    expect(
      await screen.findByText(/occurredAt must not be more than 5 minutes in the future/),
    ).toBeInTheDocument();
  });

  it("validates raw JSON locally and handles 413, 403, and 401", async () => {
    seedToken(["ADMIN"]);
    const sendSpy = vi
      .spyOn(apiClient, "sendTestEvent")
      .mockRejectedValueOnce(new ApiError(413, "PAYLOAD_TOO_LARGE", "Too large"))
      .mockRejectedValueOnce(new ApiError(403, "FORBIDDEN", "Access denied"))
      .mockRejectedValueOnce(new ApiError(401, "UNAUTHORIZED", "Authentication required"));

    const user = userEvent.setup();
    renderWithDataRouter("/emit");

    await user.click(screen.getByText("Advanced"));
    await user.click(screen.getByLabelText("Edit raw JSON data"));
    fireEvent.change(screen.getByLabelText("Data (JSON)"), { target: { value: "[1,2]" } });
    await user.click(screen.getByRole("button", { name: "Send test event" }));
    expect(screen.getByText("Error: must be a JSON object")).toBeInTheDocument();
    expect(sendSpy).not.toHaveBeenCalled();

    fireEvent.change(screen.getByLabelText("Data (JSON)"), { target: { value: '{"ok":true}' } });
    await user.click(screen.getByRole("button", { name: "Send test event" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Event body is too large (maximum 64 KB).",
    );

    await user.click(screen.getByRole("button", { name: "Send test event" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Only admins can send test events.");

    await user.click(screen.getByRole("button", { name: "Send test event" }));
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Your session has ended. Sign in again.");
  });

  it("switches App/Event fields, handles invalid JSON syntax, and accepts blank optional fields", async () => {
    seedToken(["ADMIN"]);
    const sendSpy = vi.spyOn(apiClient, "sendTestEvent").mockResolvedValue({ eventId: 99, status: "RECEIVED" });
    const user = userEvent.setup();
    renderWithDataRouter("/emit");

    await user.click(screen.getByText("Advanced"));
    await user.click(screen.getByLabelText("Edit raw JSON data"));
    fireEvent.change(screen.getByLabelText("Data (JSON)"), { target: { value: "{broken" } });
    await user.click(screen.getByRole("button", { name: "Send test event" }));
    expect(await screen.findByText(/must be valid JSON/i)).toBeInTheDocument();
    expect(sendSpy).not.toHaveBeenCalled();

    await user.selectOptions(screen.getByLabelText("App"), "support");
    expect(screen.getByLabelText("Event")).toHaveValue("ticket.opened");
    expect(screen.getByLabelText("Ticket ID")).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "" } });
    fireEvent.change(screen.getByLabelText("Actor ID"), { target: { value: "" } });
    fireEvent.change(screen.getByLabelText("Ticket ID"), { target: { value: "" } });
    fireEvent.change(screen.getByLabelText("Occurred at (ISO-8601)"), { target: { value: "" } });
    fireEvent.change(screen.getByLabelText("Data (JSON)"), { target: { value: "" } });
    await user.click(screen.getByRole("button", { name: "Send test event" }));
    expect(await screen.findByText("Test event accepted")).toBeInTheDocument();
    expect(sendSpy.mock.calls[0][1].source).toBe("support");
    expect(sendSpy.mock.calls[0][1].type).toBe("ticket.opened");
    expect(sendSpy.mock.calls[0][1].actor).toBeUndefined();
    expect(sendSpy.mock.calls[0][1].data).toBeUndefined();

    await user.click(screen.getByRole("button", { name: "New event" }));
    expect(screen.getByRole("button", { name: "Send test event" })).toBeEnabled();
    expect(screen.queryByText("Test event accepted")).not.toBeInTheDocument();
  });

  it("validates amount input and clears field error on edit, sends custom currency, and supports CRM", async () => {
    seedToken(["ADMIN"]);
    const sendSpy = vi.spyOn(apiClient, "sendTestEvent").mockResolvedValue({ eventId: 101, status: "RECEIVED" });
    const user = userEvent.setup();
    renderWithDataRouter("/emit");

    fireEvent.change(screen.getByLabelText("Amount"), { target: { value: "abc" } });
    await user.click(screen.getByRole("button", { name: "Send test event" }));
    expect(await screen.findByText(/Enter a valid amount|number/i)).toBeInTheDocument();
    expect(sendSpy).not.toHaveBeenCalled();

    fireEvent.change(screen.getByLabelText("Amount"), { target: { value: "2500" } });
    expect(screen.queryByText(/Enter a valid amount|number/i)).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText("Currency"), { target: { value: "USD" } });
    await user.click(screen.getByRole("button", { name: "Send test event" }));
    expect(await screen.findByText("Test event accepted")).toBeInTheDocument();
    expect(sendSpy.mock.calls[0][1].data).toMatchObject({ amount: 2500, currency: "USD" });

    await user.click(screen.getByRole("button", { name: "New event" }));
    await user.selectOptions(screen.getByLabelText("App"), "crm");
    expect(screen.getByLabelText("Event")).toHaveValue("deal.won");
  });
});
