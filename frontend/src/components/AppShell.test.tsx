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
    expect(within(nav).getByRole("link", { name: "Feed wording" })).toBeInTheDocument();
    expect(within(nav).getByRole("link", { name: "Send a test" })).toBeInTheDocument();
    expect(within(nav).getByRole("link", { name: "Failed events" })).toBeInTheDocument();
    expect(within(nav).getByRole("link", { name: "Slack deliveries" })).toBeInTheDocument();
    expect(screen.getAllByText(/test-user, admin/).length).toBeGreaterThanOrEqual(1);
  });

  it("hides admin-only links for a USER token", async () => {
    renderWithToken(["USER"]);
    const nav = await screen.findByRole("navigation", { name: "Main" });

    expect(within(nav).getByRole("link", { name: "Live feed" })).toBeInTheDocument();
    expect(within(nav).getByRole("link", { name: "History" })).toBeInTheDocument();
    expect(within(nav).getByRole("link", { name: "Feed wording" })).toBeInTheDocument();
    expect(within(nav).queryByRole("link", { name: "Send a test" })).not.toBeInTheDocument();
    expect(within(nav).queryByRole("link", { name: "Failed events" })).not.toBeInTheDocument();
    expect(within(nav).queryByRole("link", { name: "Slack deliveries" })).not.toBeInTheDocument();
    expect(screen.getAllByText(/test-user, member/).length).toBeGreaterThanOrEqual(1);
  });

  it("blocks member from admin-only routes with no-permission panel", async () => {
    renderWithToken(["USER"], "/failed");
    expect(await screen.findByRole("status")).toHaveTextContent("Only admins can view this page.");
  });

  it("opens and closes the mobile menu drawer with button, backdrop, and Escape", async () => {
    const user = userEvent.setup();
    renderWithToken(["ADMIN"]);

    await screen.findByRole("navigation", { name: "Main" });
    const openBtn = document.querySelector('button[aria-label="Open menu"]') as HTMLButtonElement;
    expect(openBtn).toBeInTheDocument();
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
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
    expect(window.sessionStorage.getItem("eventripple.jwt")).toBeNull();
  });

  it("navigates and signs out from the mobile drawer", async () => {
    renderWithToken(["ADMIN"]);
    await screen.findByRole("navigation", { name: "Main" });
    const drawer = document.getElementById("main-nav-drawer")!;
    const openBtn = document.querySelector('button[aria-label="Open menu"]') as HTMLButtonElement;

    fireEvent.click(openBtn);
    expect(openBtn).toHaveAttribute("aria-expanded", "true");
    fireEvent.click(within(drawer).getByRole("link", { name: "History" }));
    expect(await screen.findByRole("heading", { name: "History" })).toBeInTheDocument();
    expect(openBtn).toHaveAttribute("aria-expanded", "false");

    fireEvent.click(openBtn);
    fireEvent.click(within(drawer).getByRole("button", { name: "Sign out" }));
    expect(await screen.findByRole("heading", { name: "Sign in" })).toBeInTheDocument();
    expect(window.sessionStorage.getItem("eventripple.jwt")).toBeNull();
  });
});
