import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from "react";
import { ApiError, NetworkError, apiClient } from "../api/client";
import {
  clearStoredToken,
  loadStoredToken,
  parseAndValidateToken,
  storeToken,
  type SessionInfo,
} from "./token";

interface AuthContextValue {
  session: SessionInfo | null;
  isAdmin: boolean;
  authNotice: string | null;
  signIn: (rawToken: string) => Promise<string | null>;
  signOut: (notice?: string) => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

function readInitialSession(): { session: SessionInfo | null; notice: string | null } {
  const stored = loadStoredToken();
  if (!stored) {
    return { session: null, notice: null };
  }
  const result = parseAndValidateToken(stored);
  if (!result.ok) {
    clearStoredToken();
    return { session: null, notice: result.message };
  }
  return { session: result.session, notice: null };
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const initial = useMemo(() => readInitialSession(), []);
  const [session, setSession] = useState<SessionInfo | null>(initial.session);
  const [authNotice, setAuthNotice] = useState<string | null>(initial.notice);

  const signOut = useCallback((notice?: string) => {
    clearStoredToken();
    setSession(null);
    setAuthNotice(notice ?? null);
  }, []);

  const signIn = useCallback(async (rawToken: string): Promise<string | null> => {
    const parsed = parseAndValidateToken(rawToken);
    if (!parsed.ok) {
      return parsed.message;
    }

    try {
      await apiClient.getFeed(parsed.session.token, { limit: 1 });
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        return "This token was rejected. Check that it matches the running server.";
      }
      if (err instanceof NetworkError) {
        return "Can't reach the server right now. Check that the backend is running and try again.";
      }
      if (err instanceof ApiError) {
        return err.message || "Couldn't verify this token.";
      }
      return "Couldn't verify this token.";
    }

    storeToken(parsed.session.token);
    setAuthNotice(null);
    setSession(parsed.session);
    return null;
  }, []);

  useEffect(() => {
    if (!session) {
      return;
    }
    const remainingMs = session.expiresAtMs - Date.now();
    if (remainingMs <= 0) {
      signOut("Your token has expired. Paste a new token to continue.");
      return;
    }
    // Cap timeout delay to 32-bit signed max so long-lived tokens don't fire immediately.
    const delayMs = Math.min(remainingMs, 2_147_483_647);
    const timer = window.setTimeout(() => {
      if (session.expiresAtMs <= Date.now()) {
        signOut("Your token has expired. Paste a new token to continue.");
      }
    }, delayMs);
    return () => window.clearTimeout(timer);
  }, [session, signOut]);

  const value = useMemo<AuthContextValue>(
    () => ({
      session,
      isAdmin: session?.appRole === "ADMIN",
      authNotice,
      signIn,
      signOut,
    }),
    [session, authNotice, signIn, signOut],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error("useAuth must be used inside AuthProvider");
  }
  return ctx;
}
