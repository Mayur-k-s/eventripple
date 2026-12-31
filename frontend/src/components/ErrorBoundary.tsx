import { Component, type ErrorInfo, type ReactNode } from "react";
import styles from "./ErrorBoundary.module.css";

interface ErrorBoundaryProps {
  children: ReactNode;
}

interface ErrorBoundaryState {
  hasError: boolean;
}

export class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
  state: ErrorBoundaryState = { hasError: false };

  static getDerivedStateFromError(): ErrorBoundaryState {
    return { hasError: true };
  }

  componentDidCatch(_error: Error, _info: ErrorInfo): void {
    // Keep console free of runtime details, payloads, or tokens.
  }

  private handleReset = (): void => {
    this.setState({ hasError: false });
  };

  private handleReload = (): void => {
    window.location.reload();
  };

  render(): ReactNode {
    if (!this.state.hasError) {
      return this.props.children;
    }
    return (
      <main className={styles.wrapper} role="alert">
        <div className={styles.panel}>
          <h1 className={styles.title}>Something went wrong</h1>
          <p className={styles.message}>
            This screen ran into an unexpected problem. Try again or reload the page.
          </p>
          <div className={styles.actions}>
            <button type="button" className={styles.primary} onClick={this.handleReset}>
              Try again
            </button>
            <button type="button" className={styles.secondary} onClick={this.handleReload}>
              Reload page
            </button>
          </div>
        </div>
      </main>
    );
  }
}
