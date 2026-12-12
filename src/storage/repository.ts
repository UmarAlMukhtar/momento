/**
 * Storage boundary. The engine only knows this interface, so it can be tested
 * in memory and later backed by another local store without touching domain
 * logic. The browser implementation below never leaves the device.
 */

import type { MemoryData } from "../engine/types";

export interface MemoryRepository {
  read(): Promise<MemoryData>;
  write(data: MemoryData): Promise<void>;
  clear(): Promise<void>;
}

export function emptyMemoryData(): MemoryData {
  return { locations: [], objects: [], placements: [] };
}

export class InMemoryRepository implements MemoryRepository {
  private data: MemoryData = emptyMemoryData();

  async read(): Promise<MemoryData> {
    return structuredClone(this.data);
  }

  async write(data: MemoryData): Promise<void> {
    this.data = structuredClone(data);
  }

  async clear(): Promise<void> {
    this.data = emptyMemoryData();
  }
}
