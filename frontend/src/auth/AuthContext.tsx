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
import type { LoginRequest, RegisterRequest } from "../api/types";
import {
  clearStoredToken,
  loadStoredToken,
  parseAndValidateToken,
  storeToken,
  type SessionInfo,
} from "./token";

export interface AuthActionError {
  message: string;
  fieldErrors: Record<string, string>;
}

interface AuthContextValue {
  session: SessionInfo | null;
  isAdmin: boolean;
  authNotice: string | null;
  login: (payload: LoginRequest) => Promise<AuthActionError | null>;
  register: (payload: RegisterRequest) => Promise<AuthActionError | null>;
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
    return { session: null, notice: "Your session has expired. Sign in again to continue." };
  }
  return { session: result.session, notice: null };
}

function mapAuthError(err: unknown, fallback: string): AuthActionError {
  if (err instanceof NetworkError) {
    return {
      message: "Can't reach the server right now. Check that the backend is running and try again.",
      fieldErrors: {},
    };
  }
  if (err instanceof ApiError) {
    const fieldErrors: Record<string, string> = {};
    for (const fe of err.fieldErrors) {
      if (fe.field && !fieldErrors[fe.field]) {
        fieldErrors[fe.field] = fe.message;
      }
    }
    return {
      message: err.message || fallback,
      fieldErrors,
    };
  }
  return { message: fallback, fieldErrors: {} };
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

  const acceptToken = useCallback((accessToken: string): AuthActionError | null => {
    const parsed = parseAndValidateToken(accessToken);
    if (!parsed.ok) {
      return { message: parsed.message, fieldErrors: {} };
    }
    storeToken(parsed.session.token);
    setAuthNotice(null);
    setSession(parsed.session);
    return null;
  }, []);

  const login = useCallback(
    async (payload: LoginRequest): Promise<AuthActionError | null> => {
      try {
        const res = await apiClient.login(payload);
        return acceptToken(res.accessToken);
      } catch (err) {
        return mapAuthError(err, "Couldn't sign in right now.");
      }
    },
    [acceptToken],
  );

  const register = useCallback(
    async (payload: RegisterRequest): Promise<AuthActionError | null> => {
      try {
        const res = await apiClient.register(payload);
        return acceptToken(res.accessToken);
      } catch (err) {
        return mapAuthError(err, "Couldn't create your account right now.");
      }
    },
    [acceptToken],
  );

  useEffect(() => {
    if (!session) {
      return;
    }
    const remainingMs = session.expiresAtMs - Date.now();
    if (remainingMs <= 0) {
      signOut("Your session has expired. Sign in again to continue.");
      return;
    }
    const delayMs = Math.min(remainingMs, 2_147_483_647);
    const timer = window.setTimeout(() => {
      if (session.expiresAtMs <= Date.now()) {
        signOut("Your session has expired. Sign in again to continue.");
      }
    }, delayMs);
    return () => window.clearTimeout(timer);
  }, [session, signOut]);

  const value = useMemo<AuthContextValue>(
    () => ({
      session,
      isAdmin: session?.appRole === "ADMIN",
      authNotice,
      login,
      register,
      signOut,
    }),
    [session, authNotice, login, register, signOut],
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
