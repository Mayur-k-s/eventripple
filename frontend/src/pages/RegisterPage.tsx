import { useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { Check, Circle } from "lucide-react";
import { useAuth } from "../auth/AuthContext";
import { RippleMark } from "../components/AppShell";
import { Button } from "../components/Button";
import { Input } from "../components/Input";
import {
  evaluatePassword,
  isPasswordValid,
  isValidEmailFormat,
} from "../lib/password";
import styles from "./AuthPage.module.css";

export function RegisterPage() {
  const { register } = useAuth();
  const [displayName, setDisplayName] = useState("");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [formError, setFormError] = useState<string | null>(null);
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [submitting, setSubmitting] = useState(false);

  const checks = evaluatePassword(password);
  const passwordReady = isPasswordValid(password);
  const canCreate =
    displayName.trim().length > 0 &&
    isValidEmailFormat(email) &&
    passwordReady;

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setFormError(null);
    const nextErrors: Record<string, string> = {};
    if (!displayName.trim()) {
      nextErrors.displayName = "Enter your name.";
    }
    if (!isValidEmailFormat(email)) {
      nextErrors.email = "Enter a valid email address.";
    }
    if (!passwordReady) {
      nextErrors.password = "Meet all password requirements below.";
    }
    if (Object.keys(nextErrors).length > 0) {
      setFieldErrors(nextErrors);
      return;
    }

    setFieldErrors({});
    setSubmitting(true);
    try {
      const failure = await register({
        displayName: displayName.trim(),
        email: email.trim(),
        password,
      });
      if (failure) {
        setFormError(failure.message);
        setFieldErrors(failure.fieldErrors);
      }
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className={styles.page}>
      <main className={styles.layout}>
        <section className={styles.intro} aria-label="About EventRipple">
          <span className={styles.brand}>
            <RippleMark size={30} />
            <span>EventRipple</span>
          </span>
          <p className={styles.tagline}>
            See what happened across billing, CRM and support.
          </p>
        </section>

        <section className={styles.formColumn} aria-labelledby="register-heading">
          <h1 id="register-heading" className={styles.heading}>
            Create account
          </h1>

          {formError ? (
            <div className={styles.errorBanner} role="alert">
              {formError}
            </div>
          ) : null}

          <form className={styles.form} onSubmit={handleSubmit} noValidate>
            <Input
              id="register-name"
              name="displayName"
              type="text"
              label="Full name *"
              autoComplete="name"
              required
              error={fieldErrors.displayName}
              value={displayName}
              onChange={(event) => {
                setDisplayName(event.target.value);
                if (fieldErrors.displayName) {
                  setFieldErrors((prev) => ({ ...prev, displayName: "" }));
                }
              }}
              disabled={submitting}
            />

            <Input
              id="register-email"
              name="email"
              type="email"
              label="Email *"
              autoComplete="email"
              required
              error={fieldErrors.email}
              value={email}
              onChange={(event) => {
                setEmail(event.target.value);
                if (fieldErrors.email) {
                  setFieldErrors((prev) => ({ ...prev, email: "" }));
                }
              }}
              disabled={submitting}
            />

            <div className={styles.passwordBlock}>
              <Input
                id="register-password"
                name="password"
                type="password"
                label="Password *"
                autoComplete="new-password"
                required
                error={fieldErrors.password}
                value={password}
                onChange={(event) => {
                  setPassword(event.target.value);
                  if (fieldErrors.password) {
                    setFieldErrors((prev) => ({ ...prev, password: "" }));
                  }
                }}
                disabled={submitting}
              />

              <ul
                className={styles.passwordChecklist}
                aria-label="Password requirements"
                aria-live="polite"
              >
                {checks.map((rule) => (
                  <li
                    key={rule.id}
                    className={[
                      styles.passwordRule,
                      rule.met ? styles.passwordRuleMet : styles.passwordRuleUnmet,
                    ].join(" ")}
                    data-met={rule.met ? "true" : "false"}
                  >
                    {rule.met ? (
                      <Check size={14} strokeWidth={2.5} aria-hidden="true" />
                    ) : (
                      <Circle size={12} strokeWidth={2} aria-hidden="true" />
                    )}
                    <span>{rule.label}</span>
                  </li>
                ))}
              </ul>
            </div>

            {canCreate ? (
              <Button
                type="submit"
                variant="primary"
                className={styles.submitButton}
                loading={submitting}
                loadingLabel="Creating account..."
              >
                Create account
              </Button>
            ) : (
              <p className={styles.pendingHint} role="status">
                Fill in all required fields and meet every password rule to create your account.
              </p>
            )}
          </form>

          <p className={styles.switchRow}>
            Already have an account?{" "}
            <Link className={styles.switchLink} to="/login">
              Sign in
            </Link>
          </p>

          <p className={styles.footnote}>You&apos;ll be signed out after 1 hour.</p>
        </section>
      </main>
    </div>
  );
}
