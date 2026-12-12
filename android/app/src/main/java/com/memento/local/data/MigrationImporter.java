package com.memento.local.data;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java validated importer for legacy v1/v2 IndexedDB dumps
 * (origin https://appassets.androidplatform.net, DB "memento" v1, store "memory", key "all").
 *
 * Guarantees:
 * - Compatible with legacy no-cover places (cover is optional).
 * - Validates every photo's MIME type, magic bytes, dimensions <= 640px, size <= 96 KiB.
 * - Imports atomically and idempotently (re-running does not duplicate UUIDs).
 * - Re-reads native storage after commit and verifies every location ID, parent link,
 *   object ID, alias count, placement ID, and photo file length before reporting success.
 * - Never touches or clears the prior IndexedDB store.
 */
public final class MigrationImporter {
    public static final class ValidationResult {
        public final boolean ok;
        public final int locationsCount;
        public final int objectsCount;
        public final int placementsCount;
        public final int photosCount;
        public final String summary;
        public final String error;

        private ValidationResult(
                boolean ok,
                int locationsCount,
                int objectsCount,
                int placementsCount,
                int photosCount,
                String summary,
                String error) {
            this.ok = ok;
            this.locationsCount = locationsCount;
            this.objectsCount = objectsCount;
            this.placementsCount = placementsCount;
            this.photosCount = photosCount;
            this.summary = summary;
            this.error = error;
        }

        public static ValidationResult success(int locs, int objs, int pls, int photos) {
            String msg = "Verified " + locs + " place(s), " + objs + " object(s), "
                    + pls + " placement(s), and " + photos + " photo(s). Original store kept intact.";
            return new ValidationResult(true, locs, objs, pls, photos, msg, null);
        }

        public static ValidationResult failure(String error) {
            return new ValidationResult(false, 0, 0, 0, 0, "", error);
        }
    }

    private MigrationImporter() {
    }

    public static ValidationResult importAndValidate(
            String rawJson,
            MemoryStore store,
            PhotoStore photoStore) {
        if (rawJson == null || rawJson.trim().isEmpty()) {
            return ValidationResult.failure("Legacy IndexedDB record \"all\" was empty.");
        }

        List<String> writtenPhotoFiles = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(rawJson);
            JSONArray locsArr = root.optJSONArray("locations");
            JSONArray objsArr = root.optJSONArray("objects");
            JSONArray plsArr = root.optJSONArray("placements");
            if (locsArr == null || objsArr == null || plsArr == null) {
                return ValidationResult.failure("Legacy dump is missing locations, objects, or placements arrays.");
            }

            MemoryModels.MemorySnapshot existing = store.loadSnapshot();
            Set<String> existingLocIds = new HashSet<>();
            for (MemoryModels.LocationRecord l : existing.locations) existingLocIds.add(l.id);
            Set<String> existingObjIds = new HashSet<>();
            for (MemoryModels.ObjectRecord o : existing.objects) existingObjIds.add(o.id);
            Set<String> existingPlIds = new HashSet<>();
            for (MemoryModels.PlacementRecord p : existing.placements) existingPlIds.add(p.id);

            List<MemoryModels.LocationRecord> parsedLocations = new ArrayList<>();
            Map<String, Integer> expectedLocationCoverBytes = new HashMap<>();
            int expectedPhotos = 0;

            for (int i = 0; i < locsArr.length(); i++) {
                JSONObject item = locsArr.getJSONObject(i);
                String id = requireNonEmpty(item, "id");
                String name = requireNonEmpty(item, "name");
                MemoryModels.LocationKind kind = MemoryModels.LocationKind.fromWire(item.optString("kind", "other"));
                String parentId = item.isNull("parentId") ? null : item.optString("parentId", null);
                if (parentId != null && parentId.trim().isEmpty()) parentId = null;
                String createdAt = requireNonEmpty(item, "createdAt");
                String updatedAt = item.optString("updatedAt", createdAt);

                MemoryModels.PlaceCover cover = null;
                JSONObject coverObj = item.optJSONObject("cover");
                if (coverObj != null && !coverObj.isNull("photo")) {
                    JSONObject photoObj = coverObj.optJSONObject("photo");
                    if (photoObj != null) {
                        expectedPhotos++;
                        String confirmedAt = coverObj.optString("confirmedAt", updatedAt);
                        MemoryModels.PhotoContext photo = existingLocIds.contains(id)
                                ? existing.findLocation(id).cover != null
                                        ? existing.findLocation(id).cover.photo
                                        : decodeAndWritePhoto(photoObj, photoStore, writtenPhotoFiles)
                                : decodeAndWritePhoto(photoObj, photoStore, writtenPhotoFiles);
                        cover = new MemoryModels.PlaceCover(photo, confirmedAt);
                        expectedLocationCoverBytes.put(id, photo.bytes);
                    }
                }

                parsedLocations.add(new MemoryModels.LocationRecord(
                        id, name, kind, parentId, createdAt, updatedAt, cover));
            }

            List<MemoryModels.ObjectRecord> parsedObjects = new ArrayList<>();
            for (int i = 0; i < objsArr.length(); i++) {
                JSONObject item = objsArr.getJSONObject(i);
                String id = requireNonEmpty(item, "id");
                String name = requireNonEmpty(item, "name");
                String createdAt = requireNonEmpty(item, "createdAt");
                String updatedAt = item.optString("updatedAt", createdAt);
                List<String> aliases = new ArrayList<>();
                JSONArray aliasesArr = item.optJSONArray("aliases");
                if (aliasesArr != null) {
                    for (int a = 0; a < aliasesArr.length(); a++) {
                        String alias = aliasesArr.optString(a, "").trim();
                        if (!alias.isEmpty()) aliases.add(alias);
                    }
                }
                parsedObjects.add(new MemoryModels.ObjectRecord(id, name, aliases, createdAt, updatedAt));
            }

            List<MemoryModels.PlacementRecord> parsedPlacements = new ArrayList<>();
            Map<String, Integer> expectedPlacementPhotoBytes = new HashMap<>();
            for (int i = 0; i < plsArr.length(); i++) {
                JSONObject item = plsArr.getJSONObject(i);
                String id = requireNonEmpty(item, "id");
                String objectId = requireNonEmpty(item, "objectId");
                String locationId = requireNonEmpty(item, "locationId");
                String note = item.optString("note", "");
                String recordedAt = requireNonEmpty(item, "recordedAt");
                String provenance = item.optString("provenance", "command");

                MemoryModels.PhotoContext photo = null;
                JSONObject photoObj = item.optJSONObject("photo");
                if (photoObj != null) {
                    expectedPhotos++;
                    MemoryModels.PlacementRecord prior = findPlacement(existing.placements, id);
                    photo = (existingPlIds.contains(id) && prior != null && prior.photo != null)
                            ? prior.photo
                            : decodeAndWritePhoto(photoObj, photoStore, writtenPhotoFiles);
                    expectedPlacementPhotoBytes.put(id, photo.bytes);
                }
                parsedPlacements.add(new MemoryModels.PlacementRecord(
                        id, objectId, locationId, note, recordedAt, provenance, photo));
            }

            // Atomic transactional write.
            store.importLegacyAtomically(parsedLocations, parsedObjects, parsedPlacements);

            // Strict post-write verification against native storage.
            MemoryModels.MemorySnapshot after = store.loadSnapshot();
            for (MemoryModels.LocationRecord expected : parsedLocations) {
                MemoryModels.LocationRecord actual = after.findLocation(expected.id);
                if (actual == null || !expected.name.equals(actual.name)) {
                    throw new IOException("Verification failed for place: " + expected.id);
                }
                if ((expected.parentId == null && actual.parentId != null)
                        || (expected.parentId != null && !expected.parentId.equals(actual.parentId))) {
                    throw new IOException("Verification failed for place hierarchy: " + expected.id);
                }
                Integer expectedCoverSize = expectedLocationCoverBytes.get(expected.id);
                if (expectedCoverSize != null) {
                    if (actual.cover == null || actual.cover.photo == null
                            || !photoStore.existsWithBytes(actual.cover.photo.fileName, expectedCoverSize)) {
                        throw new IOException("Verification failed for place cover photo: " + expected.id);
                    }
                }
            }

            for (MemoryModels.ObjectRecord expected : parsedObjects) {
                MemoryModels.ObjectRecord actual = after.findObject(expected.id);
                if (actual == null || !expected.name.equals(actual.name)
                        || actual.aliases.size() < expected.aliases.size()) {
                    throw new IOException("Verification failed for object: " + expected.id);
                }
            }

            for (MemoryModels.PlacementRecord expected : parsedPlacements) {
                MemoryModels.PlacementRecord actual = findPlacement(after.placements, expected.id);
                if (actual == null
                        || !expected.objectId.equals(actual.objectId)
                        || !expected.locationId.equals(actual.locationId)
                        || !expected.recordedAt.equals(actual.recordedAt)) {
                    throw new IOException("Verification failed for placement: " + expected.id);
                }
                Integer expectedPhotoSize = expectedPlacementPhotoBytes.get(expected.id);
                if (expectedPhotoSize != null) {
                    if (actual.photo == null
                            || !photoStore.existsWithBytes(actual.photo.fileName, expectedPhotoSize)) {
                        throw new IOException("Verification failed for placement photo: " + expected.id);
                    }
                }
            }

            return ValidationResult.success(
                    parsedLocations.size(),
                    parsedObjects.size(),
                    parsedPlacements.size(),
                    expectedPhotos);
        } catch (Exception failed) {
            for (String orphan : writtenPhotoFiles) {
                photoStore.deleteQuietly(orphan);
            }
            return ValidationResult.failure("Migration validation failed: " + failed.getMessage());
        }
    }

    private static MemoryModels.PhotoContext decodeAndWritePhoto(
            JSONObject photoObj,
            PhotoStore photoStore,
            List<String> writtenFiles) throws IOException {
        String dataUrl = photoObj.optString("dataUrl", "");
        String mimeType = photoObj.optString("mimeType", "");
        int width = photoObj.optInt("width", 0);
        int height = photoObj.optInt("height", 0);
        String capturedAt = photoObj.optString("capturedAt", "");
        PhotoStore.DecodedPhoto decoded = PhotoStore.decodeAndValidateDataUrl(dataUrl, mimeType, width, height);
        MemoryModels.PhotoContext stored = photoStore.writeValidatedBytes(
                decoded.bytes, decoded.mimeType, decoded.width, decoded.height, capturedAt);
        writtenFiles.add(stored.fileName);
        return stored;
    }

    private static String requireNonEmpty(JSONObject obj, String field) throws IOException {
        String value = obj.optString(field, "").trim();
        if (value.isEmpty()) throw new IOException("Missing required field: " + field);
        return value;
    }

    private static MemoryModels.PlacementRecord findPlacement(
            List<MemoryModels.PlacementRecord> placements,
            String id) {
        for (MemoryModels.PlacementRecord p : placements) {
            if (id.equals(p.id)) return p;
        }
        return null;
    }
}
