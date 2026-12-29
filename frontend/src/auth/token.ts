const STORAGE_KEY = "eventripple.jwt";

export type AppRole = "ADMIN" | "USER";

export interface SessionInfo {
  token: string;
  subject: string;
  displayName?: string;
  email?: string;
  roles: string[];
  appRole: AppRole;
  expiresAtMs: number;
}

export type TokenValidationResult =
  | { ok: true; session: SessionInfo }
  | { ok: false; message: string };

function decodeBase64Url(segment: string): string {
  const padded = segment.replaceAll("-", "+").replaceAll("_", "/");
  const remainder = padded.length % 4;
  const base64 = remainder === 0 ? padded : padded + "=".repeat(4 - remainder);
  const binary = atob(base64);
  const bytes = Uint8Array.from(binary, (c) => c.charCodeAt(0));
  return new TextDecoder("utf-8").decode(bytes);
}

function normalizeRoles(payload: Record<string, unknown>): string[] {
  const collected: string[] = [];
  if (Array.isArray(payload.roles)) {
    for (const value of payload.roles) {
      if (typeof value === "string" && value.trim() !== "") {
        collected.push(value.trim().toUpperCase().replace(/^ROLE_/, ""));
      }
    }
  }
  if (typeof payload.role === "string" && payload.role.trim() !== "") {
    collected.push(payload.role.trim().toUpperCase().replace(/^ROLE_/, ""));
  }
  return Array.from(new Set(collected));
}

export function parseAndValidateToken(rawToken: string, nowMs = Date.now()): TokenValidationResult {
  const token = rawToken.trim();
  if (!token) {
    return { ok: false, message: "Paste a token to continue." };
  }

  const parts = token.split(".");
  if (parts.length !== 3 || parts.some((part) => part.length === 0)) {
    return { ok: false, message: "That doesn't look like a valid token." };
  }

  let payload: Record<string, unknown>;
  try {
    const parsed: unknown = JSON.parse(decodeBase64Url(parts[1]));
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      return { ok: false, message: "That doesn't look like a valid token." };
    }
    payload = parsed as Record<string, unknown>;
  } catch {
    return { ok: false, message: "That doesn't look like a valid token." };
  }

  if (typeof payload.exp !== "number" || !Number.isFinite(payload.exp)) {
    return { ok: false, message: "This token is missing an expiry time." };
  }

  const expiresAtMs = payload.exp * 1000;
  if (expiresAtMs <= nowMs) {
    return { ok: false, message: "This token has expired. Mint a fresh one and try again." };
  }

  const roles = normalizeRoles(payload);
  const isAdmin = roles.includes("ADMIN");
  const isUser = roles.includes("USER");
  if (!isAdmin && !isUser) {
    return { ok: false, message: "Use an admin or member token to sign in." };
  }

  const subject = typeof payload.sub === "string" && payload.sub.trim() !== "" ? payload.sub.trim() : "user";
  const displayName =
    typeof payload.name === "string" && payload.name.trim() !== "" ? payload.name.trim() : undefined;
  const email =
    typeof payload.email === "string" && payload.email.trim() !== "" ? payload.email.trim() : undefined;

  return {
    ok: true,
    session: {
      token,
      subject,
      displayName,
      email,
      roles,
      appRole: isAdmin ? "ADMIN" : "USER",
      expiresAtMs,
    },
  };
}

export function loadStoredToken(): string | null {
  try {
    return window.sessionStorage.getItem(STORAGE_KEY);
  } catch {
    return null;
  }
}

export function storeToken(token: string): void {
  window.sessionStorage.setItem(STORAGE_KEY, token);
}

export function clearStoredToken(): void {
  try {
    window.sessionStorage.removeItem(STORAGE_KEY);
  } catch {
    // Ignore storage unavailability.
  }
}
