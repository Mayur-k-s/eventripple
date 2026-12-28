import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { describe, expect, it, vi } from "vitest";
import { App } from "../App";
import { AuthProvider } from "../auth/AuthContext";
import { apiClient } from "../api/client";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";

function renderWithToken(roles: string[], initialPath = "/live") {
  const token = makeFakeJwt({ sub: "test-user", roles, exp: futureExp() });
  window.sessionStorage.setItem("eventripple.jwt", token);

  vi.spyOn(apiClient, "getFeed").mockResolvedValue({ items: [], nextCursor: null, watermark: 1 });
  vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_tok, callbacks, signal) => {
    callbacks.onOpen?.();
    await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
  });

  return render(
    <MemoryRouter initialEntries={[initialPath]}>
      <AuthProvider>
        <App />
      </AuthProvider>
    </MemoryRouter>,
  );
}

describe("AppShell role-aware navigation", () => {
  it("shows all 6 links for an ADMIN token", async () => {
    renderWithToken(["ADMIN"]);
    const nav = await screen.findByRole("navigation", { name: "Main" });

    expect(within(nav).getByRole("link", { name: "Live feed" })).toBeInTheDocument();
    expect(within(nav).getByRole("link", { name: "History" })).toBeInTheDocument();
    expect(within(nav).getByRole("link", { name: "Rule editor" })).toBeInTheDocument();
    expect(within(nav).getByRole("link", { name: "Emit test event" })).toBeInTheDocument();
    expect(within(nav).getByRole("link", { name: "Failed events" })).toBeInTheDocument();
    expect(within(nav).getByRole("link", { name: "Slack deliveries" })).toBeInTheDocument();
  });

  it("hides admin-only links for a USER token", async () => {
    renderWithToken(["USER"]);
    const nav = await screen.findByRole("navigation", { name: "Main" });

    expect(within(nav).getByRole("link", { name: "Live feed" })).toBeInTheDocument();
    expect(within(nav).getByRole("link", { name: "History" })).toBeInTheDocument();
    expect(within(nav).getByRole("link", { name: "Rule editor" })).toBeInTheDocument();
    expect(within(nav).queryByRole("link", { name: "Emit test event" })).not.toBeInTheDocument();
    expect(within(nav).queryByRole("link", { name: "Failed events" })).not.toBeInTheDocument();
    expect(within(nav).queryByRole("link", { name: "Slack deliveries" })).not.toBeInTheDocument();
  });

  it("blocks member from admin-only routes with no-permission panel", async () => {
    renderWithToken(["USER"], "/failed");
    expect(await screen.findByRole("status")).toHaveTextContent("Only admins can view this page.");
  });

  it("opens and closes the mobile menu drawer with button and Escape", async () => {
    const user = userEvent.setup();
    renderWithToken(["ADMIN"]);

    // Top bar uses display: none above 1023px, so query hidden: true in default jsdom styles.
    const openBtn = await screen.findByRole("button", { name: "Open menu", hidden: true });
    expect(openBtn).toHaveAttribute("aria-expanded", "false");

    await user.click(openBtn);
    expect(openBtn).toHaveAttribute("aria-expanded", "true");

    await user.keyboard("{Escape}");
    expect(openBtn).toHaveAttribute("aria-expanded", "false");
  });
});
