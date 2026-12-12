package com.memento.local.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/**
 * Private per-install SQLite database for Memento native storage.
 * Zero network sync, zero external storage access.
 */
public final class MemoryDbHelper extends SQLiteOpenHelper {
    public static final String DB_NAME = "memento_native.db";
    public static final int DB_VERSION = 2;

    public static final String TABLE_LOCATIONS = "locations";
    public static final String TABLE_OBJECTS = "objects";
    public static final String TABLE_PLACEMENTS = "placements";
    static final String TABLE_PLACE_SIGNATURES = "place_signatures";
    static final int MAX_PLACE_SIGNATURE_VALUES = 4096;

    public MemoryDbHelper(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_LOCATIONS + " ("
                + "id TEXT PRIMARY KEY,"
                + "name TEXT NOT NULL,"
                + "kind TEXT NOT NULL,"
                + "parent_id TEXT,"
                + "created_at TEXT NOT NULL,"
                + "updated_at TEXT NOT NULL,"
                + "cover_file TEXT,"
                + "cover_mime TEXT,"
                + "cover_w INTEGER,"
                + "cover_h INTEGER,"
                + "cover_bytes INTEGER,"
                + "cover_captured_at TEXT,"
                + "cover_confirmed_at TEXT"
                + ")");

        db.execSQL("CREATE TABLE " + TABLE_OBJECTS + " ("
                + "id TEXT PRIMARY KEY,"
                + "name TEXT NOT NULL,"
                + "aliases_json TEXT NOT NULL,"
                + "created_at TEXT NOT NULL,"
                + "updated_at TEXT NOT NULL"
                + ")");

        db.execSQL("CREATE TABLE " + TABLE_PLACEMENTS + " ("
                + "id TEXT PRIMARY KEY,"
                + "object_id TEXT NOT NULL,"
                + "location_id TEXT NOT NULL,"
                + "note TEXT NOT NULL,"
                + "recorded_at TEXT NOT NULL,"
                + "provenance TEXT NOT NULL,"
                + "photo_file TEXT,"
                + "photo_mime TEXT,"
                + "photo_w INTEGER,"
                + "photo_h INTEGER,"
                + "photo_bytes INTEGER,"
                + "photo_captured_at TEXT,"
                + "FOREIGN KEY(object_id) REFERENCES " + TABLE_OBJECTS + "(id) ON DELETE CASCADE,"
                + "FOREIGN KEY(location_id) REFERENCES " + TABLE_LOCATIONS + "(id) ON DELETE CASCADE"
                + ")");

        db.execSQL("CREATE INDEX idx_placements_object ON " + TABLE_PLACEMENTS + "(object_id, recorded_at DESC)");
        db.execSQL("CREATE INDEX idx_placements_location ON " + TABLE_PLACEMENTS + "(location_id, recorded_at DESC)");
        createPlaceSignaturesTable(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2 && newVersion >= 2) {
            createPlaceSignaturesTable(db);
        }
    }

    private static void createPlaceSignaturesTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_PLACE_SIGNATURES + " ("
                + "location_id TEXT NOT NULL PRIMARY KEY,"
                + "signature BLOB NOT NULL CHECK(typeof(signature)='blob'"
                + " AND length(signature) BETWEEN 4 AND " + (MAX_PLACE_SIGNATURE_VALUES * Float.BYTES)
                + " AND length(signature) % 4 = 0),"
                + "FOREIGN KEY(location_id) REFERENCES " + TABLE_LOCATIONS + "(id) ON DELETE CASCADE"
                + ")");
    }
}
