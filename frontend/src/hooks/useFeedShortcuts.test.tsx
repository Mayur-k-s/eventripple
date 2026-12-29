import { fireEvent, render } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { useFeedShortcuts, type UseFeedShortcutsOptions } from "./useFeedShortcuts";

function Harness(props: UseFeedShortcutsOptions) {
  useFeedShortcuts(props);
  return (
    <div>
      <input aria-label="search" />
      <div contentEditable suppressContentEditableWarning data-testid="editable" />
    </div>
  );
}

describe("useFeedShortcuts", () => {
  it("handles j/k navigation, Enter, r, /, ?, and Escape", () => {
    const onActiveIndexChange = vi.fn();
    const onOpenActive = vi.fn();
    const onRevealOrRefresh = vi.fn();
    const onJumpToFilters = vi.fn();
    const onToggleHelp = vi.fn();

    const { rerender } = render(
      <Harness
        itemCount={3}
        activeIndex={null}
        onActiveIndexChange={onActiveIndexChange}
        onOpenActive={onOpenActive}
        onRevealOrRefresh={onRevealOrRefresh}
        onJumpToFilters={onJumpToFilters}
        onToggleHelp={onToggleHelp}
      />,
    );

    fireEvent.keyDown(window, { key: "j" });
    expect(onActiveIndexChange).toHaveBeenLastCalledWith(0);

    fireEvent.keyDown(window, { key: "k" });
    expect(onActiveIndexChange).toHaveBeenLastCalledWith(0);

    rerender(
      <Harness
        itemCount={3}
        activeIndex={1}
        onActiveIndexChange={onActiveIndexChange}
        onOpenActive={onOpenActive}
        onRevealOrRefresh={onRevealOrRefresh}
        onJumpToFilters={onJumpToFilters}
        onToggleHelp={onToggleHelp}
      />,
    );

    fireEvent.keyDown(window, { key: "j" });
    expect(onActiveIndexChange).toHaveBeenLastCalledWith(2);

    fireEvent.keyDown(window, { key: "k" });
    expect(onActiveIndexChange).toHaveBeenLastCalledWith(0);

    fireEvent.keyDown(window, { key: "Enter" });
    expect(onOpenActive).toHaveBeenCalledTimes(1);

    fireEvent.keyDown(window, { key: "r" });
    expect(onRevealOrRefresh).toHaveBeenCalledTimes(1);

    fireEvent.keyDown(window, { key: "/" });
    expect(onJumpToFilters).toHaveBeenCalledTimes(1);

    fireEvent.keyDown(window, { key: "?" });
    expect(onToggleHelp).toHaveBeenCalledTimes(1);

    fireEvent.keyDown(window, { key: "Escape" });
    expect(onActiveIndexChange).toHaveBeenLastCalledWith(null);
  });

  it("ignores editable controls, modifier keys, disabled state, and empty lists", () => {
    const onActiveIndexChange = vi.fn();
    const onOpenActive = vi.fn();
    const onJumpToFilters = vi.fn();
    const onToggleHelp = vi.fn();
    const onEscape = vi.fn(() => true);

    const { getByLabelText, rerender } = render(
      <Harness
        itemCount={0}
        activeIndex={null}
        onActiveIndexChange={onActiveIndexChange}
        onOpenActive={onOpenActive}
        onJumpToFilters={onJumpToFilters}
        onToggleHelp={onToggleHelp}
        onEscape={onEscape}
      />,
    );

    fireEvent.keyDown(getByLabelText("search"), { key: "j" });
    fireEvent.keyDown(window, { key: "j", ctrlKey: true });
    fireEvent.keyDown(window, { key: "j" });
    expect(onActiveIndexChange).not.toHaveBeenCalled();

    fireEvent.keyDown(window, { key: "Escape" });
    expect(onEscape).toHaveBeenCalledTimes(1);

    rerender(
      <Harness
        itemCount={2}
        activeIndex={0}
        disabled
        onActiveIndexChange={onActiveIndexChange}
        onOpenActive={onOpenActive}
        onJumpToFilters={onJumpToFilters}
        onToggleHelp={onToggleHelp}
      />,
    );
    fireEvent.keyDown(window, { key: "j" });
    expect(onActiveIndexChange).not.toHaveBeenCalled();
  });
});
