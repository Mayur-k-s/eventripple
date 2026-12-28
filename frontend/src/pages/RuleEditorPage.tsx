import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { useBlocker } from "react-router-dom";
import { ApiError, apiClient } from "../api/client";
import type {
  FeedTemplateResponse,
  TemplateDraftPreviewRequest,
  TemplatePreviewResponse,
} from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { Button } from "../components/Button";
import { FEED_ICON_OPTIONS, FeedItemIcon } from "../components/Icon";
import { Input, Select, Textarea } from "../components/Input";
import { StatePanel } from "../components/StatePanel";
import { formatTime } from "../lib/format";
import styles from "./RuleEditorPage.module.css";

const PAGE_SIZE = 50;
const PREVIEW_DEBOUNCE_MS = 300;
const TEMPLATE_EXAMPLE =
  "Example: Payment of {{data.amount|money:data.currency}} received from {{data.customer}}";

interface RuleFormState {
  eventType: string;
  template: string;
  icon: string;
  notable: boolean;
}

interface SampleFormState {
  source: string;
  actor: string;
  actorId: string;
  subject: string;
  occurredAt: string;
  dataJson: string;
}

const EMPTY_FORM: RuleFormState = {
  eventType: "",
  template: "",
  icon: "",
  notable: false,
};

const DEFAULT_SAMPLE: SampleFormState = {
  source: "billing",
  actor: "Asha",
  actorId: "",
  subject: "",
  occurredAt: "",
  dataJson: '{"amount":12000,"currency":"INR","customer":"Acme"}',
};

function ruleToForm(rule: FeedTemplateResponse): RuleFormState {
  return {
    eventType: rule.eventType,
    template: rule.template,
    icon: rule.icon ?? "",
    notable: rule.notable,
  };
}

function formsEqual(a: RuleFormState, b: RuleFormState): boolean {
  return (
    a.eventType === b.eventType &&
    a.template === b.template &&
    a.icon === b.icon &&
    a.notable === b.notable
  );
}

function formatUpdatedAt(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return iso;
  }
  const day = date.toLocaleDateString("en-GB", { day: "numeric", month: "short", year: "numeric" });
  return `${day} ${formatTime(iso)}`;
}

function mapFieldErrors(fieldErrors: { field: string; message: string }[]): Record<string, string> {
  const mapped: Record<string, string> = {};
  for (const err of fieldErrors) {
    const key =
      err.field === "sample.dataObjectOrNull"
        ? "sample.data"
        : err.field === "sample.occurredAtValidOffsetTimestamp"
          ? "sample.occurredAt"
          : err.field;
    if (!mapped[key]) {
      mapped[key] = err.message;
    }
  }
  return mapped;
}

type PendingAction = { kind: "select"; rule: FeedTemplateResponse } | { kind: "new" } | null;

