import type { ReactNode } from "react";
import { Link } from "react-router-dom";
import { ArrowLeftIcon } from "./Icons";

export function Field({
  label,
  hint,
  htmlFor,
  error,
  optional,
  children,
}: {
  label: string;
  hint?: ReactNode;
  htmlFor: string;
  error?: string | null;
  optional?: boolean;
  children: ReactNode;
}) {
  return (
    <div className="field">
      <label className="field-label" htmlFor={htmlFor}>
        {label}
        {optional ? <span className="ml-2 font-normal text-ink-faint">Optional</span> : null}
      </label>
      {hint ? (
        <p className="field-hint" id={`${htmlFor}-hint`}>
          {hint}
        </p>
      ) : null}
      {children}
      {error ? (
        <p className="text-sm font-medium text-clay" id={`${htmlFor}-error`} role="alert">
          {error}
        </p>
      ) : null}
    </div>
  );
}

export function PageHeader({
  eyebrow,
  title,
  description,
  backTo,
  backLabel = "Back",
}: {
  eyebrow?: string;
  title: string;
  description?: ReactNode;
  backTo?: string;
  backLabel?: string;
}) {
  return (
    <header className="mb-8">
      {backTo ? (
        <Link
          to={backTo}
          className="mb-5 inline-flex min-h-11 items-center gap-2 text-sm font-medium text-ink-soft hover:text-teal-deep"
        >
          <ArrowLeftIcon className="h-4 w-4" />
          {backLabel}
        </Link>
      ) : null}
      {eyebrow ? <p className="eyebrow mb-2">{eyebrow}</p> : null}
      <h1 className="display-title">{title}</h1>
      {description ? <p className="muted mt-3 max-w-2xl">{description}</p> : null}
    </header>
  );
}
