import { useMemo, useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { ApiError, NetworkError, apiClient } from "../api/client";
import type { EventAcceptedResponse, EventRequest } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { Button } from "../components/Button";
import { Input, Select, Textarea } from "../components/Input";
import {
  SESSION_ENDED_MESSAGE,
  formatAppName,
  formatEventStatus,
  formatEventType,
} from "../lib/labels";
import styles from "./EmitTestEventPage.module.css";

interface EventFormState {
  id: string;
  source: string;
  type: string;
  occurredAt: string;
  actor: string;
  actorId: string;
  subject: string;
  amount: string;
  currency: string;
  dataJson: string;
  useRawJson: boolean;
}

const KNOWN_FIELDS = new Set([
  "id",
  "source",
  "type",
  "occurredAt",
  "actor",
  "actorId",
  "subject",
  "data",
]);

const APP_OPTIONS = [
  { value: "billing", events: ["payment.received", "invoice.created"] },
  { value: "crm", events: ["deal.won", "customer.added"] },
  { value: "support", events: ["ticket.opened", "ticket.closed"] },
  { value: "mail", events: ["mail.sent", "mail.bounced"] },
  { value: "hr", events: ["leave.requested", "leave.approved"] },
];

const AMOUNT_TYPES = new Set(["payment.received", "invoice.created", "deal.won"]);

function makeTestEventId(): string {
  const random =
    typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
      ? crypto.randomUUID().slice(0, 8)
      : Math.random().toString(36).slice(2, 10);
  return `test-${random}`;
}

function createInitialForm(): EventFormState {
  return {
    id: makeTestEventId(),
    source: "billing",
    type: "payment.received",
    occurredAt: "",
    actor: "Asha",
    actorId: "u-1",
    subject: "Acme",
    amount: "12000",
    currency: "INR",
    dataJson: '{\n  "amount": 12000,\n  "currency": "INR",\n  "customer": "Acme"\n}',
    useRawJson: false,
  };
}

function formSnapshot(form: EventFormState): string {
  return JSON.stringify(form);
}

function mapFieldErrors(fieldErrors: { field: string; message: string }[]): {
  byField: Record<string, string>;
  general: string[];
} {
  const byField: Record<string, string> = {};
  const general: string[] = [];

  for (const err of fieldErrors) {
    const normalizedField =
      err.field === "dataObjectOrNull"
        ? "data"
        : err.field === "occurredAtValidOffsetTimestamp"
          ? "occurredAt"
          : err.field;

    if (KNOWN_FIELDS.has(normalizedField)) {
      if (!byField[normalizedField]) {
        byField[normalizedField] = err.message;
      }
    } else {
      general.push(err.field ? `${err.field}: ${err.message}` : err.message);
    }
  }

  return { byField, general };
}

export function EmitTestEventPage() {
  const { session, signOut } = useAuth();
  const token = session?.token ?? "";

  const [form, setForm] = useState<EventFormState>(() => createInitialForm());
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [generalError, setGeneralError] = useState<string | null>(null);
  const [sending, setSending] = useState(false);

  const [lastResult, setLastResult] = useState<EventAcceptedResponse | null>(null);
  const [lastSentPayload, setLastSentPayload] = useState<EventRequest | null>(null);
  const [lastSentSnapshot, setLastSentSnapshot] = useState<string | null>(null);
  const [sendCount, setSendCount] = useState(0);
  const [pendingRetryPayload, setPendingRetryPayload] = useState<EventRequest | null>(null);

  const hasEditsSinceSend = useMemo(
    () => lastSentSnapshot !== null && formSnapshot(form) !== lastSentSnapshot,
    [form, lastSentSnapshot],
  );

  const currentAppOption =
    APP_OPTIONS.find((opt) => opt.value === form.source) ?? APP_OPTIONS[0];
  const needsAmount = AMOUNT_TYPES.has(form.type);

  function buildPayloadFromForm(): EventRequest | null {
    let data: Record<string, unknown> | undefined;

    if (form.useRawJson) {
      const rawJson = form.dataJson.trim();
      if (rawJson) {
        try {
          const parsed: unknown = JSON.parse(rawJson);
          if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
            setFieldErrors({ data: "must be a JSON object" });
            return null;
          }
          data = parsed as Record<string, unknown>;
        } catch {
          setFieldErrors({ data: "must be valid JSON" });
          return null;
        }
      }
    } else if (needsAmount) {
      const rawAmount = form.amount.trim();
      const numeric = Number(rawAmount);
      if (!rawAmount || !Number.isFinite(numeric) || numeric < 0) {
        setFieldErrors({ data: "Enter a valid amount." });
        return null;
      }
      data = {
        amount: numeric,
        currency: form.currency.trim().toUpperCase() || "INR",
        customer: form.subject.trim() || undefined,
      };
    }

    const payload: EventRequest = {
      source: form.source.trim(),
      type: form.type.trim(),
      occurredAt: form.occurredAt.trim() || new Date().toISOString(),
    };

    if (form.id.trim()) {
      payload.id = form.id.trim();
    }
    if (form.actor.trim()) {
      payload.actor = form.actor.trim();
    }
    if (form.actorId.trim()) {
      payload.actorId = form.actorId.trim();
    }
    if (form.subject.trim()) {
      payload.subject = form.subject.trim();
    }
    if (data !== undefined) {
      payload.data = data;
    }

    return payload;
  }

  async function executeSend(payload: EventRequest, snapshot: string, isResend: boolean) {
    setSending(true);
    setFieldErrors({});
    setGeneralError(null);

    try {
      const response = await apiClient.sendTestEvent(token, payload);
      setPendingRetryPayload(null);
      setLastResult(response);
      setLastSentPayload(payload);
      setLastSentSnapshot(snapshot);
      setSendCount((prev) => (isResend ? prev + 1 : 1));
    } catch (err: unknown) {
      if (err instanceof ApiError && err.status === 401) {
        signOut(SESSION_ENDED_MESSAGE);
        return;
      }
      if (err instanceof ApiError && err.status === 403) {
        setGeneralError("Only admins can send test events.");
        return;
      }
      if (err instanceof ApiError && err.status === 413) {
        setGeneralError("Event body is too large (maximum 64 KB).");
        return;
      }
      if (err instanceof ApiError && err.status === 400) {
        if (err.fieldErrors.length > 0) {
          const mapped = mapFieldErrors(err.fieldErrors);
          setFieldErrors(mapped.byField);
          if (mapped.general.length > 0) {
            setGeneralError(mapped.general.join(". "));
          }
        } else {
          setGeneralError(err.message);
        }
        return;
      }
      if (err instanceof NetworkError) {
        setPendingRetryPayload(payload);
        setGeneralError(
          "Can't reach the server right now. Retrying sends the same event ID and time.",
        );
        return;
      }
      setGeneralError(err instanceof ApiError ? err.message : "Couldn't send this event.");
    } finally {
      setSending(false);
    }
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (sending || lastResult !== null) {
      return;
    }

    if (pendingRetryPayload) {
      void executeSend(pendingRetryPayload, formSnapshot(form), false);
      return;
    }

    const payload = buildPayloadFromForm();
    if (!payload) {
      return;
    }
    void executeSend(payload, formSnapshot(form), false);
  }

  function handleSendAgain() {
    if (sending || !lastSentPayload || !lastResult || !lastSentSnapshot) {
      return;
    }
    void executeSend(lastSentPayload, lastSentSnapshot, true);
  }

  function handleNewEvent() {
    setForm((prev) => ({
      ...prev,
      id: makeTestEventId(),
      occurredAt: "",
    }));
    setFieldErrors({});
    setGeneralError(null);
    setLastResult(null);
    setLastSentPayload(null);
    setLastSentSnapshot(null);
    setPendingRetryPayload(null);
    setSendCount(0);
  }

  function handleAppChange(nextSource: string) {
    const nextOption = APP_OPTIONS.find((opt) => opt.value === nextSource);
    const nextType = nextOption ? nextOption.events[0] : form.type;
    setForm((prev) => ({
      ...prev,
      source: nextSource,
      type: nextType,
    }));
    setFieldErrors((prev) => ({ ...prev, source: "", type: "" }));
  }

  function updateField<K extends keyof EventFormState>(key: K, value: EventFormState[K]) {
    setForm((prev) => ({ ...prev, [key]: value }));
    if (key === "dataJson" && fieldErrors.data) {
      setFieldErrors((prev) => ({ ...prev, data: "" }));
    } else if (fieldErrors[key]) {
      setFieldErrors((prev) => ({ ...prev, [key]: "" }));
    }
  }

  const sendButtonLabel = pendingRetryPayload ? "Retry send" : "Send test event";

  return (
    <section className={styles.page} aria-labelledby="emit-heading">
      <header className={styles.header}>
        <h1 id="emit-heading">Send a test</h1>
      </header>

      {lastResult ? (
        <div className={styles.resultPanel} role="status">
          <span className={styles.resultTitle}>
            {sendCount >= 2 ? "Event sent again" : "Test event accepted"}
          </span>

          <div className={styles.resultDetails}>
            <span>
              <strong>Event ID:</strong> {lastResult.eventId}
            </span>
            <span>
              <strong>Status:</strong> {formatEventStatus(lastResult.status)} ({lastResult.status})
            </span>
          </div>

          {lastSentPayload ? (
            <p className={styles.resultMeta}>
              ID sent: {lastSentPayload.id ?? "derived by server"} · Time:{" "}
              {lastSentPayload.occurredAt}
            </p>
          ) : null}

          {sendCount >= 2 ? (
            <p className={styles.resultNote}>
              Same event sent again. Check Live feed: it should appear only once.
            </p>
          ) : null}

          {hasEditsSinceSend ? (
            <div className={styles.editedWarning}>
              You edited the form. Send again will resend the previous payload, not your changes.
            </div>
          ) : null}

          <div className={styles.resultActions}>
            <Button
              variant="secondary"
              onClick={handleSendAgain}
              loading={sending}
              loadingLabel="Sending..."
            >
              Send again
            </Button>
            <Button variant="primary" onClick={handleNewEvent} disabled={sending}>
              New event
            </Button>
            <Link to="/live" className={styles.feedLink}>
              Open Live feed
            </Link>
          </div>
        </div>
      ) : null}

      {generalError ? (
        <div className={styles.errorBanner} role="alert">
          {generalError}
        </div>
      ) : null}

      <form className={styles.form} onSubmit={handleSubmit} noValidate>
        <div className={styles.grid}>
          <Select
            id="emit-source"
            label="App"
            value={form.source}
            error={fieldErrors.source || undefined}
            disabled={sending}
            onChange={(event) => handleAppChange(event.target.value)}
          >
            {APP_OPTIONS.map((opt) => (
              <option key={opt.value} value={opt.value}>
                {formatAppName(opt.value)}
              </option>
            ))}
          </Select>

          <Select
            id="emit-type"
            label="Event"
            value={form.type}
            error={fieldErrors.type || undefined}
            disabled={sending}
            onChange={(event) => updateField("type", event.target.value)}
          >
            {currentAppOption.events.map((evtType) => (
              <option key={evtType} value={evtType}>
                {formatEventType(evtType)}
              </option>
            ))}
          </Select>
        </div>

        <div className={styles.grid}>
          <Input
            id="emit-subject"
            label={form.source === "support" ? "Ticket ID" : "Subject"}
            value={form.subject}
            error={fieldErrors.subject || undefined}
            disabled={sending}
            onChange={(event) => updateField("subject", event.target.value)}
          />
          <Input
            id="emit-actor"
            label="Person"
            value={form.actor}
            error={fieldErrors.actor || undefined}
            disabled={sending}
            onChange={(event) => updateField("actor", event.target.value)}
          />
        </div>

        {needsAmount && !form.useRawJson ? (
          <div className={styles.grid}>
            <Input
              id="emit-amount"
              label="Amount"
              inputMode="decimal"
              value={form.amount}
              error={fieldErrors.data || undefined}
              disabled={sending}
              onChange={(event) => {
                updateField("amount", event.target.value);
                if (fieldErrors.data) {
                  setFieldErrors((prev) => ({ ...prev, data: "" }));
                }
              }}
            />
            <Input
              id="emit-currency"
              label="Currency"
              maxLength={8}
              value={form.currency}
              disabled={sending}
              onChange={(event) => updateField("currency", event.target.value)}
            />
          </div>
        ) : null}

        <details className={styles.disclosure}>
          <summary className={styles.disclosureSummary}>Advanced</summary>
          <div className={styles.advancedContent}>
            <div className={styles.grid}>
              <Input
                id="emit-id"
                label="Event ID"
                hint="Optional. Leave blank to let the server derive one."
                value={form.id}
                error={fieldErrors.id || undefined}
                disabled={sending}
                onChange={(event) => updateField("id", event.target.value)}
              />
              <Input
                id="emit-actor-id"
                label="Actor ID"
                value={form.actorId}
                error={fieldErrors.actorId || undefined}
                disabled={sending}
                onChange={(event) => updateField("actorId", event.target.value)}
              />
              <Input
                id="emit-occurred-at"
                label="Occurred at (ISO-8601)"
                hint="Leave blank to use the current time when sending."
                placeholder="2026-12-28T10:00:00Z"
                value={form.occurredAt}
                error={fieldErrors.occurredAt || undefined}
                disabled={sending}
                onChange={(event) => updateField("occurredAt", event.target.value)}
              />
            </div>

            <label className={styles.checkboxRow} htmlFor="emit-use-raw">
              <input
                id="emit-use-raw"
                type="checkbox"
                checked={form.useRawJson}
                disabled={sending}
                onChange={(event) => updateField("useRawJson", event.target.checked)}
              />
              <span>Edit raw JSON data</span>
            </label>

            {form.useRawJson ? (
              <Textarea
                id="emit-data"
                label="Data (JSON)"
                value={form.dataJson}
                error={fieldErrors.data || undefined}
                disabled={sending}
                onChange={(event) => updateField("dataJson", event.target.value)}
              />
            ) : null}
          </div>
        </details>

        <div className={styles.actions}>
          <Button
            type="submit"
            variant="primary"
            loading={sending}
            loadingLabel="Sending..."
            disabled={lastResult !== null}
          >
            {sendButtonLabel}
          </Button>
          {pendingRetryPayload && !lastResult ? (
            <Button variant="secondary" onClick={handleNewEvent} disabled={sending}>
              New event
            </Button>
          ) : null}
        </div>
      </form>
    </section>
  );
}
