import { expect, test } from "@playwright/test";
import {
  BACKEND_URL,
  createUniqueRunId,
  getAdminCredentials,
  loginThroughUi,
  mintRuntimeToken,
} from "./helpers";

const BILLING_URL = (process.env.E2E_BILLING_URL ?? "http://127.0.0.1:8091").replace(/\/+$/, "");

test("dashboard auth: register enforces USER role, login handles errors/expiry, logout clears session", async ({
  page,
  request,
}) => {
  const runId = createUniqueRunId();
  const newEmail = `e2e-reg-${runId}@example.com`;
  const newName = `E2E User ${runId}`;
  const password = "StrongPassword123!";

  // 1. Register via UI (ignore any role escalation attempt via API below).
  await page.goto("/register");
  await expect(page.getByRole("heading", { name: "Create account" })).toBeVisible();

  // Short password fails live checklist; Create account button stays hidden until valid.
  await page.locator("#register-name").fill(newName);
  await page.locator("#register-email").fill(newEmail);
  await page.locator("#register-password").fill("short1!");
  await expect(page.getByRole("button", { name: "Create account" })).toHaveCount(0);
  await expect(page.getByText("8 to 72 characters")).toBeVisible();

  // Valid registration reveals Create account and lands on Live feed as Member (USER).
  await page.locator("#register-password").fill(password);
  await expect(page.getByRole("button", { name: "Create account" })).toBeVisible();
  await page.getByRole("button", { name: "Create account" }).click();
  await expect(page.getByRole("region", { name: "Activity today" })).toBeVisible();
  await expect(page.getByText(newName)).toBeVisible();
  await expect(page.getByRole("link", { name: "Send a test" })).toHaveCount(0);

  // Role escalation attempt via API: sending role="ADMIN" still produces USER (403 on admin endpoint).
  const escEmail = `e2e-esc-${runId}@example.com`;
  const escRes = await request.post(`${BACKEND_URL}/api/auth/register`, {
    headers: { "Content-Type": "application/json" },
    data: {
      email: escEmail,
      displayName: "Escalation Attempt",
      password,
      role: "ADMIN",
    },
  });
  expect(escRes.status()).toBe(201);
  const escBody = (await escRes.json()) as {
    accessToken: string;
    user: { role: string };
  };
  expect(escBody.user.role).toBe("USER");
  const failedRes = await request.get(`${BACKEND_URL}/api/failed-events`, {
    headers: { Authorization: `Bearer ${escBody.accessToken}` },
  });
  expect(failedRes.status()).toBe(403);

  // Duplicate account returns 409 message.
  const dupRes = await request.post(`${BACKEND_URL}/api/auth/register`, {
    headers: { "Content-Type": "application/json" },
    data: {
      email: newEmail.toUpperCase(),
      displayName: "Duplicate",
      password,
    },
  });
  expect(dupRes.status()).toBe(409);

  // Logout clears session and shows login page.
  await page.getByRole("button", { name: "Sign out" }).click();
  await expect(page.getByRole("heading", { name: "Sign in" })).toBeVisible();

  // Wrong password and unknown user show the exact same error message.
  await page.locator("#login-email").fill(newEmail);
  await page.locator("#login-password").fill("WrongPassword1!");
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByRole("alert")).toContainText("Invalid email or password.");

  await page.locator("#login-email").fill(`nobody-${runId}@example.com`);
  await page.locator("#login-password").fill("WrongPassword1!");
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByRole("alert")).toContainText("Invalid email or password.");

  // Rate limit UI state (429 mocked so repeated E2E runs don't lock out 127.0.0.1; real 429 is verified by backend IT + curl check).
  await page.route("**/api/auth/login", (route) =>
    route.fulfill({
      status: 429,
      contentType: "application/json",
      headers: { "Retry-After": "60" },
      body: JSON.stringify({
        timestamp: new Date().toISOString(),
        status: 429,
        code: "RATE_LIMITED",
        message: "Too many attempts. Please try again later.",
        fieldErrors: [],
      }),
    }),
  );
  await page.locator("#login-email").fill(newEmail);
  await page.locator("#login-password").fill(password);
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByRole("alert")).toContainText("Too many attempts");
  await page.unroute("**/api/auth/login");

  // Expired session stored in sessionStorage returns to /login with notice.
  const expired = mintRuntimeToken("e2e-expired", ["USER"], -60);
  await page.evaluate((tok) => {
    window.sessionStorage.setItem("eventripple.jwt", tok);
  }, expired);
  await page.goto("/live");
  await expect(page.getByRole("heading", { name: "Sign in" })).toBeVisible();
  await expect(page.getByRole("status")).toContainText(/session has ended|expired/i);

  // Admin logs in through real UI and sees admin links.
  const admin = getAdminCredentials();
  await loginThroughUi(page, admin.email, admin.password, "Live feed");
  await expect(page.getByRole("link", { name: "Send a test" })).toBeVisible();
});

test("sample app auth API rejects unauthenticated access and missing CSRF", async ({ request }) => {
  const unauthRecords = await request.get(`${BILLING_URL}/api/records`);
  expect(unauthRecords.status()).toBe(401);

  const unauthOutbox = await request.get(`${BILLING_URL}/api/outbox`);
  expect(unauthOutbox.status()).toBe(401);

  const noCsrf = await request.post(`${BILLING_URL}/api/auth/login`, {
    headers: { "Content-Type": "application/json" },
    data: { email: "nobody@example.com", password: "Password123!" },
  });
  expect(noCsrf.status()).toBe(403);
});
