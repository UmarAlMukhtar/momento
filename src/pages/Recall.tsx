import { useEffect, useRef, useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { PageHeader } from "../components/Fields";
import { CommandIcon, MapPinIcon, SearchIcon, ShieldIcon } from "../components/Icons";
import { RecallAnswer } from "../components/RecallAnswer";
import type { RecallResult } from "../engine/types";
import { useConsumedPrefill } from "../lib/navigation";
import { useMemory } from "../state/MemoryProvider";

export function Recall() {
  const { data, recall } = useMemory();
  const prefill = useConsumedPrefill("recall");
  const [query, setQuery] = useState(prefill?.query ?? "");
  const [result, setResult] = useState<RecallResult | null>(null);
  const [busy, setBusy] = useState(false);
  const inputRef = useRef<HTMLInputElement>(null);

  async function ask(text: string) {
    const cleaned = text.trim();
    if (!cleaned) return;
    setBusy(true);
    try {
      setResult(await recall(cleaned));
    } finally {
      setBusy(false);
    }
  }

  useEffect(() => {
    if (prefill?.query) void ask(prefill.query);
    // Prefill is consumed once and is null after a reload or direct visit.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [prefill]);

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    void ask(query);
  }

  function askAbout(name: string) {
    const text = `Where are my ${name.toLowerCase()}?`;
    setQuery(text);
    void ask(text);
    inputRef.current?.focus();
  }

  const quickObjects = data.objects.slice().sort((a, b) => a.name.localeCompare(b.name)).slice(0, 6);

  return (
    <div className="mx-auto max-w-5xl">
      <PageHeader
        backTo="/"
        backLabel="Home"
        eyebrow="Step three"
        title="Recall a location"
        description="Ask in your own words. The answer is the last place you confirmed — with its time, source and uncertainty made clear."
      />

      <form onSubmit={handleSubmit} className="card p-5 sm:p-6" role="search">
        <label htmlFor="recall-query" className="field-label">
          Where is it?
        </label>
        <div className="mt-2 flex flex-col gap-3 sm:flex-row">
          <div className="relative flex-1">
            <SearchIcon className="pointer-events-none absolute left-4 top-1/2 h-5 w-5 -translate-y-1/2 text-ink-faint" />
            <input
              ref={inputRef}
              id="recall-query"
              className="input pl-12 text-lg"
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              placeholder="Where are my keys?"
              autoComplete="off"
              enterKeyHint="search"
            />
          </div>
          <button type="submit" className="btn-primary sm:min-w-32" disabled={busy || !query.trim()}>
            {busy ? "Looking…" : "Ask"}
          </button>
        </div>
        <p className="field-hint mt-2">
          Use the object’s name or any alias you saved. Full questions and short phrases both work.
        </p>

        {quickObjects.length > 0 ? (
          <div className="mt-4 flex flex-wrap items-center gap-2">
            <span className="text-[0.7rem] font-bold uppercase tracking-[0.12em] text-ink-faint">
              Ask about
            </span>
            {quickObjects.map((object) => (
              <button key={object.id} type="button" className="chip" onClick={() => askAbout(object.name)}>
                {object.name}
              </button>
            ))}
          </div>
        ) : null}
      </form>

      <div className="mt-6" aria-live="polite">
        {result ? (
          <RecallAnswer result={result} onPickCandidate={askAbout} />
        ) : (
          <div className="rounded-xl2 border border-dashed border-paper-line bg-paper-raised/50 px-5 py-8 text-center">
            <p className="font-display text-xl font-bold tracking-[-0.02em] text-ink-soft">
              No question asked yet.
            </p>
            <p className="muted mt-1">
              Try “Where are my keys?” — Memento will look only at the memories saved in this
              browser.
            </p>
          </div>
        )}
      </div>

      <section aria-labelledby="recall-help" className="mt-10 border-t border-paper-line pt-7">
        <div className="mb-4 flex flex-wrap items-end justify-between gap-3">
          <div>
            <p className="eyebrow">After the answer</p>
            <h2 id="recall-help" className="section-title mt-1">
              Reading it honestly
            </h2>
          </div>
          <p className="text-sm text-ink-muted">Help, not a substitute for the result.</p>
        </div>
        <div className="grid gap-4 sm:grid-cols-3">
          <div className="card p-5">
            <ShieldIcon className="h-5 w-5 text-teal" />
            <p className="mt-3 font-semibold text-ink">A memory, not live</p>
            <p className="mt-1 text-sm leading-relaxed text-ink-muted">
              Every answer shows the last <em>confirmed</em> placement and its timestamp. Memento
              cannot see the present, so it never claims the object is there now.
            </p>
          </div>
          <div className="card p-5">
            <MapPinIcon className="h-5 w-5 text-teal" />
            <p className="mt-3 font-semibold text-ink">If it has moved</p>
            <p className="mt-1 text-sm leading-relaxed text-ink-muted">
              Save a new placement. Recall returns the newest one, and earlier placements stay in
              the object’s history.
            </p>
            <Link to="/remember" className="btn-secondary mt-4 w-full">
              Remember a new location
            </Link>
          </div>
          <div className="card p-5">
            <CommandIcon className="h-5 w-5 text-teal" />
            <p className="mt-3 font-semibold text-ink">Prefer typing commands?</p>
            <p className="mt-1 text-sm leading-relaxed text-ink-muted">
              “Where are my keys?” works in the command box too, alongside teaching and forgetting.
            </p>
            <Link to="/command" className="btn-quiet mt-3 w-full justify-start">
              Open the command box →
            </Link>
          </div>
        </div>
      </section>
    </div>
  );
}
