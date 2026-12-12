import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { MemoryEngine } from "../engine/engine";
import type {
  Location,
  LocationDraft,
  MemoryData,
  PhotoContext,
  ObjectRecord,
  Placement,
  RecallResult,
  RememberDraft,
} from "../engine/types";
import { IndexedDbRepository } from "../storage/indexedDb";
import { emptyMemoryData } from "../storage/repository";

interface MemoryContextValue {
  data: MemoryData;
  ready: boolean;
  loadError: string | null;
  engine: MemoryEngine;
  refresh: () => Promise<void>;
  teachLocation: (draft: LocationDraft) => Promise<Location>;
  renameLocation: (id: string, name: string) => Promise<Location>;
  setLocationCover: (id: string, photo: PhotoContext) => Promise<Location>;
  removeLocationCover: (id: string) => Promise<Location>;
  deleteLocation: (id: string) => Promise<{ locations: number; placements: number }>;
  remember: (draft: RememberDraft) => Promise<{ object: ObjectRecord; placement: Placement }>;
  correctPlacement: (id: string, changes: { locationId?: string; note?: string }) => Promise<Placement>;
  deletePlacement: (id: string) => Promise<void>;
  forgetObject: (id: string) => Promise<{ placements: number }>;
  updateObject: (id: string, changes: { name: string; aliases: string[] }) => Promise<ObjectRecord>;
  recall: (query: string) => Promise<RecallResult>;
  clearAll: () => Promise<void>;
  notify: (message: string) => void;
}

const MemoryContext = createContext<MemoryContextValue | null>(null);

export function MemoryProvider({ children }: { children: ReactNode }) {
  const engine = useMemo(() => new MemoryEngine(new IndexedDbRepository()), []);
  const [data, setData] = useState<MemoryData>(emptyMemoryData);
  const [ready, setReady] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const noticeTimer = useRef<number | null>(null);

  const refresh = useCallback(async () => {
    try {
      const snapshot = await engine.snapshot();
      setData(snapshot);
      setLoadError(null);
    } catch (error) {
      setLoadError(error instanceof Error ? error.message : "Local memories could not be read.");
    } finally {
      setReady(true);
    }
  }, [engine]);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  const notify = useCallback((message: string) => {
    setNotice(message);
    if (noticeTimer.current) window.clearTimeout(noticeTimer.current);
    noticeTimer.current = window.setTimeout(() => setNotice(null), 5000);
  }, []);

  useEffect(() => {
    return () => {
      if (noticeTimer.current) window.clearTimeout(noticeTimer.current);
    };
  }, []);

  const value = useMemo<MemoryContextValue>(() => {
    const after = async <T,>(operation: () => Promise<T>): Promise<T> => {
      const result = await operation();
      await refresh();
      return result;
    };

    return {
      data,
      ready,
      loadError,
      engine,
      refresh,
      teachLocation: (draft) => after(() => engine.teachLocation(draft)),
      renameLocation: (id, name) => after(() => engine.renameLocation(id, name)),
      setLocationCover: (id, photo) => after(() => engine.setLocationCover(id, photo)),
      removeLocationCover: (id) => after(() => engine.removeLocationCover(id)),
      deleteLocation: (id) => after(() => engine.deleteLocation(id)),
      remember: (draft) => after(() => engine.remember(draft)),
      correctPlacement: (id, changes) => after(() => engine.correctPlacement(id, changes)),
      deletePlacement: (id) => after(() => engine.deletePlacement(id)),
      forgetObject: (id) => after(() => engine.forgetObject(id)),
      updateObject: (id, changes) => after(() => engine.updateObject(id, changes)),
      recall: (query) => engine.recall(query),
      clearAll: async () => {
        await engine.clearAll();
        await refresh();
      },
      notify,
    };
  }, [data, engine, loadError, notify, ready, refresh]);

  return (
    <MemoryContext.Provider value={value}>
      {children}
      <div aria-live="polite" className="pointer-events-none fixed inset-x-0 bottom-24 z-50 flex justify-center px-4 sm:bottom-8">
        {notice ? (
          <div className="pointer-events-auto flex items-center gap-2 rounded-full bg-ink px-5 py-3 text-sm font-medium text-paper shadow-lift">
            <span aria-hidden="true" className="text-teal-line">✓</span>
            {notice}
          </div>
        ) : null}
      </div>
    </MemoryContext.Provider>
  );
}

export function useMemory(): MemoryContextValue {
  const context = useContext(MemoryContext);
  if (!context) throw new Error("useMemory must be used inside MemoryProvider");
  return context;
}
