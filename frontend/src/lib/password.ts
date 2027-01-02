export interface PasswordCheck {
  id: "length" | "letter" | "number" | "special";
  label: string;
  met: boolean;
}

export function utf8ByteLength(value: string): number {
  return new TextEncoder().encode(value).length;
}

export function evaluatePassword(value: string): PasswordCheck[] {
  const bytes = utf8ByteLength(value);
  return [
    {
      id: "length",
      label: "8 to 72 characters",
      met: value.length >= 8 && bytes <= 72,
    },
    {
      id: "letter",
      label: "At least one letter (A–Z or a–z)",
      met: /[A-Za-z]/.test(value),
    },
    {
      id: "number",
      label: "At least one number (0–9)",
      met: /[0-9]/.test(value),
    },
    {
      id: "special",
      label: "At least one special character (e.g. !@#$%)",
      met: /[^A-Za-z0-9\s]/.test(value),
    },
  ];
}

export function isPasswordValid(value: string): boolean {
  return evaluatePassword(value).every((check) => check.met);
}

export function isValidEmailFormat(value: string): boolean {
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value.trim());
}
