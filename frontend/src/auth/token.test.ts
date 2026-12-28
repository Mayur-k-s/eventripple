import { describe, expect, it } from "vitest";
import { parseAndValidateToken } from "./token";
import { futureExp, makeFakeJwt, pastExp } from "../test/jwtHelper";

describe("parseAndValidateToken", () => {
  it("rejects empty and blank tokens", () => {
    expect(parseAndValidateToken("")).toEqual({
      ok: false,
      message: "Paste a token to continue.",
    });
    expect(parseAndValidateToken("   ")).toEqual({
      ok: false,
      message: "Paste a token to continue.",
    });
  });

  it("rejects malformed tokens", () => {
    expect(parseAndValidateToken("not-a-jwt").ok).toBe(false);
    expect(parseAndValidateToken("a.b").ok).toBe(false);
    expect(parseAndValidateToken("a.!!!.c").ok).toBe(false);
    expect(parseAndValidateToken(`a.${btoa("[]")}.c`).ok).toBe(false);
  });

  it("rejects tokens missing exp claim", () => {
    const token = makeFakeJwt({ sub: "admin-user", roles: ["ADMIN"] });
    expect(parseAndValidateToken(token)).toEqual({
      ok: false,
      message: "This token is missing an expiry time.",
    });
  });

  it("rejects expired tokens", () => {
    const token = makeFakeJwt({ sub: "admin-user", roles: ["ADMIN"], exp: pastExp() });
    expect(parseAndValidateToken(token)).toEqual({
      ok: false,
      message: "This token has expired. Mint a fresh one and try again.",
    });
  });

  it("rejects SERVICE-only tokens with exact message", () => {
    const token = makeFakeJwt({ sub: "billing", roles: ["SERVICE"], exp: futureExp() });
    expect(parseAndValidateToken(token)).toEqual({
      ok: false,
      message: "Use an admin or member token to sign in.",
    });
  });

  it("rejects tokens with no recognized roles", () => {
    const token = makeFakeJwt({ sub: "someone", roles: [], exp: futureExp() });
    expect(parseAndValidateToken(token)).toEqual({
      ok: false,
      message: "Use an admin or member token to sign in.",
    });
  });

  it("accepts ADMIN token and normalizes ROLE_ prefix", () => {
    const token = makeFakeJwt({ sub: "admin-user", roles: ["ROLE_ADMIN"], exp: futureExp() });
    const result = parseAndValidateToken(token);
    expect(result.ok).toBe(true);
    if (result.ok) {
      expect(result.session.appRole).toBe("ADMIN");
      expect(result.session.subject).toBe("admin-user");
    }
  });

  it("accepts USER token and singular role claim", () => {
    const token = makeFakeJwt({ sub: "viewer-user", role: "user", exp: futureExp() });
    const result = parseAndValidateToken(token);
    expect(result.ok).toBe(true);
    if (result.ok) {
      expect(result.session.appRole).toBe("USER");
      expect(result.session.subject).toBe("viewer-user");
    }
  });
});
