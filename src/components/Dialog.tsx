import { useEffect, useId, useRef, type ReactNode } from "react";

interface DialogProps {
  open: boolean;
  onClose: () => void;
  title: string;
  description?: string;
  children?: ReactNode;
  footer?: ReactNode;
  tone?: "default" | "danger";
}

/**
 * Native <dialog> gives focus trapping, Escape handling and a proper
 * accessibility tree without a custom implementation.
 */
export function Dialog({ open, onClose, title, description, children, footer, tone = "default" }: DialogProps) {
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const descriptionId = useId();

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) {
      dialog.showModal();
    } else if (!open && dialog.open) {
      dialog.close();
    }
  }, [open]);

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    const handleClose = () => onClose();
    dialog.addEventListener("close", handleClose);
    return () => dialog.removeEventListener("close", handleClose);
  }, [onClose]);

  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      aria-describedby={description ? descriptionId : undefined}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
      onClick={(event) => {
        if (event.target === ref.current) onClose();
      }}
      className="m-auto w-[min(94vw,32rem)] rounded-xl2 border border-paper-line bg-paper-raised p-0 text-ink shadow-lift"
    >
      <div className="p-6 sm:p-7">
        <h2 id={titleId} className="font-display text-2xl leading-tight text-ink">
          {title}
        </h2>
        {description ? (
          <p id={descriptionId} className={`mt-3 text-[0.95rem] leading-relaxed ${tone === "danger" ? "text-clay" : "text-ink-soft"}`}>
            {description}
          </p>
        ) : null}
        {children ? <div className="mt-5">{children}</div> : null}
      </div>
      {footer ? (
        <div className="flex flex-col-reverse gap-3 border-t border-paper-line bg-paper px-6 py-5 sm:flex-row sm:justify-end sm:px-7">
          {footer}
        </div>
      ) : null}
    </dialog>
  );
}
