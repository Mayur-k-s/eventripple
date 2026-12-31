import { describe, expect, it } from "vitest";
import {
  formatAppName,
  formatDeliveryStatus,
  formatEventStatus,
  formatEventType,
  formatFailedStatus,
  formatIconLabel,
  getAppColor,
  highlightFeedText,
} from "./labels";

describe("labels helpers", () => {
  it("formats app names and colours with unknown fallback", () => {
    expect(formatAppName("billing")).toBe("Billing");
    expect(formatAppName("CRM")).toBe("CRM");
    expect(formatAppName("support")).toBe("Support");
    expect(formatAppName("mail")).toBe("Mail");
    expect(formatAppName("hr")).toBe("HR");
    expect(formatAppName("warehouse")).toBe("Warehouse");
    expect(formatAppName("")).toBe("Unknown app");

    expect(getAppColor("billing")).toBe("#0e7a56");
    expect(getAppColor("crm")).toBe("#6b3fc4");
    expect(getAppColor("support")).toBe("#a85310");
    expect(getAppColor("mail")).toBe("#1d5b8c");
    expect(getAppColor("hr")).toBe("#0f766e");
    expect(getAppColor("other")).toBe("#53606b");
  });

  it("formats friendly event types, statuses, and icon labels", () => {
    expect(formatEventType("payment.received")).toBe("Payment received");
    expect(formatEventType("mail.sent")).toBe("Mail sent");
    expect(formatEventType("mail.bounced")).toBe("Mail bounced");
    expect(formatEventType("leave.requested")).toBe("Leave requested");
    expect(formatEventType("leave.approved")).toBe("Leave approved");
    expect(formatEventType("billing.plan_changed")).toBe("Billing plan changed");
    expect(formatEventType("")).toBe("Event");

    expect(formatEventStatus("RECEIVED")).toBe("Waiting to process");
    expect(formatEventStatus("PROCESSED")).toBe("In feed");
    expect(formatEventStatus("FAILED")).toBe("Failed");

    expect(formatDeliveryStatus("PENDING")).toBe("Waiting");
    expect(formatDeliveryStatus("SENT")).toBe("Sent");
    expect(formatDeliveryStatus("FAILED")).toBe("Failed");

    expect(formatFailedStatus("FAILED")).toBe("Needs retry");
    expect(formatFailedStatus("REPLAYED")).toBe("Tried again");

    expect(formatIconLabel("dollar")).toBe("Money");
    expect(formatIconLabel("custom")).toBe("custom");
    expect(formatIconLabel(null)).toBe("Default");
  });

  it("bolds subject and money amounts safely without HTML injection", () => {
    expect(highlightFeedText("", "Acme")).toEqual([]);
    expect(highlightFeedText("Simple line", null)).toEqual([
      { text: "Simple line", bold: false },
    ]);
    expect(highlightFeedText("Payment of ₹12,000 received from Acme", "Acme")).toEqual([
      { text: "Payment of ", bold: false },
      { text: "₹12,000", bold: true },
      { text: " received from ", bold: false },
      { text: "Acme", bold: true },
    ]);
    // Respects word boundaries so INV-10 doesn't match inside INV-104.
    expect(highlightFeedText("Asha created invoice INV-104", "INV-10")).toEqual([
      { text: "Asha created invoice INV-104", bold: false },
    ]);
    // Handles overlapping matches safely.
    expect(highlightFeedText("Paid ₹500 to Acme", "₹500")).toEqual([
      { text: "Paid ", bold: false },
      { text: "₹500", bold: true },
      { text: " to Acme", bold: false },
    ]);
    // Handles partially overlapping subject extending beyond money match.
    expect(highlightFeedText("Paid ₹500 fee", "₹500 fee")).toEqual([
      { text: "Paid ", bold: false },
      { text: "₹500 fee", bold: true },
    ]);
    // Handles trailing punctuation and non-matching currency code fallback.
    expect(highlightFeedText("Order USD 99.50 closed", "Order")).toEqual([
      { text: "Order", bold: true },
      { text: " ", bold: false },
      { text: "USD 99.50", bold: true },
      { text: " closed", bold: false },
    ]);
    expect(formatIconLabel("trophy")).toBe("Trophy");
    expect(formatIconLabel("ticket")).toBe("Ticket");
  });
});
