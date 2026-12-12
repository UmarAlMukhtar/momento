/**
 * IndexedDB repository.
 *
 * All personal memories live in one local object store inside this browser
 * profile. No request, beacon or socket is used to store or sync them.
 */

import type { MemoryData } from "../engine/types";
import { isValidPhoto } from "../engine/photo";
import { emptyMemoryData, type MemoryRepository } from "./repository";

const DB_NAME = "memento";
const DB_VERSION = 1;
const STORE = "memory";
const DATA_KEY = "all";

function requestToPromise<T>(request: IDBRequest<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error ?? new Error("IndexedDB request failed"));
  });
}

function openDatabase(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === "undefined") {
      reject(new Error("IndexedDB is unavailable in this browser."));
      return;
    }
    const request = indexedDB.open(DB_NAME, DB_VERSION);
    request.onupgradeneeded = () => {
      const db = request.result;
      if (!db.objectStoreNames.contains(STORE)) {
        db.createObjectStore(STORE);
      }
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error ?? new Error("Could not open local storage"));
    request.onblocked = () => reject(new Error("Local storage is blocked by another tab."));
  });
}

function sanitize(data: MemoryData | undefined): MemoryData {
  if (!data || !Array.isArray(data.locations) || !Array.isArray(data.objects) || !Array.isArray(data.placements)) {
    return emptyMemoryData();
  }
  return {
    ...data,
    locations: data.locations.map((location) =>
      location.cover && (!location.cover.photo || !isValidPhoto(location.cover.photo))
        ? { ...location, cover: undefined }
        : location,
    ),
    placements: data.placements.map((placement) =>
      placement.photo && !isValidPhoto(placement.photo)
        ? { ...placement, photo: undefined }
        : placement,
    ),
  };
}

export class IndexedDbRepository implements MemoryRepository {
  private dbPromise: Promise<IDBDatabase> | null = null;

  private db(): Promise<IDBDatabase> {
    if (!this.dbPromise) this.dbPromise = openDatabase();
    return this.dbPromise;
  }

  async read(): Promise<MemoryData> {
    const db = await this.db();
    const tx = db.transaction(STORE, "readonly");
    const result = await requestToPromise(tx.objectStore(STORE).get(DATA_KEY));
    await new Promise<void>((resolve) => {
      tx.oncomplete = () => resolve();
      tx.onerror = () => resolve();
    });
    return sanitize(result as MemoryData | undefined);
  }

  async write(data: MemoryData): Promise<void> {
    const db = await this.db();
    const tx = db.transaction(STORE, "readwrite");
    tx.objectStore(STORE).put(data, DATA_KEY);
    await new Promise<void>((resolve, reject) => {
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error ?? new Error("Could not save locally"));
      tx.onabort = () => reject(tx.error ?? new Error("Saving was aborted"));
    });
  }

  async clear(): Promise<void> {
    const db = await this.db();
    const tx = db.transaction(STORE, "readwrite");
    tx.objectStore(STORE).delete(DATA_KEY);
    await new Promise<void>((resolve, reject) => {
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error ?? new Error("Could not clear local data"));
      tx.onabort = () => reject(tx.error ?? new Error("Clearing was aborted"));
    });
  }
}
