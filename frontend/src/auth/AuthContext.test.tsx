import { act, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { apiClient } from "../api/client";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { AuthProvider, useAuth } from "./AuthContext";

function Harness() {
  const { session, isAdmin, authNotice, login, register, signOut } = useAuth();
  return (
    <div>
      <div data-testid="subject">{session?.displayName ?? session?.subject ?? "none"}</div>
      <div data-testid="admin">{String(isAdmin)}</div>
      <div data-testid="notice">{authNotice ?? ""}</div>
      <button
        type="button"
        onClick={() => void login({ email: "asha@example.com", password: "password123" })}
      >
        login
      </button>
      <button
        type="button"
        onClick={() =>
          void register({
            email: "new@example.com",
            displayName: "New User",
            password: "password123",
          })
        }
      >
        register
      </button>
      <button type="button" onClick={() => signOut("bye")}>
        logout
      </button>
    </div>
  );
}

afterEach(() => {
  vi.useRealTimers();
});

describe("AuthContext", () => {
  it("logs in, registers, and signs out cleanly", async () => {
    const adminJwt = makeFakeJwt({
      sub: "admin@example.com",
      name: "Root Admin",
      roles: ["ADMIN"],
      exp: futureExp(3600),
    });
    const userJwt = makeFakeJwt({
      sub: "new@example.com",
      name: "New User",
      roles: ["USER"],
      exp: futureExp(3600),
    });

    vi.spyOn(apiClient, "login").mockResolvedValueOnce({
      accessToken: adminJwt,
      expiresAt: new Date(futureExp(3600) * 1000).toISOString(),
      user: { id: 1, email: "admin@example.com", displayName: "Root Admin", role: "ADMIN" },
    });
    vi.spyOn(apiClient, "register").mockResolvedValueOnce({
      accessToken: userJwt,
      expiresAt: new Date(futureExp(3600) * 1000).toISOString(),
      user: { id: 2, email: "new@example.com", displayName: "New User", role: "USER" },
    });

    const user = userEvent.setup();
    render(
      <AuthProvider>
        <Harness />
      </AuthProvider>,
    );

    expect(screen.getByTestId("subject")).toHaveTextContent("none");
    await user.click(screen.getByRole("button", { name: "login" }));
    expect(await screen.findByTestId("subject")).toHaveTextContent("Root Admin");
    expect(screen.getByTestId("admin")).toHaveTextContent("true");

    await user.click(screen.getByRole("button", { name: "logout" }));
    expect(screen.getByTestId("subject")).toHaveTextContent("none");
    expect(screen.getByTestId("notice")).toHaveTextContent("bye");

    await user.click(screen.getByRole("button", { name: "register" }));
    expect(await screen.findByTestId("subject")).toHaveTextContent("New User");
    expect(screen.getByTestId("admin")).toHaveTextContent("false");
  });

  it("auto signs out when token expires", async () => {
    vi.useFakeTimers();
    const nowSec = Math.floor(Date.now() / 1000);
    window.sessionStorage.setItem(
      "eventripple.jwt",
      makeFakeJwt({ sub: "expiring@example.com", roles: ["USER"], exp: nowSec + 5 }),
    );

    render(
      <AuthProvider>
        <Harness />
      </AuthProvider>,
    );
    expect(screen.getByTestId("subject")).toHaveTextContent("expiring@example.com");

    await act(async () => {
      await vi.advanceTimersByTimeAsync(6000);
    });
    expect(screen.getByTestId("subject")).toHaveTextContent("none");
    expect(screen.getByTestId("notice")).toHaveTextContent("Your session has expired.");
  });

  it("handles malformed server tokens, non-ApiError rejections, and invalid useAuth", async () => {
    vi.spyOn(apiClient, "login")
      .mockResolvedValueOnce({
        accessToken: "not-a-jwt",
        expiresAt: new Date(futureExp(3600) * 1000).toISOString(),
        user: { id: 1, email: "a@example.com", displayName: "A", role: "USER" },
      })
      .mockRejectedValueOnce(new Error("boom"));
    vi.spyOn(apiClient, "register").mockRejectedValueOnce(new Error("boom"));

    const user = userEvent.setup();
    render(
      <AuthProvider>
        <Harness />
      </AuthProvider>,
    );
    await user.click(screen.getByRole("button", { name: "login" }));
    expect(screen.getByTestId("subject")).toHaveTextContent("none");
    await user.click(screen.getByRole("button", { name: "login" }));
    expect(screen.getByTestId("subject")).toHaveTextContent("none");
    await user.click(screen.getByRole("button", { name: "register" }));
    expect(screen.getByTestId("subject")).toHaveTextContent("none");

    expect(() => render(<Harness />)).toThrow("useAuth must be used inside AuthProvider");
  });
});
