package com.memento.local.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Android SQLite implementation of MemoryStore with atomic transactions,
 * cycle protection, duplicate-sibling checks, and private photo lifecycle cleanup.
 */
public final class SqliteMemoryRepository implements MemoryStore {
    private static volatile SqliteMemoryRepository instance;

    private final MemoryDbHelper dbHelper;
    private final PhotoStore photoStore;

    public static SqliteMemoryRepository getInstance(Context context) {
        if (instance == null) {
            synchronized (SqliteMemoryRepository.class) {
                if (instance == null) {
                    Context app = context.getApplicationContext();
                    instance = new SqliteMemoryRepository(new MemoryDbHelper(app), new PhotoStore(app));
                }
            }
        }
        return instance;
    }

    public SqliteMemoryRepository(MemoryDbHelper dbHelper, PhotoStore photoStore) {
        this.dbHelper = dbHelper;
        this.photoStore = photoStore;
    }

    public PhotoStore getPhotoStore() {
        return photoStore;
    }

    /** Stores one locally computed signature for an existing place. */
    public synchronized boolean savePlaceSignature(String locationId, float[] signature) {
        if (locationId == null || locationId.isEmpty() || signature == null
                || signature.length == 0 || signature.length > MemoryDbHelper.MAX_PLACE_SIGNATURE_VALUES) {
            return false;
        }
        ByteBuffer buffer = ByteBuffer.allocate(signature.length * Float.BYTES);
        for (float value : signature) {
            if (!Float.isFinite(value)) return false;
            buffer.putFloat(value);
        }

        SQLiteDatabase db = dbHelper.getWritableDatabase();
        db.beginTransaction();
        try {
            try (Cursor place = db.query(MemoryDbHelper.TABLE_LOCATIONS, new String[]{"id"},
                    "id=?", new String[]{locationId}, null, null, null, "1")) {
                if (!place.moveToFirst()) return false;
            }
            ContentValues values = new ContentValues();
            values.put("location_id", locationId);
            values.put("signature", buffer.array());
            boolean saved = db.insertWithOnConflict(MemoryDbHelper.TABLE_PLACE_SIGNATURES, null,
                    values, SQLiteDatabase.CONFLICT_REPLACE) != -1;
            if (saved) db.setTransactionSuccessful();
            return saved;
        } finally {
            db.endTransaction();
        }
    }

    /**
     * Stores current center-first views and preserves one distinct prior primary view.
     * The existing SQLite v2 BLOB can hold four same-model vectors.
     */
    public synchronized boolean savePlaceEnrollment(String locationId, float[] current) {
        final int vectorSize = 1024;
        if (locationId == null || locationId.isEmpty() || current == null
                || current.length < vectorSize || current.length % vectorSize != 0
                || current.length > 3 * vectorSize) return false;

        float[] prior = null;
        float[] toSave = current;
        SQLiteDatabase db = dbHelper.getReadableDatabase();
        try (Cursor row = db.query(MemoryDbHelper.TABLE_PLACE_SIGNATURES,
                new String[]{"signature"}, "location_id=?", new String[]{locationId},
                null, null, null, "1")) {
            if (row.moveToFirst()) prior = decodePlaceSignature(row.getBlob(0));
        }
        try {
            if (prior != null && prior.length >= vectorSize && prior.length % vectorSize == 0) {
                boolean distinct = true;
                for (int offset = 0; offset < current.length && distinct; offset += vectorSize) {
                    distinct = false;
                    for (int i = 0; i < vectorSize; ++i) {
                        if (current[offset + i] != prior[i]) {
                            distinct = true;
                            break;
                        }
                    }
                }
                if (distinct) {
                    toSave = java.util.Arrays.copyOf(current, current.length + vectorSize);
                    System.arraycopy(prior, 0, toSave, current.length, vectorSize);
                }
            }
            return savePlaceSignature(locationId, toSave);
        } finally {
            if (prior != null) java.util.Arrays.fill(prior, 0f);
            if (toSave != current) java.util.Arrays.fill(toSave, 0f);
        }
    }

