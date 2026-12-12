package com.memento.local.data;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MigrationImporterTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** Minimal in-memory MemoryStore test double for JVM unit verification. */
    private static final class InMemoryStore implements MemoryStore {
        private final Map<String, MemoryModels.LocationRecord> locs = new LinkedHashMap<>();
        private final Map<String, MemoryModels.ObjectRecord> objs = new LinkedHashMap<>();
        private final Map<String, MemoryModels.PlacementRecord> pls = new LinkedHashMap<>();

        @Override
        public MemoryModels.MemorySnapshot loadSnapshot() {
            return new MemoryModels.MemorySnapshot(
                    new ArrayList<>(locs.values()),
                    new ArrayList<>(objs.values()),
                    new ArrayList<>(pls.values()));
        }

        @Override
        public MemoryModels.LocationRecord createLocation(
                String name, MemoryModels.LocationKind kind, String parentId, MemoryModels.PlaceCover cover) {
            throw new UnsupportedOperationException("not needed in migration test");
        }

        @Override
        public MemoryModels.LocationRecord updateLocation(
                String locationId, String newName, MemoryModels.LocationKind newKind, String newParentId) {
            throw new UnsupportedOperationException("not needed in migration test");
        }

        @Override
        public void setLocationCover(String locationId, MemoryModels.PlaceCover cover) {
            throw new UnsupportedOperationException("not needed in migration test");
        }

        @Override
        public void deleteLocation(String locationId) {
            throw new UnsupportedOperationException("not needed in migration test");
        }

        @Override
        public MemoryModels.PlacementRecord recordPlacement(
                String objectName, String existingObjectId, List<String> aliases,
                String locationId, String note, String provenance, MemoryModels.PhotoContext photo) {
            throw new UnsupportedOperationException("not needed in migration test");
        }

        @Override
        public void updateObject(String objectId, String newName, List<String> aliases) {
            throw new UnsupportedOperationException("not needed in migration test");
        }

        @Override
        public void deletePlacement(String placementId) {
            throw new UnsupportedOperationException("not needed in migration test");
        }

        @Override
        public void deleteObject(String objectId) {
            throw new UnsupportedOperationException("not needed in migration test");
        }

        @Override
        public void clearAll() {
            locs.clear();
            objs.clear();
            pls.clear();
        }

        @Override
        public void importLegacyAtomically(
                List<MemoryModels.LocationRecord> locations,
                List<MemoryModels.ObjectRecord> objects,
                List<MemoryModels.PlacementRecord> placements) {
            for (MemoryModels.LocationRecord l : locations) locs.putIfAbsent(l.id, l);
            for (MemoryModels.ObjectRecord o : objects) objs.putIfAbsent(o.id, o);
            for (MemoryModels.PlacementRecord p : placements) pls.putIfAbsent(p.id, p);
        }
    }

    private static String sampleJpegDataUrl(int byteLen) {
        byte[] raw = new byte[Math.max(16, byteLen)];
        raw[0] = (byte) 0xFF;
        raw[1] = (byte) 0xD8;
        raw[2] = (byte) 0xFF;
        raw[3] = (byte) 0xE0;
        raw[raw.length - 2] = (byte) 0xFF;
        raw[raw.length - 1] = (byte) 0xD9;
        return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(raw);
    }

    private static String sampleWebpDataUrl(int byteLen) {
        byte[] raw = new byte[Math.max(20, byteLen)];
        raw[0] = 'R'; raw[1] = 'I'; raw[2] = 'F'; raw[3] = 'F';
        raw[8] = 'W'; raw[9] = 'E'; raw[10] = 'B'; raw[11] = 'P';
        return "data:image/webp;base64," + Base64.getEncoder().encodeToString(raw);
    }

    private static String buildRealisticLegacyDump() throws Exception {
        JSONObject coverPhoto = new JSONObject()
                .put("dataUrl", sampleJpegDataUrl(512))
                .put("mimeType", "image/jpeg")
                .put("width", 480)
                .put("height", 640)
                .put("capturedAt", "2026-10-01T10:05:00Z");

        JSONObject placementPhoto = new JSONObject()
                .put("dataUrl", sampleWebpDataUrl(640))
                .put("mimeType", "image/webp")
                .put("width", 640)
                .put("height", 480)
                .put("capturedAt", "2026-10-02T08:00:00Z");

        // Place 1: legacy v1 no-cover place (cover omitted)
        JSONObject bedroom = new JSONObject()
                .put("id", "11111111-1111-4111-8111-111111111111")
                .put("name", "Bedroom")
                .put("kind", "room")
                .put("parentId", JSONObject.NULL)
                .put("createdAt", "2026-10-01T10:00:00Z")
                .put("updatedAt", "2026-10-01T10:00:00Z");

        // Place 2: child place with confirmed cover photo
        JSONObject studyTable = new JSONObject()
                .put("id", "22222222-2222-4222-8222-222222222222")
                .put("name", "Study Table")
                .put("kind", "furniture")
                .put("parentId", "11111111-1111-4111-8111-111111111111")
                .put("createdAt", "2026-10-01T10:05:00Z")
                .put("updatedAt", "2026-10-01T10:05:00Z")
                .put("cover", new JSONObject()
                        .put("photo", coverPhoto)
                        .put("confirmedAt", "2026-10-01T10:05:30Z"));

        JSONObject keysObj = new JSONObject()
                .put("id", "33333333-3333-4333-8333-333333333333")
                .put("name", "Keys")
                .put("aliases", new JSONArray(new String[]{"House Keys", "Silver Keys"}))
                .put("createdAt", "2026-10-01T10:10:00Z")
                .put("updatedAt", "2026-10-02T08:00:00Z");

        JSONObject pl1 = new JSONObject()
                .put("id", "44444444-4444-4444-8444-444444444444")
                .put("objectId", "33333333-3333-4333-8333-333333333333")
                .put("locationId", "11111111-1111-4111-8111-111111111111")
                .put("note", "By lamp")
                .put("recordedAt", "2026-10-01T10:10:00Z")
                .put("provenance", "form");

        JSONObject pl2 = new JSONObject()
                .put("id", "55555555-5555-4555-8555-555555555555")
                .put("objectId", "33333333-3333-4333-8333-333333333333")
                .put("locationId", "22222222-2222-4222-8222-222222222222")
                .put("note", "Next to notebook")
                .put("recordedAt", "2026-10-02T08:00:00Z")
                .put("provenance", "command")
                .put("photo", placementPhoto);

        return new JSONObject()
                .put("locations", new JSONArray().put(bedroom).put(studyTable))
                .put("objects", new JSONArray().put(keysObj))
                .put("placements", new JSONArray().put(pl1).put(pl2))
                .toString();
    }

    @Test
    public void importsLegacyDumpWithNoCoverPlacesPhotosAndIsIdempotent() throws Exception {
        File photosDir = tmp.newFolder("photos");
        PhotoStore photoStore = new PhotoStore(photosDir);
        InMemoryStore store = new InMemoryStore();
        String dump = buildRealisticLegacyDump();

        MigrationImporter.ValidationResult first = MigrationImporter.importAndValidate(dump, store, photoStore);
        assertTrue(first.error, first.ok);
        assertEquals(2, first.locationsCount);
        assertEquals(1, first.objectsCount);
        assertEquals(2, first.placementsCount);
        assertEquals(2, first.photosCount);

        MemoryModels.MemorySnapshot snap = store.loadSnapshot();
        assertEquals(2, snap.locations.size());
        assertNull(snap.findLocation("11111111-1111-4111-8111-111111111111").cover);
        MemoryModels.LocationRecord child = snap.findLocation("22222222-2222-4222-8222-222222222222");
        assertNotNull(child.cover);
        assertEquals("Bedroom → Study Table", snap.locationPath(child.id));
        assertTrue(photoStore.existsWithBytes(child.cover.photo.fileName, 512));

        MemoryModels.ObjectRecord obj = snap.findObject("33333333-3333-4333-8333-333333333333");
        assertEquals(2, obj.aliases.size());
        assertEquals(2, snap.objectPlacements(obj.id).size());
        assertEquals("55555555-5555-4555-8555-555555555555", snap.latestPlacement(obj.id).id);
        assertTrue(photoStore.existsWithBytes(snap.latestPlacement(obj.id).photo.fileName, 640));

        // Re-running import must be idempotent: zero duplicates, zero extra photo files written
        int filesBefore = photosDir.listFiles().length;
        MigrationImporter.ValidationResult second = MigrationImporter.importAndValidate(dump, store, photoStore);
        assertTrue(second.error, second.ok);
        assertEquals(2, store.loadSnapshot().locations.size());
        assertEquals(1, store.loadSnapshot().objects.size());
        assertEquals(2, store.loadSnapshot().placements.size());
        assertEquals(filesBefore, photosDir.listFiles().length);
    }

    @Test
    public void rejectsOversizedOrCorruptPhotosWithoutLeavingOrphanFiles() throws Exception {
        File photosDir = tmp.newFolder("photos-reject");
        PhotoStore photoStore = new PhotoStore(photosDir);
        InMemoryStore store = new InMemoryStore();

        // > 96 KiB photo
        JSONObject oversized = new JSONObject()
                .put("dataUrl", sampleJpegDataUrl(MemoryModels.MAX_PHOTO_BYTES + 100))
                .put("mimeType", "image/jpeg")
                .put("width", 640)
                .put("height", 480)
                .put("capturedAt", "2026-10-01T10:00:00Z");
        JSONObject loc = new JSONObject()
                .put("id", "loc-bad")
                .put("name", "Hallway")
                .put("kind", "room")
                .put("createdAt", "2026-10-01T10:00:00Z")
                .put("cover", new JSONObject().put("photo", oversized).put("confirmedAt", "2026-10-01T10:00:00Z"));
        String badSizeDump = new JSONObject()
                .put("locations", new JSONArray().put(loc))
                .put("objects", new JSONArray())
                .put("placements", new JSONArray())
                .toString();

        MigrationImporter.ValidationResult r1 = MigrationImporter.importAndValidate(badSizeDump, store, photoStore);
        assertFalse(r1.ok);
        assertEquals(0, store.loadSnapshot().locations.size());
        assertEquals(0, photosDir.listFiles().length);

        // > 640 px photo
        JSONObject badDims = new JSONObject()
                .put("dataUrl", sampleJpegDataUrl(256))
                .put("mimeType", "image/jpeg")
                .put("width", 800)
                .put("height", 600)
                .put("capturedAt", "2026-10-01T10:00:00Z");
        loc.put("cover", new JSONObject().put("photo", badDims).put("confirmedAt", "2026-10-01T10:00:00Z"));
        MigrationImporter.ValidationResult r2 = MigrationImporter.importAndValidate(
                new JSONObject().put("locations", new JSONArray().put(loc))
                        .put("objects", new JSONArray()).put("placements", new JSONArray()).toString(),
                store, photoStore);
        assertFalse(r2.ok);
        assertEquals(0, photosDir.listFiles().length);

        // Corrupt magic bytes (not real JPEG)
        String fakeJpeg = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString("not-a-jpeg-file".getBytes());
        JSONObject badSig = new JSONObject()
                .put("dataUrl", fakeJpeg)
                .put("mimeType", "image/jpeg")
                .put("width", 320)
                .put("height", 240)
                .put("capturedAt", "2026-10-01T10:00:00Z");
        loc.put("cover", new JSONObject().put("photo", badSig).put("confirmedAt", "2026-10-01T10:00:00Z"));
        MigrationImporter.ValidationResult r3 = MigrationImporter.importAndValidate(
                new JSONObject().put("locations", new JSONArray().put(loc))
                        .put("objects", new JSONArray()).put("placements", new JSONArray()).toString(),
                store, photoStore);
        assertFalse(r3.ok);
        assertEquals(0, photosDir.listFiles().length);
    }
}
