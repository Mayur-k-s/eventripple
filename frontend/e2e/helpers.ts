import { execFileSync } from "node:child_process";
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { expect, type APIRequestContext, type Page } from "@playwright/test";

export const EXPECTED_E2E_DB = "eventripple_e2e";
export const BACKEND_URL = (process.env.E2E_BACKEND_URL ?? "http://127.0.0.1:8081").replace(
  /\/+$/,
  "",
);

let cachedEnv: Map<string, string> | null = null;

function loadRepoEnvFile(): Map<string, string> {
  if (cachedEnv) {
    return cachedEnv;
  }
  const map = new Map<string, string>();
  const envPath = path.resolve(import.meta.dirname, "..", "..", ".env");
  if (fs.existsSync(envPath)) {
    const raw = fs.readFileSync(envPath, "utf8");
    for (const line of raw.split(/\r?\n/)) {
      const trimmed = line.trim();
      if (!trimmed || trimmed.startsWith("#")) {
        continue;
      }
      const eq = trimmed.indexOf("=");
      if (eq <= 0) {
        continue;
      }
      const key = trimmed.slice(0, eq).trim();
      const value = trimmed
        .slice(eq + 1)
        .trim()
        .replace(/^["']|["']$/g, "");
      map.set(key, value);
    }
  }
  cachedEnv = map;
  return map;
}

function getEnvValue(name: string): string {
  const fromProcess = process.env[name];
  if (fromProcess !== undefined && fromProcess !== "") {
    return fromProcess;
  }
  return loadRepoEnvFile().get(name) ?? "";
}

export function getE2eDbName(): string {
  const dbName = (process.env.E2E_DB_NAME ?? EXPECTED_E2E_DB).trim();
  if (dbName !== EXPECTED_E2E_DB) {
    throw new Error(
      `Refusing to run E2E tests against database '${dbName}'. Expected '${EXPECTED_E2E_DB}'.`,
    );
  }
  return dbName;
}

export function getJwtSecret(): string {
  const secret = getEnvValue("JWT_SECRET");
  if (!secret || Buffer.byteLength(secret, "utf8") < 32) {
    throw new Error("JWT_SECRET must be set (in env or repo .env) and at least 32 bytes long.");
  }
  return secret;
}

export function mintRuntimeToken(sub: string, roles: string[], ttlSeconds = 600): string {
  const secret = getJwtSecret();
  const now = Math.floor(Date.now() / 1000);
  const header = Buffer.from(JSON.stringify({ alg: "HS256", typ: "JWT" })).toString("base64url");
  const payload = Buffer.from(
    JSON.stringify({ sub, roles, iat: now, exp: now + ttlSeconds }),
  ).toString("base64url");
  const signingInput = `${header}.${payload}`;
  const signature = crypto
    .createHmac("sha256", secret)
    .update(signingInput)
    .digest("base64url");
  return `${signingInput}.${signature}`;
}

export function adminToken(): string {
  return mintRuntimeToken("e2e-admin", ["ADMIN"]);
}

export function userToken(): string {
  return mintRuntimeToken("e2e-viewer", ["USER"]);
}

export function queryE2eDb(sql: string): string {
  const dbName = getE2eDbName();
  const dbUser = getEnvValue("DB_USER");
  const dbPassword = getEnvValue("DB_PASSWORD");
  if (!dbUser || !dbPassword) {
    throw new Error("DB_USER and DB_PASSWORD must be available to verify the E2E database.");
  }
  const container = process.env.E2E_MYSQL_CONTAINER ?? "eventripple-mysql-1";
  return execFileSync(
    "docker",
    [
      "exec",
      "-i",
      "-e",
      `MYSQL_PWD=${dbPassword}`,
      container,
      "mysql",
      `-u${dbUser}`,
      "--batch",
      "--skip-column-names",
      dbName,
    ],
    {
      input: sql,
      encoding: "utf8",
      stdio: ["pipe", "pipe", "pipe"],
    },
  ).trim();
}

export function createUniqueRunId(): string {
  const ts = Date.now().toString(36);
  const rand = crypto.randomBytes(3).toString("hex");
  return `${ts}${rand}`;
}

function pad2(n: number): string {
  return String(n).padStart(2, "0");
}

export function localDateString(offsetDays: number, baseDate: Date = new Date()): string {
  const d = new Date(
    baseDate.getFullYear(),
    baseDate.getMonth(),
    baseDate.getDate() + offsetDays,
    12,
    0,
    0,
    0,
  );
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`;
}

export function localDayTimeIso(
  dateStr: string,
  hour = 12,
  minute = 0,
  second = 0,
): string {
  const [year, month, day] = dateStr.split("-").map(Number);
  const d = new Date(year, month - 1, day, hour, minute, second, 0);
  const offsetMin = -d.getTimezoneOffset();
  const sign = offsetMin >= 0 ? "+" : "-";
  const abs = Math.abs(offsetMin);
  const offH = pad2(Math.floor(abs / 60));
  const offM = pad2(abs % 60);
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}T${pad2(d.getHours())}:${pad2(d.getMinutes())}:${pad2(d.getSeconds())}${sign}${offH}:${offM}`;
}

export function getAdminCredentials(): { email: string; password: string } {
  const email = (
    process.env.E2E_ADMIN_EMAIL ??
    process.env.ADMIN_BOOTSTRAP_EMAIL ??
    "e2e-admin@example.com"
  ).trim();
  const password = (
    process.env.E2E_ADMIN_PASSWORD ??
    process.env.ADMIN_BOOTSTRAP_PASSWORD ??
    ""
  ).trim();
  if (!password) {
    throw new Error(
      "E2E_ADMIN_PASSWORD (or ADMIN_BOOTSTRAP_PASSWORD) must be set when running Playwright E2E tests.",
    );
  }
  return { email, password };
}

export const E2E_MEMBER_EMAIL = "e2e-member@example.com";
export const E2E_MEMBER_NAME = "E2E Member";
export function getMemberPassword(): string {
  return process.env.E2E_MEMBER_PASSWORD ?? "MemberPass123!";
}

export async function ensureMemberExists(request: APIRequestContext): Promise<void> {
  const count = queryE2eDb(
    `SELECT COUNT(*) FROM app_user WHERE email = '${E2E_MEMBER_EMAIL}';`,
  );
  if (Number(count) > 0) {
    return;
  }
  const res = await request.post(`${BACKEND_URL}/api/auth/register`, {
    headers: { "Content-Type": "application/json" },
    data: {
      email: E2E_MEMBER_EMAIL,
      displayName: E2E_MEMBER_NAME,
      password: getMemberPassword(),
    },
  });
  expect(
    [201, 409],
    `ensureMemberExists failed: ${res.status()} ${await res.text()}`,
  ).toContain(res.status());
}

export async function loginThroughUi(
  page: Page,
  email: string,
  password: string,
  expectedHeading = "Live feed",
): Promise<void> {
  await expect(page.getByRole("heading", { name: "Sign in" })).toBeVisible();
  await page.locator("#login-email").fill(email);
  await page.locator("#login-password").fill(password);
  await page.getByRole("button", { name: "Sign in" }).click();
  if (expectedHeading === "Live feed") {
    await expect(page.getByRole("region", { name: "Activity today" })).toBeVisible();
  } else {
    await expect(page.getByRole("heading", { name: expectedHeading })).toBeVisible();
  }
}

export async function signInAsAdminUi(
  page: Page,
  expectedHeading = "Live feed",
  navigate = true,
): Promise<void> {
  const { email, password } = getAdminCredentials();
  if (navigate) {
    await page.goto("/login");
  }
  await loginThroughUi(page, email, password, expectedHeading);
}

export async function signInAsMemberUi(
  page: Page,
  request: APIRequestContext,
  expectedHeading = "Live feed",
  navigate = true,
): Promise<void> {
  await ensureMemberExists(request);
  if (navigate) {
    await page.goto("/login");
  }
  await loginThroughUi(page, E2E_MEMBER_EMAIL, getMemberPassword(), expectedHeading);
}

export async function signInSampleAppUi(
  page: Page,
  appUrl: string,
  displayName: string,
  email: string,
  password: string,
): Promise<void> {
  await page.goto(appUrl);
  // If already signed in as this user, skip auth form.
  const formVisible = await page.locator("#workspace").isVisible();
  if (formVisible) {
    return;
  }
  await expect(page.locator("#auth-section")).toBeVisible();
  await page.locator("#auth-email").fill(email);
  await page.locator("#auth-password").fill(password);
  await page.getByRole("button", { name: "Sign in", exact: true }).click();

  // If account doesn't exist yet on a fresh E2E DB, switch to Create account and register once.
  const outcome = await Promise.race([
    page.locator("#workspace").waitFor({ state: "visible", timeout: 5000 }).then(() => "ok"),
    page.locator("#error").waitFor({ state: "visible", timeout: 5000 }).then(() => "err"),
  ]);
  if (outcome === "err") {
    await page.locator("#auth-switch").click();
    await expect(page.locator("#auth-name-field")).toBeVisible();
    await page.locator("#auth-name").fill(displayName);
    await page.locator("#auth-email").fill(email);
    await page.locator("#auth-password").fill(password);
    await page.locator("#auth-submit").click();
    await expect(page.locator("#workspace")).toBeVisible();
  }
}

export async function createTemplate(
  request: APIRequestContext,
  token: string,
  payload: {
    eventType: string;
    template: string;
    icon: string;
    notable: boolean;
  },
): Promise<{ id: number; version: number }> {
  const res = await request.post(`${BACKEND_URL}/api/feed-templates`, {
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
    },
    data: payload,
  });
  expect(res.status(), `POST /api/feed-templates failed: ${await res.text()}`).toBe(201);
  return (await res.json()) as { id: number; version: number };
}

export async function sendTestEvent(
  request: APIRequestContext,
  token: string,
  payload: {
    id?: string;
    source: string;
    type: string;
    occurredAt: string;
    actor?: string | null;
    actorId?: string | null;
    subject: string;
    data?: Record<string, unknown> | null;
  },
): Promise<{ eventId: number; status: string }> {
  const res = await request.post(`${BACKEND_URL}/api/events/test`, {
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
    },
    data: payload,
  });
  expect(res.status(), `POST /api/events/test failed: ${await res.text()}`).toBe(202);
  return (await res.json()) as { eventId: number; status: string };
}