export function RuleEditorPage() {
  const { session, isAdmin, signOut } = useAuth();
  const token = session?.token ?? "";

  const [listState, setListState] = useState<"loading" | "ready" | "error">("loading");
  const [listError, setListError] = useState<string | null>(null);
  const [rules, setRules] = useState<FeedTemplateResponse[]>([]);
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [reloadNonce, setReloadNonce] = useState(0);

  const [selectedRule, setSelectedRule] = useState<FeedTemplateResponse | null>(null);
  const [isCreating, setIsCreating] = useState(false);
  const [form, setForm] = useState<RuleFormState>(EMPTY_FORM);
  const [baseline, setBaseline] = useState<RuleFormState>(EMPTY_FORM);
  const [sample, setSample] = useState<SampleFormState>(DEFAULT_SAMPLE);

  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [conflictRuleId, setConflictRuleId] = useState<number | null>(null);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [reloadingConflict, setReloadingConflict] = useState(false);
  const [confirmingDelete, setConfirmingDelete] = useState(false);
  const [deleting, setDeleting] = useState(false);

  const [pendingAction, setPendingAction] = useState<PendingAction>(null);

  const [preview, setPreview] = useState<TemplatePreviewResponse | null>(null);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [previewError, setPreviewError] = useState<string | null>(null);
  const [sampleFieldErrors, setSampleFieldErrors] = useState<Record<string, string>>({});
  const previewRequestIdRef = useRef(0);

  const isDirty = isAdmin && (selectedRule !== null || isCreating) && !formsEqual(form, baseline);

  // Guard menu links and browser Back/Forward while the admin has unsaved edits.
  const blocker = useBlocker(isDirty);

  useEffect(() => {
    if (!isDirty) {
      return;
    }
    const handleBeforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault();
    };
    window.addEventListener("beforeunload", handleBeforeUnload);
    return () => window.removeEventListener("beforeunload", handleBeforeUnload);
  }, [isDirty]);

  const applySelectedRule = useCallback((rule: FeedTemplateResponse) => {
    const next = ruleToForm(rule);
    setSelectedRule(rule);
    setIsCreating(false);
    setForm(next);
    setBaseline(next);
    setFieldErrors({});
    setFormError(null);
    setConflictRuleId(null);
    setStatusMessage(null);
    setConfirmingDelete(false);
    setPendingAction(null);
  }, []);

  const applyNewRule = useCallback(() => {
    setSelectedRule(null);
    setIsCreating(true);
    setForm(EMPTY_FORM);
    setBaseline(EMPTY_FORM);
    setFieldErrors({});
    setFormError(null);
    setConflictRuleId(null);
    setStatusMessage(null);
    setConfirmingDelete(false);
    setPendingAction(null);
  }, []);

  useEffect(() => {
    if (!token) {
      return;
    }
    const controller = new AbortController();
    setListState("loading");
    setListError(null);

    apiClient
      .listTemplates(token, page, PAGE_SIZE, controller.signal)
      .then((res) => {
        if (controller.signal.aborted) {
          return;
        }
        setRules(res.items);
        setTotalPages(res.totalPages);
        setListState("ready");

        if (!isCreating && !selectedRule && res.items.length > 0) {
          const initial = ruleToForm(res.items[0]);
          setSelectedRule(res.items[0]);
          setForm(initial);
          setBaseline(initial);
        }
      })
      .catch((err: unknown) => {
        if (controller.signal.aborted) {
          return;
        }
        if (err instanceof ApiError && err.status === 401) {
          signOut("Your session has ended. Paste a new token to continue.");
          return;
        }
        setListError("Can't load rules right now.");
        setListState("error");
      });

    return () => controller.abort();
  }, [token, page, reloadNonce, signOut]);

  // Debounced live preview of unsaved template text against editable sample data.
  useEffect(() => {
    if (!token || (!selectedRule && !isCreating)) {
      setPreview(null);
      setPreviewError(null);
      setPreviewLoading(false);
      return;
    }

    if (!form.template.trim()) {
      setPreview(null);
      setPreviewError(null);
      setPreviewLoading(false);
      setSampleFieldErrors({});
      return;
    }

    let parsedData: Record<string, unknown> | null = null;
    const rawJson = sample.dataJson.trim();
    if (rawJson) {
      try {
        const parsed: unknown = JSON.parse(rawJson);
        if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
          setSampleFieldErrors({ "sample.data": "must be a JSON object" });
          setPreview(null);
          setPreviewLoading(false);
          return;
        }
        parsedData = parsed as Record<string, unknown>;
      } catch {
        setSampleFieldErrors({ "sample.data": "must be valid JSON" });
        setPreview(null);
        setPreviewLoading(false);
        return;
      }
    }

    setSampleFieldErrors({});
    const controller = new AbortController();
    const requestId = previewRequestIdRef.current + 1;
    previewRequestIdRef.current = requestId;

    const timer = window.setTimeout(() => {
      setPreviewLoading(true);
      setPreviewError(null);

      const payload: TemplateDraftPreviewRequest = {
        template: form.template,
        icon: form.icon.trim() || null,
        notable: form.notable,
        sample: {
          source: sample.source.trim() || undefined,
          type: form.eventType.trim() || undefined,
          actor: sample.actor.trim() || undefined,
          actorId: sample.actorId.trim() || undefined,
          subject: sample.subject.trim() || undefined,
          occurredAt: sample.occurredAt.trim() || undefined,
          data: parsedData,
        },
      };
      if (form.eventType.trim()) {
        payload.eventType = form.eventType.trim();
      }

      apiClient
        .previewTemplateDraft(token, payload, controller.signal)
        .then((res) => {
          if (controller.signal.aborted || previewRequestIdRef.current !== requestId) {
            return;
          }
          setPreview(res);
          setPreviewLoading(false);
        })
        .catch((err: unknown) => {
          if (controller.signal.aborted || previewRequestIdRef.current !== requestId) {
            return;
          }
          setPreviewLoading(false);
          if (err instanceof ApiError && err.status === 401) {
            signOut("Your session has ended. Paste a new token to continue.");
            return;
          }
          if (err instanceof ApiError && err.fieldErrors.length > 0) {
            const mapped = mapFieldErrors(err.fieldErrors);
            setSampleFieldErrors(mapped);
            setPreview(null);
            setPreviewError(err.message);
            return;
          }
          setPreview(null);
          setPreviewError(err instanceof ApiError ? err.message : "Preview couldn't load.");
        });
    }, PREVIEW_DEBOUNCE_MS);

    return () => {
      window.clearTimeout(timer);
      controller.abort();
    };
  }, [token, selectedRule, isCreating, form, sample, signOut]);

  const iconChoices = useMemo(() => {
    const list = [...FEED_ICON_OPTIONS];
    if (form.icon && !list.includes(form.icon)) {
      list.unshift(form.icon);
    }
    return list;
  }, [form.icon]);

  function requestSelectRule(rule: FeedTemplateResponse) {
    if (selectedRule?.id === rule.id && !isCreating) {
      return;
    }
    if (isDirty) {
      setPendingAction({ kind: "select", rule });
      return;
    }
    applySelectedRule(rule);
  }

  function requestNewRule() {
    if (isDirty) {
      setPendingAction({ kind: "new" });
      return;
    }
    applyNewRule();
  }

  function handleDiscardPending() {
    if (blocker.state === "blocked") {
      blocker.proceed();
      return;
    }
    if (pendingAction?.kind === "select") {
      applySelectedRule(pendingAction.rule);
    } else if (pendingAction?.kind === "new") {
      applyNewRule();
    }
  }

  function handleKeepEditing() {
    if (blocker.state === "blocked") {
      blocker.reset();
    }
    setPendingAction(null);
  }

  async function handleSave(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!isAdmin || saving) {
      return;
    }
    setSaving(true);
    setFieldErrors({});
    setFormError(null);
    setConflictRuleId(null);
    setStatusMessage(null);

    try {
      if (isCreating) {
        const created = await apiClient.createTemplate(token, {
          eventType: form.eventType.trim(),
          template: form.template,
          icon: form.icon.trim() || null,
          notable: form.notable,
        });
        setRules((prev) =>
          [...prev, created].sort((a, b) => a.eventType.localeCompare(b.eventType)),
        );
        applySelectedRule(created);
        setStatusMessage("Rule created.");
      } else if (selectedRule) {
        const updated = await apiClient.updateTemplate(token, selectedRule.id, {
          eventType: form.eventType.trim(),
          template: form.template,
          icon: form.icon.trim() || null,
          notable: form.notable,
          version: selectedRule.version,
        });
        setRules((prev) =>
          prev
            .map((r) => (r.id === updated.id ? updated : r))
            .sort((a, b) => a.eventType.localeCompare(b.eventType)),
        );
        applySelectedRule(updated);
        setStatusMessage("Rule saved.");
      }
    } catch (err: unknown) {
      if (err instanceof ApiError && err.status === 401) {
        signOut("Your session has ended. Paste a new token to continue.");
        return;
      }
      if (err instanceof ApiError && err.fieldErrors.length > 0) {
        setFieldErrors(mapFieldErrors(err.fieldErrors));
        setFormError("Check the highlighted fields and try again.");
        return;
      }
      if (err instanceof ApiError && err.status === 409) {
        if (err.message.toLowerCase().includes("already exists")) {
          setFieldErrors({ eventType: "already exists" });
          setFormError(err.message);
        } else {
          setFormError(err.message);
          if (selectedRule) {
            setConflictRuleId(selectedRule.id);
          }
        }
        return;
      }
      setFormError(err instanceof ApiError ? err.message : "Couldn't save this rule.");
    } finally {
      setSaving(false);
    }
  }

  async function handleReloadConflictRule() {
    if (conflictRuleId === null || reloadingConflict) {
      return;
    }
    setReloadingConflict(true);
    try {
      const fresh = await apiClient.getTemplate(token, conflictRuleId);
      setRules((prev) => prev.map((r) => (r.id === fresh.id ? fresh : r)));
      applySelectedRule(fresh);
      setStatusMessage("Reloaded the latest version of this rule.");
    } catch (err: unknown) {
      if (err instanceof ApiError && err.status === 401) {
        signOut("Your session has ended. Paste a new token to continue.");
        return;
      }
      setFormError(err instanceof ApiError ? err.message : "Couldn't reload this rule.");
    } finally {
      setReloadingConflict(false);
    }
  }

  async function handleConfirmDelete() {
    if (!isAdmin || !selectedRule || deleting) {
      return;
    }
    setDeleting(true);
    setFormError(null);
    setStatusMessage(null);

    try {
      await apiClient.deleteTemplate(token, selectedRule.id);
      const remaining = rules.filter((r) => r.id !== selectedRule.id);
      setRules(remaining);
      setConfirmingDelete(false);
      if (remaining.length > 0) {
        applySelectedRule(remaining[0]);
      } else {
        setSelectedRule(null);
        setIsCreating(false);
        setForm(EMPTY_FORM);
        setBaseline(EMPTY_FORM);
      }
      setStatusMessage("Rule deleted.");
    } catch (err: unknown) {
      if (err instanceof ApiError && err.status === 401) {
        signOut("Your session has ended. Paste a new token to continue.");
        return;
      }
      setFormError(err instanceof ApiError ? err.message : "Couldn't delete this rule.");
      setConfirmingDelete(false);
    } finally {
      setDeleting(false);
    }
  }

  const showUnsavedPrompt = blocker.state === "blocked" || pendingAction !== null;
  const showEditor = selectedRule !== null || isCreating;

  return (
    <section className={styles.page} aria-labelledby="rules-heading">
      <header className={styles.header}>
        <h1 id="rules-heading">Rule editor</h1>
        {isAdmin ? (
          <Button variant="primary" onClick={requestNewRule} disabled={saving || deleting}>
            New rule
          </Button>
        ) : null}
      </header>

      {!isAdmin ? (
        <div className={styles.readOnlyNotice} role="status">
          Only admins can change rules.
        </div>
      ) : null}

      {showUnsavedPrompt ? (
        <div className={styles.unsavedBar} role="alert">
          <span>You have unsaved changes.</span>
          <div className={styles.barActions}>
            <Button variant="danger" onClick={handleDiscardPending}>
              Discard changes
            </Button>
            <Button variant="secondary" onClick={handleKeepEditing}>
              Keep editing
            </Button>
          </div>
        </div>
      ) : null}

      <div className={styles.layout}>
        <div className={styles.listPanel} aria-label="Rules list">
          {listState === "loading" ? (
            <StatePanel kind="loading" message="Loading rules" />
          ) : listState === "error" ? (
            <StatePanel
              kind="error"
              message={listError ?? "Can't load rules right now."}
              actionLabel="Retry"
              onAction={() => setReloadNonce((n) => n + 1)}
            />
          ) : rules.length === 0 ? (
            <StatePanel
              kind="empty"
              message="No rules yet."
              actionLabel={isAdmin ? "New rule" : undefined}
              onAction={isAdmin ? requestNewRule : undefined}
            />
          ) : (
            <>
              {rules.map((rule) => {
                const active = !isCreating && selectedRule?.id === rule.id;
                return (
                  <button
                    key={rule.id}
                    type="button"
                    className={[styles.ruleButton, active ? styles.ruleButtonActive : ""]
                      .filter(Boolean)
                      .join(" ")}
                    aria-current={active ? "true" : undefined}
                    onClick={() => requestSelectRule(rule)}
                  >
                    <div className={styles.ruleTop}>
                      <span className={styles.ruleTypeWrap}>
                        <FeedItemIcon name={rule.icon} className={styles.ruleIcon} />
                        <span className={styles.ruleType}>{rule.eventType}</span>
                      </span>
                      {rule.notable ? <span className={styles.notableLabel}>Notable</span> : null}
                    </div>
                    <span className={styles.ruleTemplate}>{rule.template}</span>
                    <span className={`${styles.ruleUpdated} tabular`}>
                      Updated {formatUpdatedAt(rule.updatedAt)}
                    </span>
                  </button>
                );
              })}

              {totalPages > 1 ? (
                <div className={styles.pagination}>
                  <Button
                    variant="secondary"
                    disabled={page === 0}
                    onClick={() => setPage((p) => Math.max(0, p - 1))}
                  >
                    Previous
                  </Button>
                  <span className="tabular">
                    Page {page + 1} of {totalPages}
                  </span>
                  <Button
                    variant="secondary"
                    disabled={page + 1 >= totalPages}
                    onClick={() => setPage((p) => p + 1)}
                  >
                    Next
                  </Button>
                </div>
              ) : null}
            </>
          )}
        </div>

        <div className={styles.editorColumn}>
          {statusMessage ? (
            <div className={styles.successBanner} role="status">
              {statusMessage}
            </div>
          ) : null}

          {!showEditor ? (
            <StatePanel
              kind="empty"
              message={isAdmin ? "Select a rule or create a new one." : "Select a rule to preview it."}
            />
          ) : (
            <>
              <form className={styles.card} onSubmit={(e) => void handleSave(e)} noValidate>
                <div className={styles.sectionHeader}>
                  <h2 className={styles.sectionTitle}>
                    {isCreating ? "New rule" : selectedRule?.eventType}
                  </h2>
                  {selectedRule ? (
                    <span className={`${styles.metaText} tabular`}>
                      Version {selectedRule.version}
                    </span>
                  ) : null}
                </div>

                {formError ? (
                  <div className={styles.errorBanner} role="alert">
                    <span>
                      <strong>Error:</strong> {formError}
                    </span>
                    {conflictRuleId !== null ? (
                      <Button
                        variant="secondary"
                        onClick={() => void handleReloadConflictRule()}
                        loading={reloadingConflict}
                        loadingLabel="Reloading..."
                      >
                        Reload rule
                      </Button>
                    ) : null}
                  </div>
                ) : null}

                <div className={styles.formRow}>
                  <Input
                    id="rule-event-type"
                    label="Event type"
                    placeholder="payment.received"
                    value={form.eventType}
                    error={fieldErrors.eventType}
                    disabled={!isAdmin || saving}
                    onChange={(event) =>
                      setForm((prev) => ({ ...prev, eventType: event.target.value }))
                    }
                  />

                  <Select
                    id="rule-icon"
                    label="Icon"
                    value={form.icon}
                    error={fieldErrors.icon}
                    disabled={!isAdmin || saving}
                    onChange={(event) =>
                      setForm((prev) => ({ ...prev, icon: event.target.value }))
                    }
                  >
                    <option value="">Default</option>
                    {iconChoices.map((iconName) => (
                      <option key={iconName} value={iconName}>
                        {iconName}
                      </option>
                    ))}
                  </Select>
                </div>

                <Textarea
                  id="rule-template"
                  label="Template"
                  hint={TEMPLATE_EXAMPLE}
                  value={form.template}
                  error={fieldErrors.template}
                  disabled={!isAdmin || saving}
                  onChange={(event) =>
                    setForm((prev) => ({ ...prev, template: event.target.value }))
                  }
                />

                <label className={styles.checkboxRow} htmlFor="rule-notable">
                  <input
                    id="rule-notable"
                    type="checkbox"
                    className={styles.checkbox}
                    checked={form.notable}
                    disabled={!isAdmin || saving}
                    onChange={(event) =>
                      setForm((prev) => ({ ...prev, notable: event.target.checked }))
                    }
                  />
                  <span>Notable event</span>
                </label>

                {confirmingDelete && selectedRule ? (
                  <div className={styles.deleteConfirm} role="alert">
                    <span>Delete this rule? Existing feed lines won't change.</span>
                    <div className={styles.actionGroup}>
                      <Button
                        variant="danger"
                        onClick={() => void handleConfirmDelete()}
                        loading={deleting}
                        loadingLabel="Deleting..."
                      >
                        Confirm delete
                      </Button>
                      <Button
                        variant="secondary"
                        disabled={deleting}
                        onClick={() => setConfirmingDelete(false)}
                      >
                        Cancel
                      </Button>
                    </div>
                  </div>
                ) : null}

                {isAdmin ? (
                  <div className={styles.actions}>
                    <div className={styles.actionGroup}>
                      <Button
                        type="submit"
                        variant="primary"
                        loading={saving}
                        loadingLabel="Saving..."
                        disabled={deleting || (!isCreating && !isDirty)}
                      >
                        {isCreating ? "Create rule" : "Save changes"}
                      </Button>
                      {isDirty ? (
                        <Button
                          variant="secondary"
                          disabled={saving || deleting}
                          onClick={() => {
                            setForm(baseline);
                            setFieldErrors({});
                            setFormError(null);
                            setConflictRuleId(null);
                          }}
                        >
                          Revert
                        </Button>
                      ) : null}
                    </div>

                    {selectedRule && !confirmingDelete ? (
                      <Button
                        variant="danger"
                        disabled={saving || deleting}
                        onClick={() => setConfirmingDelete(true)}
                      >
                        Delete rule
                      </Button>
                    ) : null}
                  </div>
                ) : null}
              </form>

              <section className={styles.card} aria-labelledby="preview-heading">
                <div className={styles.sectionHeader}>
                  <h2 id="preview-heading" className={styles.sectionTitle}>
                    Live preview
                  </h2>
                  {previewLoading ? (
                    <span className={styles.metaText}>Updating preview...</span>
                  ) : null}
                </div>

                <div
                  className={[
                    styles.previewBox,
                    (preview?.notable ?? form.notable) ? styles.previewNotable : "",
                  ]
                    .filter(Boolean)
                    .join(" ")}
                  aria-live="polite"
                >
                  <FeedItemIcon
                    name={preview?.icon ?? (form.icon || null)}
                    className={styles.previewIcon}
                  />
                  {previewError ? (
                    <span className={styles.previewMuted}>Error: {previewError}</span>
                  ) : preview ? (
                    <p className={styles.previewText}>
                      {preview.text}
                      {preview.notable ? (
                        <>
                          {" "}
                          <span className={styles.notableLabel}>Notable</span>
                        </>
                      ) : null}
                    </p>
                  ) : (
                    <span className={styles.previewMuted}>
                      Enter template text to preview it.
                    </span>
                  )}
                </div>

                <div className={styles.sampleGrid}>
                  <Input
                    id="sample-source"
                    label="Sample source"
                    value={sample.source}
                    error={sampleFieldErrors["sample.source"]}
                    onChange={(event) =>
                      setSample((prev) => ({ ...prev, source: event.target.value }))
                    }
                  />
                  <Input
                    id="sample-actor"
                    label="Sample actor"
                    value={sample.actor}
                    error={sampleFieldErrors["sample.actor"]}
                    onChange={(event) =>
                      setSample((prev) => ({ ...prev, actor: event.target.value }))
                    }
                  />
                  <Input
                    id="sample-actor-id"
                    label="Sample actor ID"
                    value={sample.actorId}
                    error={sampleFieldErrors["sample.actorId"]}
                    onChange={(event) =>
                      setSample((prev) => ({ ...prev, actorId: event.target.value }))
                    }
                  />
                  <Input
                    id="sample-subject"
                    label="Sample subject"
                    value={sample.subject}
                    error={sampleFieldErrors["sample.subject"]}
                    onChange={(event) =>
                      setSample((prev) => ({ ...prev, subject: event.target.value }))
                    }
                  />
                  <Input
                    id="sample-occurred-at"
                    label="Sample time (ISO-8601)"
                    placeholder="2026-12-28T10:00:00Z"
                    value={sample.occurredAt}
                    error={sampleFieldErrors["sample.occurredAt"]}
                    onChange={(event) =>
                      setSample((prev) => ({ ...prev, occurredAt: event.target.value }))
                    }
                  />
                </div>

                <Textarea
                  id="sample-data-json"
                  label="Sample data (JSON)"
                  value={sample.dataJson}
                  error={sampleFieldErrors["sample.data"]}
                  onChange={(event) =>
                    setSample((prev) => ({ ...prev, dataJson: event.target.value }))
                  }
                />
              </section>
            </>
          )}
        </div>
      </div>
    </section>
  );
}
