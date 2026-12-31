import { describe, expect, it } from "vitest";
import { evaluatePassword, isPasswordValid, isValidEmailFormat } from "./password";

describe("password helpers", () => {
  it("checks length (8–72 UTF-8 bytes), letter, number, and special character", () => {
    expect(isPasswordValid("")).toBe(false);
    expect(isPasswordValid("short1!")).toBe(false);
    expect(isPasswordValid("onlyletters!")).toBe(false);
    expect(isPasswordValid("OnlyLetters123")).toBe(false);
    expect(isPasswordValid("12345678!")).toBe(false);
    expect(isPasswordValid("a".repeat(73) + "1!")).toBe(false);
    expect(isPasswordValid("StrongPass1!")).toBe(true);

    const checks = evaluatePassword("abc1");
    expect(checks.find((c) => c.id === "letter")?.met).toBe(true);
    expect(checks.find((c) => c.id === "number")?.met).toBe(true);
    expect(checks.find((c) => c.id === "length")?.met).toBe(false);
    expect(checks.find((c) => c.id === "special")?.met).toBe(false);
  });

  it("validates basic email format", () => {
    expect(isValidEmailFormat("neha@example.com")).toBe(true);
    expect(isValidEmailFormat("not-an-email")).toBe(false);
    expect(isValidEmailFormat("missing@domain")).toBe(false);
  });
});
