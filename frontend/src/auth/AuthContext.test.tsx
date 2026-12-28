import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError, NetworkError, apiClient } from "../api/client";
import { futureExp, makeFakeJwt } from "../test/jwtHelper";
import { AuthProvider, useAuth } from "./AuthContext";

function AuthProbe() {
  const { session, isAdmin, authNotice, signIn, signOut } = useAuth();
  return (
    <div>
      <span data-testid="subject">{session?.subject ?? "none"}</span>
      <span data-testid="role">{isAdmin ? "ADMIN" : "MEMBER"}</span>
      <span data-testid="notice">{authNotice ?? ""}</span>
      <button type="button" onClick={() => void signIn(makeFakeJwt({ sub: "new", roles: ["USER"], exp: futureExp() }))}>
        Sign in valid
      </button>
      <button type="button" onClick={() => void signIn("not-a-jwt")}>
        Sign in bad
      </button>
      <button type="button" onClick={() => signOut("Signed out by test")}>
        Sign out
      </button>
    </div>
  );
}

describe("AuthContext", () => {
  afterEach(() => {
    vi.useRealTimers();
    window.sessionStorage.clear();
  });

  it("clears expired stored token and surfaces notice on mount", () => {
    const expired = makeFakeJwt({ sub: "old", roles: ["USER"], exp: Math.floor(Date.now() / 1000) - 60 });
    window.sessionStorage.setItem("eventripple.jwt", expired);
    render(
      <AuthProvider>
        <AuthProbe />
      </AuthProvider>,
    );
    expect(screen.getByTestId("subject")).toHaveTextContent("none");
    expect(screen.getByTestId("notice")).toHaveTextContent(/expired/i);
    expect(window.sessionStorage.getItem("eventripple.jwt")).toBeNull();
  });

  it("signs in, exposes session, and signs out with notice", async () => {
    vi.spyOn(apiClient, "getFeed").mockResolvedValue({ items: [], nextCursor: null, watermark: 0 });
    const user = userEvent.setup();
    render(
      <AuthProvider>
        <AuthProbe />
      </AuthProvider>,
    );
    await user.click(screen.getByRole("button", { name: "Sign in valid" }));
    expect(await screen.findByTestId("subject")).toHaveTextContent("new");
    expect(screen.getByTestId("role")).toHaveTextContent("MEMBER");
    await user.click(screen.getByRole("button", { name: "Sign out" }));
    expect(screen.getByTestId("subject")).toHaveTextContent("none");
    expect(screen.getByTestId("notice")).toHaveTextContent("Signed out by test");
  });

  it("maps 401, NetworkError, ApiError(500), and unknown errors during signIn", async () => {
    let signInFn: ((tok: string) => Promise<string | null>) | null = null;
    function Capture() {
      const { signIn } = useAuth();
      signInFn = signIn;
      return null;
    }
    render(
      <AuthProvider>
        <Capture />
      </AuthProvider>,
    );
    const tok = makeFakeJwt({ sub: "u", roles: ["USER"], exp: futureExp() });

    vi.spyOn(apiClient, "getFeed").mockRejectedValueOnce(new ApiError(401, "UNAUTHORIZED", "Bad"));
    expect(await signInFn!(tok)).toMatch(/rejected/i);

    vi.spyOn(apiClient, "getFeed").mockRejectedValueOnce(new NetworkError());
    expect(await signInFn!(tok)).toMatch(/Can't reach the server/i);

    vi.spyOn(apiClient, "getFeed").mockRejectedValueOnce(new ApiError(500, "INTERNAL", "Boom"));
    expect(await signInFn!(tok)).toBe("Boom");

    vi.spyOn(apiClient, "getFeed").mockRejectedValueOnce(new Error("weird"));
    expect(await signInFn!(tok)).toMatch(/Couldn't verify/i);
  });

  it("automatically signs out when the active token reaches expiry", async () => {
    vi.useFakeTimers();
    const soonExp = Math.floor(Date.now() / 1000) + 5;
    window.sessionStorage.setItem(
      "eventripple.jwt",
      makeFakeJwt({ sub: "soon", roles: ["ADMIN"], exp: soonExp }),
    );
    render(
      <AuthProvider>
        <AuthProbe />
      </AuthProvider>,
    );
    expect(screen.getByTestId("subject")).toHaveTextContent("soon");
    await act(async () => {
      vi.advanceTimersByTime(6_000);
    });
    expect(screen.getByTestId("subject")).toHaveTextContent("none");
    expect(screen.getByTestId("notice")).toHaveTextContent(/expired/i);
  });

  it("loads a valid stored session and surfaces error when useAuth is used outside AuthProvider", async () => {
    const valid = makeFakeJwt({ sub: "saved-admin", roles: ["ADMIN"], exp: futureExp() });
    window.sessionStorage.setItem("eventripple.jwt", valid);
    render(
      <AuthProvider>
        <AuthProbe />
      </AuthProvider>,
    );
    await waitFor(() => expect(screen.getByTestId("subject")).toHaveTextContent("saved-admin"));
    expect(screen.getByTestId("role")).toHaveTextContent("ADMIN");

    const spy = vi.spyOn(console, "error").mockImplementation(() => {});
    expect(() => render(<AuthProbe />)).toThrow("useAuth must be used inside AuthProvider");
    spy.mockRestore();
  });
});