    /** Reads fresh copies of the valid local signatures. */
    public synchronized Map<String, float[]> loadPlaceSignatures() {
        Map<String, float[]> signatures = new HashMap<>();
        SQLiteDatabase db = dbHelper.getReadableDatabase();
        try (Cursor rows = db.query(MemoryDbHelper.TABLE_PLACE_SIGNATURES,
                new String[]{"location_id", "signature"}, null, null, null, null, null)) {
            while (rows.moveToNext()) {
                float[] signature = decodePlaceSignature(rows.getBlob(1));
                if (signature != null) signatures.put(rows.getString(0), signature);
            }
        }
        return signatures;
    }

    private static float[] decodePlaceSignature(byte[] blob) {
        if (blob == null || blob.length == 0 || blob.length % Float.BYTES != 0
                || blob.length / Float.BYTES > MemoryDbHelper.MAX_PLACE_SIGNATURE_VALUES) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(blob);
        float[] signature = new float[blob.length / Float.BYTES];
        for (int index = 0; index < signature.length; index++) {
            float value = buffer.getFloat();
            if (!Float.isFinite(value)) return null;
            signature[index] = value;
        }
        return signature;
    }

    @Override
    public synchronized MemoryModels.MemorySnapshot loadSnapshot() {
        SQLiteDatabase db = dbHelper.getReadableDatabase();
        List<MemoryModels.LocationRecord> locations = readLocations(db);
        List<MemoryModels.ObjectRecord> objects = readObjects(db);
        List<MemoryModels.PlacementRecord> placements = readPlacements(db);
        return new MemoryModels.MemorySnapshot(locations, objects, placements);
    }

    @Override
    public synchronized MemoryModels.LocationRecord createLocation(
            String name,
            MemoryModels.LocationKind kind,
            String parentId,
            MemoryModels.PlaceCover cover) {
        String cleaned = cleanDisplayName(name);
        if (cleaned.isEmpty()) throw new IllegalArgumentException("Place name cannot be empty.");
        String normalizedParent = (parentId == null || parentId.trim().isEmpty()) ? null : parentId.trim();

        SQLiteDatabase db = dbHelper.getWritableDatabase();
        db.beginTransaction();
        try {
            List<MemoryModels.LocationRecord> existing = readLocations(db);
            if (normalizedParent != null && !containsLocationId(existing, normalizedParent)) {
                throw new IllegalArgumentException("Parent place not found.");
            }
            for (MemoryModels.LocationRecord loc : existing) {
                boolean sameParent = (normalizedParent == null && loc.parentId == null)
                        || (normalizedParent != null && normalizedParent.equals(loc.parentId));
                if (sameParent && loc.name.equalsIgnoreCase(cleaned)) {
                    throw new IllegalArgumentException("A place named \"" + cleaned + "\" already exists there.");
                }
            }

            String now = Instant.now().toString();
            MemoryModels.LocationRecord record = new MemoryModels.LocationRecord(
                    UUID.randomUUID().toString(),
                    cleaned,
                    kind == null ? MemoryModels.LocationKind.OTHER : kind,
                    normalizedParent,
                    now,
                    now,
                    cover);
            db.insertOrThrow(MemoryDbHelper.TABLE_LOCATIONS, null, toLocationValues(record));
            db.setTransactionSuccessful();
            return record;
        } finally {
            db.endTransaction();
        }
    }

    @Override
    public synchronized MemoryModels.LocationRecord updateLocation(
            String locationId,
            String newName,
            MemoryModels.LocationKind newKind,
            String newParentId) {
        String cleaned = cleanDisplayName(newName);
        if (cleaned.isEmpty()) throw new IllegalArgumentException("Place name cannot be empty.");
        String normalizedParent = (newParentId == null || newParentId.trim().isEmpty()) ? null : newParentId.trim();

        SQLiteDatabase db = dbHelper.getWritableDatabase();
        db.beginTransaction();
        try {
            List<MemoryModels.LocationRecord> existing = readLocations(db);
            MemoryModels.LocationRecord current = null;
            for (MemoryModels.LocationRecord loc : existing) {
                if (locationId.equals(loc.id)) {
                    current = loc;
                    break;
                }
            }
            if (current == null) throw new IllegalArgumentException("Place not found.");
            if (locationId.equals(normalizedParent)) {
                throw new IllegalArgumentException("A place cannot be inside itself.");
            }
            if (normalizedParent != null) {
                if (!containsLocationId(existing, normalizedParent)) {
                    throw new IllegalArgumentException("Parent place not found.");
                }
                if (wouldCreateCycle(existing, locationId, normalizedParent)) {
                    throw new IllegalArgumentException("Cannot move a place inside one of its own sub-places.");
                }
            }

            String now = Instant.now().toString();
            MemoryModels.LocationRecord updated = new MemoryModels.LocationRecord(
                    current.id,
                    cleaned,
                    newKind == null ? current.kind : newKind,
                    normalizedParent,
                    current.createdAt,
                    now,
                    current.cover);
            db.update(MemoryDbHelper.TABLE_LOCATIONS, toLocationValues(updated), "id=?", new String[]{locationId});
            db.setTransactionSuccessful();
            return updated;
        } finally {
            db.endTransaction();
        }
    }

