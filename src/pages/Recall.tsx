import { useEffect, useRef, useState, type FormEvent } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { PageHeader } from "../components/Fields";
import { SearchIcon } from "../components/Icons";
import { RecallAnswer } from "../components/RecallAnswer";
import type { RecallResult } from "../engine/types";
import { useMemory } from "../state/MemoryProvider";

export function Recall() {
  const { data, recall } = useMemory();
  const [searchParams] = useSearchParams();
  const [query, setQuery] = useState(searchParams.get("q") ?? "");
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
    const initial = searchParams.get("q");
    if (initial) {
      setQuery(initial);
      void ask(initial);
    }
    // Only run when the URL question changes.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [searchParams]);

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
    <div>
      <PageHeader
        backTo="/"
        backLabel="Home"
        eyebrow="Step three"
        title="Recall a location"
        description="Ask in your own words. Memento answers with the last place you confirmed, and never pretends it is a live location."
      />

      <div className="grid gap-8 lg:grid-cols-[minmax(0,42rem)_minmax(0,1fr)] lg:gap-12">
        <div>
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
              Use the object’s name or any alias you saved. Full questions and short phrases both
              work.
            </p>

            {quickObjects.length > 0 ? (
              <div className="mt-4 flex flex-wrap items-center gap-2">
                <span className="text-xs font-medium uppercase tracking-[0.12em] text-ink-faint">Ask about</span>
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
              <div className="rounded-xl2 border border-dashed border-paper-line px-5 py-8 text-center">
                <p className="font-display text-xl text-ink-soft">No question asked yet.</p>
                <p className="muted mt-1">
                  Try “Where are my keys?” — Memento will look only at the memories saved in this
                  browser.
                </p>
              </div>
            )}
          </div>
        </div>

        <aside className="space-y-4 lg:pt-2" aria-label="About recall">
          <div className="card p-6">
            <p className="eyebrow">An honest answer</p>
            <p className="mt-3 text-[0.95rem] leading-relaxed text-ink-soft">
              Every answer shows the last <em>confirmed</em> placement, its exact timestamp, and how
              it was recorded. Memento cannot see the present, so it never says an object “is” there
              — only that it was recorded there.
            </p>
          </div>
          <div className="card p-6">
            <p className="eyebrow">If it has moved</p>
            <p className="mt-3 text-[0.95rem] leading-relaxed text-ink-soft">
              Save a new placement when you put something somewhere else. Recall will return the
              newest one, and the earlier placements stay visible in its history.
            </p>
            <Link to="/remember" className="btn-secondary mt-4 w-full">
              Remember a new location
            </Link>
          </div>
          <div className="card p-6">
            <p className="eyebrow">Prefer typing commands?</p>
            <p className="mt-3 text-[0.95rem] leading-relaxed text-ink-soft">
              “Where are my keys?” works in the command box too, alongside teaching and forgetting.
            </p>
            <Link to="/command" className="btn-quiet mt-2 w-full justify-start">
              Open the command box →
            </Link>
          </div>
        </aside>
      </div>
    </div>
  );
}
