import type { ReactNode } from "react";

export function EmptyState({
  icon,
  title,
  children,
  action,
}: {
  icon?: ReactNode;
  title: string;
  children?: ReactNode;
  action?: ReactNode;
}) {
  return (
    <div className="rounded-xl2 border border-dashed border-paper-line bg-paper-raised/60 px-6 py-10 text-center">
      {icon ? <div className="mx-auto mb-4 flex h-12 w-12 items-center justify-center rounded-full bg-teal-soft text-teal">{icon}</div> : null}
      <h2 className="text-lg font-semibold text-ink">{title}</h2>
      {children ? <div className="muted mx-auto mt-2 max-w-md">{children}</div> : null}
      {action ? <div className="mt-6 flex flex-wrap justify-center gap-3">{action}</div> : null}
    </div>
  );
}

export function InlineMessage({
  tone = "info",
  title,
  children,
}: {
  tone?: "info" | "warning" | "danger";
  title: string;
  children?: ReactNode;
}) {
  const styles = {
    info: "border-teal-line bg-teal-soft text-teal-deep",
    warning: "border-[#e4d3b4] bg-[#faf3e5] text-[#6d5525]",
    danger: "border-[#e3c9bf] bg-clay-soft text-[#7c3a27]",
  }[tone];
  return (
    <div className={`rounded-xl border px-4 py-3.5 ${styles}`} role={tone === "danger" ? "alert" : "status"}>
      <p className="text-sm font-semibold">{title}</p>
      {children ? <div className="mt-1 text-sm leading-relaxed">{children}</div> : null}
    </div>
  );
}
