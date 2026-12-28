import { useState, type FormEvent } from "react";
import { AlertCircle } from "lucide-react";
import { useAuth } from "../auth/AuthContext";
import { Button } from "../components/Button";
import styles from "./TokenGatePage.module.css";

export function TokenGatePage() {
  const { signIn, authNotice } = useAuth();
  const [token, setToken] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      const failure = await signIn(token);
      if (failure) {
        setError(failure);
      }
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className={styles.page}>
      <div>
        <div className={styles.stripe} aria-hidden="true" />
        <main className={styles.container}>
          <header className={styles.header}>
            <span className={styles.wordmark}>EventRipple</span>
            <h1 className={styles.title}>Paste your access token</h1>
            <p className={styles.subtitle}>
              Use an admin or member token to open the activity feed.
            </p>
          </header>

          {authNotice && !error ? (
            <div className={styles.notice} role="status">
              <AlertCircle className={styles.icon} size={16} strokeWidth={1.75} aria-hidden="true" />
              <span>{authNotice}</span>
            </div>
          ) : null}

          <form className={styles.card} onSubmit={handleSubmit} noValidate>
            <div className={styles.field}>
              <label className={styles.label} htmlFor="access-token-input">
                Access token
              </label>
              <textarea
                id="access-token-input"
                name="token"
                className={[styles.textarea, error ? styles.textareaError : ""]
                  .filter(Boolean)
                  .join(" ")}
                placeholder="eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9..."
                autoComplete="off"
                spellCheck={false}
                value={token}
                onChange={(event) => {
                  setToken(event.target.value);
                  if (error) {
                    setError(null);
                  }
                }}
                aria-invalid={error ? true : undefined}
                aria-describedby={error ? "access-token-error" : "access-token-hint"}
                disabled={submitting}
              />
              <span id="access-token-hint" className={styles.hint}>
                Stored in this browser tab only until you close it or sign out.
              </span>
            </div>

            {error ? (
              <div id="access-token-error" className={styles.errorBox} role="alert">
                <AlertCircle className={styles.icon} size={16} strokeWidth={1.75} aria-hidden="true" />
                <span>{error}</span>
              </div>
            ) : null}

            <Button
              type="submit"
              variant="primary"
              className={styles.submitButton}
              disabled={submitting}
            >
              {submitting ? "Checking token…" : "Continue"}
            </Button>

            <p className={styles.note}>
              Your token is sent only in the request header and never placed in the page address.
            </p>
          </form>
        </main>
      </div>
    </div>
  );
}
