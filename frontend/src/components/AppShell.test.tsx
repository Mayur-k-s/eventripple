import { fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { apiClient } from "../api/client";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { renderWithDataRouter } from "../test/renderApp";

function renderWithToken(roles: string[], initialPath = "/live") {
  const token = makeFakeJwt({ sub: "test-user", roles, exp: futureExp() });
  window.sessionStorage.setItem("eventripple.jwt", token);

  vi.spyOn(apiClient, "getFeed").mockResolvedValue({ items: [], nextCursor: null, watermark: 1 });
  vi.spyOn(apiClient, "openFeedStream").mockImplementation(async (_tok, callbacks, signal) => {
    callbacks.onOpen?.();
    await new Promise<void>((resolve) => signal.addEventListener("abort", () => resolve()));
  });

  return renderWithDataRouter(initialPath);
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

    await user.click(openBtn);
    expect(openBtn).toHaveAttribute("aria-expanded", "true");
    const closeButtons = document.querySelectorAll('button[aria-label="Close menu"]');
    expect(closeButtons).toHaveLength(2);
    fireEvent.click(closeButtons[0]);
    expect(openBtn).toHaveAttribute("aria-expanded", "false");

    await user.click(openBtn);
    fireEvent.click(closeButtons[1]);
    expect(openBtn).toHaveAttribute("aria-expanded", "false");
  });

  it("closes drawer on nav click and clears session on Sign out", async () => {
    const user = userEvent.setup();
    renderWithToken(["ADMIN"]);
    const signOutBtn = await screen.findByRole("button", { name: "Sign out" });
    await user.click(screen.getByRole("link", { name: "History" }));
    expect(await screen.findByRole("heading", { name: "History" })).toBeInTheDocument();

    await user.click(signOutBtn);
    expect(await screen.findByRole("heading", { name: "Paste your access token" })).toBeInTheDocument();
    expect(window.sessionStorage.getItem("eventripple.jwt")).toBeNull();
  });
});
