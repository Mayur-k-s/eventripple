import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { ShortcutsDialog } from "./ShortcutsDialog";

describe("ShortcutsDialog", () => {
  it("lists all feed shortcuts and closes via Escape, close button, and backdrop", async () => {
    const onClose = vi.fn();
    const user = userEvent.setup();
    render(<ShortcutsDialog onClose={onClose} />);

    expect(screen.getByRole("dialog")).toHaveTextContent("Keyboard shortcuts");
    expect(screen.getByText("Select next event")).toBeInTheDocument();
    expect(screen.getByText("Jump to History filters")).toBeInTheDocument();

    await user.click(screen.getByRole("dialog"));
    expect(onClose).not.toHaveBeenCalled();

    await user.keyboard("a");
    expect(onClose).not.toHaveBeenCalled();

    await user.keyboard("{Escape}");
    expect(onClose).toHaveBeenCalledTimes(1);

    await user.click(screen.getByRole("button", { name: "Close shortcuts help" }));
    expect(onClose).toHaveBeenCalledTimes(2);

    await user.click(screen.getByRole("dialog").parentElement!);
    expect(onClose).toHaveBeenCalledTimes(3);
  });
});
