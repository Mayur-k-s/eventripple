import { render, screen } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import { describe, expect, it, vi } from "vitest";
import { NetworkError, apiClient } from "../api/client";
import { AuthProvider } from "../auth/AuthContext";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { AnalyticsStrip } from "./AnalyticsStrip";

function renderStrip() {
  window.sessionStorage.setItem(
    "eventripple.jwt",
    makeFakeJwt({ sub: "tester", roles: ["USER"], exp: futureExp() }),
  );
  return render(
    <MemoryRouter>
      <AuthProvider>
        <AnalyticsStrip />
      </AuthProvider>
    </MemoryRouter>,
  );
}

describe("AnalyticsStrip", () => {
  it("renders loading, source-coded bars, and accessible counts", async () => {
    vi.spyOn(apiClient, "getFeedAnalytics").mockResolvedValueOnce({
      hours: 24,
      from: "2026-12-27T11:00:00.000Z",
      to: "2026-12-28T11:00:00.000Z",
      total: 6,
      buckets: [
        { hour: "2026-12-28T10:00:00.000Z", source: "billing", count: 2 },
        { hour: "2026-12-28T10:00:00.000Z", source: "crm", count: 1 },
        { hour: "2026-12-28T09:00:00.000Z", source: "support", count: 2 },
        { hour: "2026-12-28T09:00:00.000Z", source: "custom", count: 1 },
      ],
    });

    renderStrip();
    expect(screen.getByText("Loading activity summary...")).toBeInTheDocument();
    expect(await screen.findByText("6 events")).toBeInTheDocument();
    expect(screen.getByText("billing")).toBeInTheDocument();
    expect(screen.getByText("crm")).toBeInTheDocument();
    expect(screen.getByText("support")).toBeInTheDocument();
    expect(screen.getByText("custom")).toBeInTheDocument();
  });

  it("handles empty window and failed summary fetch without blocking", async () => {
    vi.spyOn(apiClient, "getFeedAnalytics").mockResolvedValueOnce({
      hours: 24,
      from: "2026-12-27T11:00:00.000Z",
      to: "2026-12-28T11:00:00.000Z",
      total: 0,
      buckets: [],
    });
    const { unmount } = renderStrip();
    expect(await screen.findByText("No events recorded in the last 24 hours.")).toBeInTheDocument();
    unmount();

    vi.spyOn(apiClient, "getFeedAnalytics").mockRejectedValueOnce(new NetworkError());
    renderStrip();
    expect(await screen.findByText("Activity summary is unavailable right now.")).toBeInTheDocument();
  });
});
