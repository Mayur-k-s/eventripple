import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { describe, expect, it, vi } from "vitest";
import { App } from "../App";
import { AuthProvider } from "../auth/AuthContext";
import { apiClient, ApiError, NetworkError } from "../api/client";
import { futureExp, makeFakeJwt, pastExp } from "../test/jwtHelper";

function renderApp() {
  return render(
    <MemoryRouter initialEntries={["/live"]}>
      <AuthProvider>
        <App />
      </AuthProvider>
    </MemoryRouter>,
  );
}

describe("TokenGatePage", () => {
  it("shows error when submitted empty", async () => {
    const user = userEvent.setup();
    renderApp();

    await user.click(screen.getByRole("button", { name: "Continue" }));
    expect(screen.getByRole("alert")).toHaveTextContent("Paste a token to continue.");
  });

  it("shows error for malformed token", async () => {
    const user = userEvent.setup();
    renderApp();

    await user.type(screen.getByLabelText("Access token"), "not-a-real-jwt");
    await user.click(screen.getByRole("button", { name: "Continue" }));
    expect(screen.getByRole("alert")).toHaveTextContent("That doesn't look like a valid token.");
  });

  it("shows error for expired token without calling backend", async () => {
    const getFeedSpy = vi.spyOn(apiClient, "getFeed");
    const user = userEvent.setup();
    renderApp();

    const expired = makeFakeJwt({ sub: "admin-user", roles: ["ADMIN"], exp: pastExp() });
    await user.type(screen.getByLabelText("Access token"), expired);
    await user.click(screen.getByRole("button", { name: "Continue" }));

    expect(screen.getByRole("alert")).toHaveTextContent(
      "This token has expired. Mint a fresh one and try again.",
    );
    expect(getFeedSpy).not.toHaveBeenCalled();
  });

  it("rejects SERVICE-only tokens with the required message", async () => {
    const getFeedSpy = vi.spyOn(apiClient, "getFeed");
    const user = userEvent.setup();
    renderApp();

    const serviceToken = makeFakeJwt({ sub: "billing", roles: ["SERVICE"], exp: futureExp() });
    await user.type(screen.getByLabelText("Access token"), serviceToken);
    await user.click(screen.getByRole("button", { name: "Continue" }));

    expect(screen.getByRole("alert")).toHaveTextContent(
      "Use an admin or member token to sign in.",
    );
    expect(getFeedSpy).not.toHaveBeenCalled();
  });

  it("shows error when backend rejects token with 401", async () => {
    vi.spyOn(apiClient, "getFeed").mockRejectedValue(
      new ApiError(401, "UNAUTHORIZED", "Authentication required"),
    );
    const user = userEvent.setup();
    renderApp();

    const token = makeFakeJwt({ sub: "admin-user", roles: ["ADMIN"], exp: futureExp() });
    await user.type(screen.getByLabelText("Access token"), token);
    await user.click(screen.getByRole("button", { name: "Continue" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "This token was rejected. Check that it matches the running server.",
    );
    expect(window.sessionStorage.getItem("eventripple.jwt")).toBeNull();
  });

  it("shows error when server is unreachable", async () => {
    vi.spyOn(apiClient, "getFeed").mockRejectedValue(new NetworkError());
    const user = userEvent.setup();
    renderApp();

    const token = makeFakeJwt({ sub: "viewer-user", roles: ["USER"], exp: futureExp() });
    await user.type(screen.getByLabelText("Access token"), token);
    await user.click(screen.getByRole("button", { name: "Continue" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Can't reach the server right now.",
    );
  });

  it("stores valid token in sessionStorage and enters Live feed", async () => {
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({ items: [], nextCursor: null, watermark: 1 });
    vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_tok, callbacks, signal) => {
      callbacks.onOpen?.();
      await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
    });

    const user = userEvent.setup();
    renderApp();

    const token = makeFakeJwt({ sub: "admin-user", roles: ["ADMIN"], exp: futureExp() });
    await user.type(screen.getByLabelText("Access token"), token);
    await user.click(screen.getByRole("button", { name: "Continue" }));

    expect(await screen.findByRole("heading", { name: "Live feed" })).toBeInTheDocument();
    expect(window.sessionStorage.getItem("eventripple.jwt")).toBe(token);
  });
});
