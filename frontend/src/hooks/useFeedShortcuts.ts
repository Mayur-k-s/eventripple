import { useEffect } from "react";

function isEditableTarget(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) {
    return false;
  }
  const tag = target.tagName;
  if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") {
    return true;
  }
  return target.isContentEditable;
}

export interface UseFeedShortcutsOptions {
  itemCount: number;
  activeIndex: number | null;
  disabled?: boolean;
  onActiveIndexChange: (nextIndex: number | null) => void;
  onOpenActive: () => void;
  onRevealOrRefresh?: () => void;
  onJumpToFilters: () => void;
  onToggleHelp: () => void;
  onEscape?: () => boolean;
}

export function useFeedShortcuts({
  itemCount,
  activeIndex,
  disabled = false,
  onActiveIndexChange,
  onOpenActive,
  onRevealOrRefresh,
  onJumpToFilters,
  onToggleHelp,
  onEscape,
}: UseFeedShortcutsOptions): void {
  useEffect(() => {
    if (disabled) {
      return;
    }

    function handleKeyDown(event: KeyboardEvent) {
      if (event.ctrlKey || event.metaKey || event.altKey) {
        return;
      }
      if (isEditableTarget(event.target)) {
        return;
      }

      if (event.key === "Escape") {
        const consumed = onEscape?.() ?? false;
        if (!consumed && activeIndex !== null) {
          onActiveIndexChange(null);
        }
        return;
      }

      if (event.key === "?") {
        event.preventDefault();
        onToggleHelp();
        return;
      }

      if (event.key === "/") {
        event.preventDefault();
        onJumpToFilters();
        return;
      }

      if (event.key === "r" && onRevealOrRefresh) {
        event.preventDefault();
        onRevealOrRefresh();
        return;
      }

      if (itemCount === 0) {
        return;
      }

      if (event.key === "j") {
        event.preventDefault();
        const next = activeIndex === null ? 0 : Math.min(itemCount - 1, activeIndex + 1);
        onActiveIndexChange(next);
        return;
      }

      if (event.key === "k") {
        event.preventDefault();
        const next = activeIndex === null ? 0 : Math.max(0, activeIndex - 1);
        onActiveIndexChange(next);
        return;
      }

      if (event.key === "Enter" && activeIndex !== null) {
        event.preventDefault();
        onOpenActive();
      }
    }

    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [
    activeIndex,
    disabled,
    itemCount,
    onActiveIndexChange,
    onEscape,
    onJumpToFilters,
    onOpenActive,
    onRevealOrRefresh,
    onToggleHelp,
  ]);
}
