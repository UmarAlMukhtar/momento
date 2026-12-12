package com.memento.local.data;

import java.util.List;

/**
 * Transactional local memory repository contract shared by Android SQLite storage
 * and pure-JVM unit tests.
 */
public interface MemoryStore {
    MemoryModels.MemorySnapshot loadSnapshot();

    MemoryModels.LocationRecord createLocation(
            String name,
            MemoryModels.LocationKind kind,
            String parentId,
            MemoryModels.PlaceCover cover);

    MemoryModels.LocationRecord updateLocation(
            String locationId,
            String newName,
            MemoryModels.LocationKind newKind,
            String newParentId);

    void setLocationCover(String locationId, MemoryModels.PlaceCover cover);

    void deleteLocation(String locationId);

    MemoryModels.PlacementRecord recordPlacement(
            String objectName,
            String existingObjectId,
            List<String> aliases,
            String locationId,
            String note,
            String provenance,
            MemoryModels.PhotoContext photo);

    void updateObject(String objectId, String newName, List<String> aliases);

    void deletePlacement(String placementId);

    void deleteObject(String objectId);

    void clearAll();

    /**
     * Atomically and idempotently imports a validated legacy dump (preserving UUIDs
     * and timestamps). Rolls back completely on any failure.
     */
    void importLegacyAtomically(
            List<MemoryModels.LocationRecord> locations,
            List<MemoryModels.ObjectRecord> objects,
            List<MemoryModels.PlacementRecord> placements);
}
