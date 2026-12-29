import { useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { useAuth } from "../auth/AuthContext";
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
      <div className={styles.stripe} aria-hidden="true" />
      <main className={styles.container}>
        <header className={styles.header}>
          <span className={styles.wordmark}>EventRipple</span>
          <h1>Sign in</h1>
        </header>

        {authNotice && !formError ? (
          <div className={styles.notice} role="status">
            <strong>Notice:</strong> {authNotice}
          </div>
        ) : null}

        {formError ? (
          <div className={styles.errorBanner} role="alert">
            {formError}
          </div>
        ) : null}

        <form className={styles.card} onSubmit={handleSubmit} noValidate>
          <Input
            id="login-email"
            name="email"
            type="email"
            label="Email"
            autoComplete="email"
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
            label="Password"
            autoComplete="current-password"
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

        <p className={styles.footnote}>
          Sessions expire after 1 hour. Sign out clears this tab only and does not revoke an issued token.
        </p>
      </main>
    </div>
  );
}