    @Override
    public synchronized void setLocationCover(String locationId, MemoryModels.PlaceCover cover) {
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        String oldFile = null;
        db.beginTransaction();
        try {
            for (MemoryModels.LocationRecord loc : readLocations(db)) {
                if (locationId.equals(loc.id) && loc.cover != null && loc.cover.photo != null) {
                    oldFile = loc.cover.photo.fileName;
                    break;
                }
            }
            ContentValues cv = new ContentValues();
            cv.put("updated_at", Instant.now().toString());
            if (cover != null && cover.photo != null) {
                cv.put("cover_file", cover.photo.fileName);
                cv.put("cover_mime", cover.photo.mimeType);
                cv.put("cover_w", cover.photo.width);
                cv.put("cover_h", cover.photo.height);
                cv.put("cover_bytes", cover.photo.bytes);
                cv.put("cover_captured_at", cover.photo.capturedAt);
                cv.put("cover_confirmed_at", cover.confirmedAt);
            } else {
                cv.putNull("cover_file");
                cv.putNull("cover_mime");
                cv.putNull("cover_w");
                cv.putNull("cover_h");
                cv.putNull("cover_bytes");
                cv.putNull("cover_captured_at");
                cv.putNull("cover_confirmed_at");
            }
            db.update(MemoryDbHelper.TABLE_LOCATIONS, cv, "id=?", new String[]{locationId});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        if (oldFile != null && (cover == null || cover.photo == null || !oldFile.equals(cover.photo.fileName))) {
            photoStore.deleteQuietly(oldFile);
        }
    }

    @Override
    public synchronized void deleteLocation(String locationId) {
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        List<String> filesToDelete = new ArrayList<>();
        db.beginTransaction();
        try {
            List<MemoryModels.LocationRecord> allLocations = readLocations(db);
            Set<String> subtreeIds = collectSubtree(allLocations, locationId);
            for (MemoryModels.LocationRecord loc : allLocations) {
                if (subtreeIds.contains(loc.id) && loc.cover != null && loc.cover.photo != null) {
                    filesToDelete.add(loc.cover.photo.fileName);
                }
            }
            for (MemoryModels.PlacementRecord p : readPlacements(db)) {
                if (subtreeIds.contains(p.locationId) && p.photo != null) {
                    filesToDelete.add(p.photo.fileName);
                }
            }
            for (String id : subtreeIds) {
                db.delete(MemoryDbHelper.TABLE_PLACEMENTS, "location_id=?", new String[]{id});
                db.delete(MemoryDbHelper.TABLE_LOCATIONS, "id=?", new String[]{id});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        for (String file : filesToDelete) photoStore.deleteQuietly(file);
    }

    @Override
    public synchronized MemoryModels.PlacementRecord recordPlacement(
            String objectName,
            String existingObjectId,
            List<String> aliases,
            String locationId,
            String note,
            String provenance,
            MemoryModels.PhotoContext photo) {
        String cleaned = cleanDisplayName(objectName);
        if (cleaned.isEmpty() && (existingObjectId == null || existingObjectId.trim().isEmpty())) {
            throw new IllegalArgumentException("Object name cannot be empty.");
        }
        if (locationId == null || locationId.trim().isEmpty()) {
            throw new IllegalArgumentException("Location is required.");
        }

        SQLiteDatabase db = dbHelper.getWritableDatabase();
        db.beginTransaction();
        try {
            if (!containsLocationId(readLocations(db), locationId)) {
                throw new IllegalArgumentException("Location not found.");
            }
            String now = Instant.now().toString();
            List<MemoryModels.ObjectRecord> objects = readObjects(db);
            MemoryModels.ObjectRecord target = null;
            if (existingObjectId != null && !existingObjectId.trim().isEmpty()) {
                for (MemoryModels.ObjectRecord obj : objects) {
                    if (existingObjectId.equals(obj.id)) {
                        target = obj;
                        break;
                    }
                }
            }
            if (target == null && !cleaned.isEmpty()) {
                for (MemoryModels.ObjectRecord obj : objects) {
                    if (obj.name.equalsIgnoreCase(cleaned)) {
                        target = obj;
                        break;
                    }
                }
            }

            if (target == null) {
                List<String> cleanAliases = cleanAliases(aliases, cleaned);
                target = new MemoryModels.ObjectRecord(
                        UUID.randomUUID().toString(),
                        cleaned,
                        cleanAliases,
                        now,
                        now);
                db.insertOrThrow(MemoryDbHelper.TABLE_OBJECTS, null, toObjectValues(target));
            } else if (aliases != null && !aliases.isEmpty()) {
                List<String> merged = new ArrayList<>(target.aliases);
                merged.addAll(aliases);
                List<String> cleanMerged = cleanAliases(merged, target.name);
                MemoryModels.ObjectRecord updated = new MemoryModels.ObjectRecord(
                        target.id, target.name, cleanMerged, target.createdAt, now);
                db.update(MemoryDbHelper.TABLE_OBJECTS, toObjectValues(updated), "id=?", new String[]{target.id});
                target = updated;
            }

            MemoryModels.PlacementRecord placement = new MemoryModels.PlacementRecord(
                    UUID.randomUUID().toString(),
                    target.id,
                    locationId,
                    note == null ? "" : note.trim(),
                    now,
                    provenance,
                    photo);
            db.insertOrThrow(MemoryDbHelper.TABLE_PLACEMENTS, null, toPlacementValues(placement));
            db.setTransactionSuccessful();
            return placement;
        } finally {
            db.endTransaction();
        }
    }

    @Override
    public synchronized void updateObject(String objectId, String newName, List<String> aliases) {
        String cleaned = cleanDisplayName(newName);
        if (cleaned.isEmpty()) throw new IllegalArgumentException("Object name cannot be empty.");
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues cv = new ContentValues();
            cv.put("name", cleaned);
            cv.put("aliases_json", encodeAliases(cleanAliases(aliases, cleaned)));
            cv.put("updated_at", Instant.now().toString());
            db.update(MemoryDbHelper.TABLE_OBJECTS, cv, "id=?", new String[]{objectId});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    @Override
    public synchronized void deletePlacement(String placementId) {
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        String photoFile = null;
        db.beginTransaction();
        try {
            for (MemoryModels.PlacementRecord p : readPlacements(db)) {
                if (placementId.equals(p.id) && p.photo != null) {
                    photoFile = p.photo.fileName;
                    break;
                }
            }
            db.delete(MemoryDbHelper.TABLE_PLACEMENTS, "id=?", new String[]{placementId});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        if (photoFile != null) photoStore.deleteQuietly(photoFile);
    }

    @Override
    public synchronized void deleteObject(String objectId) {
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        List<String> filesToDelete = new ArrayList<>();
        db.beginTransaction();
        try {
            for (MemoryModels.PlacementRecord p : readPlacements(db)) {
                if (objectId.equals(p.objectId) && p.photo != null) {
                    filesToDelete.add(p.photo.fileName);
                }
            }
            db.delete(MemoryDbHelper.TABLE_PLACEMENTS, "object_id=?", new String[]{objectId});
            db.delete(MemoryDbHelper.TABLE_OBJECTS, "id=?", new String[]{objectId});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        for (String f : filesToDelete) photoStore.deleteQuietly(f);
    }

    @Override
    public synchronized void clearAll() {
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete(MemoryDbHelper.TABLE_PLACEMENTS, null, null);
            db.delete(MemoryDbHelper.TABLE_OBJECTS, null, null);
            db.delete(MemoryDbHelper.TABLE_LOCATIONS, null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        photoStore.clearAll();
    }

    @Override
    public synchronized void importLegacyAtomically(
            List<MemoryModels.LocationRecord> locations,
            List<MemoryModels.ObjectRecord> objects,
            List<MemoryModels.PlacementRecord> placements) {
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        db.beginTransaction();
        try {
            // Signatures are derived from the local library and excluded from backups.
            db.delete(MemoryDbHelper.TABLE_PLACE_SIGNATURES, null, null);
            for (MemoryModels.LocationRecord loc : locations) {
                db.insertWithOnConflict(
                        MemoryDbHelper.TABLE_LOCATIONS,
                        null,
                        toLocationValues(loc),
                        SQLiteDatabase.CONFLICT_IGNORE);
            }
            for (MemoryModels.ObjectRecord obj : objects) {
                db.insertWithOnConflict(
                        MemoryDbHelper.TABLE_OBJECTS,
                        null,
                        toObjectValues(obj),
                        SQLiteDatabase.CONFLICT_IGNORE);
            }
            for (MemoryModels.PlacementRecord p : placements) {
                db.insertWithOnConflict(
                        MemoryDbHelper.TABLE_PLACEMENTS,
                        null,
                        toPlacementValues(p),
                        SQLiteDatabase.CONFLICT_IGNORE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Exports local memories + confirmed photos to an offline JSON backup matching Memento format v1. */
    public String exportBackupJson() throws Exception {
        MemoryModels.MemorySnapshot snap = loadSnapshot();
        JSONObject root = new JSONObject();
        root.put("app", "Memento");
        root.put("formatVersion", 1);
        root.put("exportedAt", Instant.now().toString());

        JSONArray locs = new JSONArray();
        for (MemoryModels.LocationRecord loc : snap.locations) {
            JSONObject j = new JSONObject();
            j.put("id", loc.id);
            j.put("name", loc.name);
            j.put("kind", loc.kind.wireValue);
            j.put("parentId", loc.parentId == null ? JSONObject.NULL : loc.parentId);
            j.put("createdAt", loc.createdAt);
            j.put("updatedAt", loc.updatedAt);
            if (loc.cover != null && loc.cover.photo != null) {
                JSONObject coverJson = new JSONObject();
                coverJson.put("confirmedAt", loc.cover.confirmedAt);
                coverJson.put("photo", photoToDataUrlJson(loc.cover.photo));
                j.put("cover", coverJson);
            }
            locs.put(j);
        }
        root.put("locations", locs);

        JSONArray objs = new JSONArray();
        for (MemoryModels.ObjectRecord obj : snap.objects) {
            JSONObject j = new JSONObject();
            j.put("id", obj.id);
            j.put("name", obj.name);
            j.put("aliases", new JSONArray(obj.aliases));
            j.put("createdAt", obj.createdAt);
            j.put("updatedAt", obj.updatedAt);
            objs.put(j);
        }
        root.put("objects", objs);

        JSONArray pls = new JSONArray();
        for (MemoryModels.PlacementRecord p : snap.placements) {
            JSONObject j = new JSONObject();
            j.put("id", p.id);
            j.put("objectId", p.objectId);
            j.put("locationId", p.locationId);
            j.put("note", p.note);
            j.put("recordedAt", p.recordedAt);
            j.put("provenance", p.provenance);
            if (p.photo != null) {
                j.put("photo", photoToDataUrlJson(p.photo));
            }
            pls.put(j);
        }
        root.put("placements", pls);
        return root.toString(2);
    }

    private JSONObject photoToDataUrlJson(MemoryModels.PhotoContext photo) throws Exception {
        JSONObject j = new JSONObject();
        byte[] bytes = photoStore.readBytes(photo.fileName);
        String b64 = Base64.getEncoder().encodeToString(bytes);
        j.put("dataUrl", "data:" + photo.mimeType + ";base64," + b64);
        j.put("mimeType", photo.mimeType);
        j.put("width", photo.width);
        j.put("height", photo.height);
        j.put("bytes", photo.bytes);
        j.put("capturedAt", photo.capturedAt);
        return j;
    }

    private static List<MemoryModels.LocationRecord> readLocations(SQLiteDatabase db) {
        List<MemoryModels.LocationRecord> list = new ArrayList<>();
        try (Cursor c = db.query(MemoryDbHelper.TABLE_LOCATIONS, null, null, null, null, null, "name COLLATE NOCASE ASC")) {
            while (c.moveToNext()) {
                String coverFile = c.getString(c.getColumnIndexOrThrow("cover_file"));
                MemoryModels.PlaceCover cover = null;
                if (coverFile != null && !coverFile.isEmpty()) {
                    MemoryModels.PhotoContext photo = new MemoryModels.PhotoContext(
                            coverFile,
                            c.getString(c.getColumnIndexOrThrow("cover_mime")),
                            c.getInt(c.getColumnIndexOrThrow("cover_w")),
                            c.getInt(c.getColumnIndexOrThrow("cover_h")),
                            c.getInt(c.getColumnIndexOrThrow("cover_bytes")),
                            c.getString(c.getColumnIndexOrThrow("cover_captured_at")));
                    cover = new MemoryModels.PlaceCover(
                            photo,
                            c.getString(c.getColumnIndexOrThrow("cover_confirmed_at")));
                }
                list.add(new MemoryModels.LocationRecord(
                        c.getString(c.getColumnIndexOrThrow("id")),
                        c.getString(c.getColumnIndexOrThrow("name")),
                        MemoryModels.LocationKind.fromWire(c.getString(c.getColumnIndexOrThrow("kind"))),
                        c.getString(c.getColumnIndexOrThrow("parent_id")),
                        c.getString(c.getColumnIndexOrThrow("created_at")),
                        c.getString(c.getColumnIndexOrThrow("updated_at")),
                        cover));
            }
        }
        return list;
    }

    private static List<MemoryModels.ObjectRecord> readObjects(SQLiteDatabase db) {
        List<MemoryModels.ObjectRecord> list = new ArrayList<>();
        try (Cursor c = db.query(MemoryDbHelper.TABLE_OBJECTS, null, null, null, null, null, "name COLLATE NOCASE ASC")) {
            while (c.moveToNext()) {
                list.add(new MemoryModels.ObjectRecord(
                        c.getString(c.getColumnIndexOrThrow("id")),
                        c.getString(c.getColumnIndexOrThrow("name")),
                        decodeAliases(c.getString(c.getColumnIndexOrThrow("aliases_json"))),
                        c.getString(c.getColumnIndexOrThrow("created_at")),
                        c.getString(c.getColumnIndexOrThrow("updated_at"))));
            }
        }
        return list;
    }

    private static List<MemoryModels.PlacementRecord> readPlacements(SQLiteDatabase db) {
        List<MemoryModels.PlacementRecord> list = new ArrayList<>();
        try (Cursor c = db.query(MemoryDbHelper.TABLE_PLACEMENTS, null, null, null, null, null, "recorded_at DESC")) {
            while (c.moveToNext()) {
                String photoFile = c.getString(c.getColumnIndexOrThrow("photo_file"));
                MemoryModels.PhotoContext photo = null;
                if (photoFile != null && !photoFile.isEmpty()) {
                    photo = new MemoryModels.PhotoContext(
                            photoFile,
                            c.getString(c.getColumnIndexOrThrow("photo_mime")),
                            c.getInt(c.getColumnIndexOrThrow("photo_w")),
                            c.getInt(c.getColumnIndexOrThrow("photo_h")),
                            c.getInt(c.getColumnIndexOrThrow("photo_bytes")),
                            c.getString(c.getColumnIndexOrThrow("photo_captured_at")));
                }
                list.add(new MemoryModels.PlacementRecord(
                        c.getString(c.getColumnIndexOrThrow("id")),
                        c.getString(c.getColumnIndexOrThrow("object_id")),
                        c.getString(c.getColumnIndexOrThrow("location_id")),
                        c.getString(c.getColumnIndexOrThrow("note")),
                        c.getString(c.getColumnIndexOrThrow("recorded_at")),
                        c.getString(c.getColumnIndexOrThrow("provenance")),
                        photo));
            }
        }
        return list;
    }

    private static ContentValues toLocationValues(MemoryModels.LocationRecord loc) {
        ContentValues cv = new ContentValues();
        cv.put("id", loc.id);
        cv.put("name", loc.name);
        cv.put("kind", loc.kind.wireValue);
        if (loc.parentId == null) cv.putNull("parent_id");
        else cv.put("parent_id", loc.parentId);
        cv.put("created_at", loc.createdAt);
        cv.put("updated_at", loc.updatedAt);
        if (loc.cover != null && loc.cover.photo != null) {
            cv.put("cover_file", loc.cover.photo.fileName);
            cv.put("cover_mime", loc.cover.photo.mimeType);
            cv.put("cover_w", loc.cover.photo.width);
            cv.put("cover_h", loc.cover.photo.height);
            cv.put("cover_bytes", loc.cover.photo.bytes);
            cv.put("cover_captured_at", loc.cover.photo.capturedAt);
            cv.put("cover_confirmed_at", loc.cover.confirmedAt);
        } else {
            cv.putNull("cover_file");
            cv.putNull("cover_mime");
            cv.putNull("cover_w");
            cv.putNull("cover_h");
            cv.putNull("cover_bytes");
            cv.putNull("cover_captured_at");
            cv.putNull("cover_confirmed_at");
        }
        return cv;
    }

    private static ContentValues toObjectValues(MemoryModels.ObjectRecord obj) {
        ContentValues cv = new ContentValues();
        cv.put("id", obj.id);
        cv.put("name", obj.name);
        cv.put("aliases_json", encodeAliases(obj.aliases));
        cv.put("created_at", obj.createdAt);
        cv.put("updated_at", obj.updatedAt);
        return cv;
    }

    private static ContentValues toPlacementValues(MemoryModels.PlacementRecord p) {
        ContentValues cv = new ContentValues();
        cv.put("id", p.id);
        cv.put("object_id", p.objectId);
        cv.put("location_id", p.locationId);
        cv.put("note", p.note);
        cv.put("recorded_at", p.recordedAt);
        cv.put("provenance", p.provenance);
        if (p.photo != null) {
            cv.put("photo_file", p.photo.fileName);
            cv.put("photo_mime", p.photo.mimeType);
            cv.put("photo_w", p.photo.width);
            cv.put("photo_h", p.photo.height);
            cv.put("photo_bytes", p.photo.bytes);
            cv.put("photo_captured_at", p.photo.capturedAt);
        } else {
            cv.putNull("photo_file");
            cv.putNull("photo_mime");
            cv.putNull("photo_w");
            cv.putNull("photo_h");
            cv.putNull("photo_bytes");
            cv.putNull("photo_captured_at");
        }
        return cv;
    }

    private static boolean containsLocationId(List<MemoryModels.LocationRecord> locations, String id) {
        for (MemoryModels.LocationRecord loc : locations) {
            if (id.equals(loc.id)) return true;
        }
        return false;
    }

    private static boolean wouldCreateCycle(
            List<MemoryModels.LocationRecord> locations,
            String movingId,
            String candidateParentId) {
        Map<String, String> parentMap = new HashMap<>();
        for (MemoryModels.LocationRecord loc : locations) {
            if (loc.parentId != null) parentMap.put(loc.id, loc.parentId);
        }
        Set<String> seen = new HashSet<>();
        String cur = candidateParentId;
        while (cur != null && seen.add(cur)) {
            if (movingId.equals(cur)) return true;
            cur = parentMap.get(cur);
        }
        return false;
    }

    private static Set<String> collectSubtree(List<MemoryModels.LocationRecord> locations, String rootId) {
        Set<String> set = new HashSet<>();
        set.add(rootId);
        boolean added = true;
        while (added) {
            added = false;
            for (MemoryModels.LocationRecord loc : locations) {
                if (loc.parentId != null && set.contains(loc.parentId) && set.add(loc.id)) {
                    added = true;
                }
            }
        }
        return set;
    }

    private static String cleanDisplayName(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("\\s+", " ").trim();
    }

    private static List<String> cleanAliases(List<String> aliases, String primaryName) {
        List<String> out = new ArrayList<>();
        if (aliases == null) return out;
        Set<String> seen = new HashSet<>();
        if (primaryName != null) seen.add(primaryName.trim().toLowerCase(Locale.ROOT));
        for (String a : aliases) {
            if (a == null) continue;
            String cleaned = cleanDisplayName(a);
            if (!cleaned.isEmpty() && seen.add(cleaned.toLowerCase(Locale.ROOT))) {
                out.add(cleaned);
            }
        }
        return out;
    }

    private static String encodeAliases(List<String> aliases) {
        JSONArray arr = new JSONArray();
        if (aliases != null) {
            for (String a : aliases) arr.put(a);
        }
        return arr.toString();
    }

    private static List<String> decodeAliases(String json) {
        List<String> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                String val = arr.optString(i, "").trim();
                if (!val.isEmpty()) out.add(val);
            }
        } catch (Exception ignored) {
            // Treat malformed alias JSON as empty list.
        }
        return out;
    }
}
