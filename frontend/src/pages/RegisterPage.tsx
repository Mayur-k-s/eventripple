import { useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { useAuth } from "../auth/AuthContext";
import { RippleMark } from "../components/AppShell";
import { Button } from "../components/Button";
import { Input } from "../components/Input";
import styles from "./AuthPage.module.css";

function utf8ByteLength(value: string): number {
  return new TextEncoder().encode(value).length;
}

export function RegisterPage() {
  const { register } = useAuth();
  const [displayName, setDisplayName] = useState("");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [formError, setFormError] = useState<string | null>(null);
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [submitting, setSubmitting] = useState(false);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setFormError(null);
    const nextErrors: Record<string, string> = {};
    if (!displayName.trim()) {
      nextErrors.displayName = "Enter your name.";
    }
    if (!email.trim()) {
      nextErrors.email = "Enter your email address.";
    }
    const bytes = utf8ByteLength(password);
    if (!password) {
      nextErrors.password = "Enter a password.";
    } else if (bytes < 8 || bytes > 72) {
      nextErrors.password = "Password must be between 8 and 72 bytes.";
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
              label="Full name"
              autoComplete="name"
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
              id="register-password"
              name="password"
              type="password"
              label="Password"
              hint="8 to 72 bytes. New accounts start as member."
              autoComplete="new-password"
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
              loadingLabel="Creating account..."
            >
              Create account
            </Button>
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
