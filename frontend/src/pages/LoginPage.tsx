import { useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { useAuth } from "../auth/AuthContext";
import { RippleMark } from "../components/AppShell";
import { Button } from "../components/Button";
import { Input } from "../components/Input";
import styles from "./AuthPage.module.css";

export function LoginPage() {
  const { login, authNotice } = useAuth();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [formError, setFormError] = useState<string | null>(null);
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [submitting, setSubmitting] = useState(false);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setFormError(null);
    const nextErrors: Record<string, string> = {};
    if (!email.trim()) {
      nextErrors.email = "Enter your email address.";
    }
    if (!password) {
      nextErrors.password = "Enter your password.";
    }
    if (Object.keys(nextErrors).length > 0) {
      setFieldErrors(nextErrors);
      return;
    }

    setFieldErrors({});
    setSubmitting(true);
    try {
      const failure = await login({ email: email.trim(), password });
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

        <section className={styles.formColumn} aria-labelledby="login-heading">
          <h1 id="login-heading" className={styles.heading}>
            Sign in
          </h1>

          {authNotice && !formError ? (
            <div className={styles.notice} role="status">
              {authNotice}
            </div>
          ) : null}

          {formError ? (
            <div className={styles.errorBanner} role="alert">
              {formError}
            </div>
          ) : null}

          <form className={styles.form} onSubmit={handleSubmit} noValidate>
            <Input
              id="login-email"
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

            <Input
              id="login-password"
              name="password"
              type="password"
              label="Password *"
              autoComplete="current-password"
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

            <Button
              type="submit"
              variant="primary"
              className={styles.submitButton}
              loading={submitting}
              loadingLabel="Signing in..."
            >
              Sign in
            </Button>
          </form>

          <p className={styles.switchRow}>
            New here?{" "}
            <Link className={styles.switchLink} to="/register">
              Create an account
            </Link>
          </p>

          <p className={styles.footnote}>You&apos;ll be signed out after 1 hour.</p>
        </section>
      </main>
    </div>
  );
}
