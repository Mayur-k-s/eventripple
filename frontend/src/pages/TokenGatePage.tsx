import { useState, type FormEvent } from "react";
import { useAuth } from "../auth/AuthContext";
import { Button } from "../components/Button";
import { Textarea } from "../components/Input";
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
      <div className={styles.stripe} aria-hidden="true" />
      <main className={styles.container}>
        <header className={styles.header}>
          <span className={styles.wordmark}>EventRipple</span>
          <h1>Paste your access token</h1>
        </header>

        {authNotice && !error ? (
          <div className={styles.notice} role="status">
            <strong>Notice:</strong> {authNotice}
          </div>
        ) : null}

        <form className={styles.card} onSubmit={handleSubmit} noValidate>
          <Textarea
            id="access-token-input"
            name="token"
            label="Access token"
            hint="Stored for this tab only. Sent in the request header."
            error={error ?? undefined}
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
            disabled={submitting}
          />

          <Button
            type="submit"
            variant="primary"
            className={styles.submitButton}
            loading={submitting}
            loadingLabel="Checking token..."
          >
            Continue
          </Button>
        </form>
      </main>
    </div>
  );
}
