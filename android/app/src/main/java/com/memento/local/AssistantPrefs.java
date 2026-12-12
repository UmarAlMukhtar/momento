package com.memento.local;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Private per-install preferences and explicit internal intent constants for
 * Memento's native offline assistant, wake service, and upgrade migration state.
 *
 * No memory content, placements, transcripts, or audio are ever stored here.
 */
public final class AssistantPrefs {
    private static final String PREFS_NAME = "memento_assistant_prefs";
    private static final String KEY_ONBOARDING_COMPLETE = "onboarding_complete";
    private static final String KEY_ONBOARDING_WAKE_OFFER = "onboarding_wake_offer";
    private static final String KEY_WAKE_NAME = "wake_name";
    private static final String KEY_WAKE_NAME_CONFIRMED = "wake_name_confirmed";
    private static final String KEY_PERSISTENT_WAKE_OPTED_IN = "persistent_wake_opted_in";
    private static final String KEY_ACTIVE_PLACE_ID = "active_place_id";
    private static final String KEY_ACTIVE_PLACE_CONFIRMED_AT_MS = "active_place_confirmed_at_ms";
    private static final String KEY_REARM_AFTER_CONV = "rearm_after_conversation";

    /** Bounded demo window (~10 minutes) for retaining explicitly confirmed active place across goodbye/reopen. */
    public static final long ACTIVE_PLACE_TTL_MS = 10L * 60L * 1000L;
    private static final String KEY_MUTED = "tts_muted";
    private static final String KEY_MIGRATION_VALIDATED = "legacy_migration_validated";
    private static final String KEY_MIGRATION_SUMMARY = "legacy_migration_summary";

    public static final String ACTION_WAKE_LAUNCH = "com.memento.local.ACTION_WAKE_LAUNCH";
    public static final String EXTRA_UTTERANCE = "com.memento.local.EXTRA_UTTERANCE";
    public static final String EXTRA_SOURCE = "com.memento.local.EXTRA_SOURCE";
    public static final String EXTRA_UNLOCKED = "com.memento.local.EXTRA_UNLOCKED";
    public static final String EXTRA_MODE = "com.memento.local.EXTRA_MODE";
    public static final String EXTRA_COVER_LOCATION_ID = "com.memento.local.EXTRA_COVER_LOCATION_ID";
    public static final String EXTRA_WAKE_DETECTED_ELAPSED_MS = "com.memento.local.EXTRA_WAKE_DETECTED_ELAPSED_MS";

    private AssistantPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static String getWakeName(Context context) {
        String stored = prefs(context).getString(KEY_WAKE_NAME, WakeMatcher.DEFAULT_WAKE_NAME);
        String valid = WakeMatcher.sanitizeWakeName(stored);
        return valid.isEmpty() ? WakeMatcher.DEFAULT_WAKE_NAME : valid;
    }

    public static boolean isOnboardingComplete(Context context) {
        return prefs(context).getBoolean(KEY_ONBOARDING_COMPLETE, false);
    }

    public static void completeOnboarding(Context context) {
        prefs(context).edit().putBoolean(KEY_ONBOARDING_COMPLETE, true)
                .remove(KEY_ONBOARDING_WAKE_OFFER).apply();
    }

    static boolean isOnboardingWakeOffer(Context context) {
        return prefs(context).getBoolean(KEY_ONBOARDING_WAKE_OFFER, false);
    }

    static void offerOnboardingWake(Context context) {
        prefs(context).edit().putBoolean(KEY_ONBOARDING_WAKE_OFFER, true).apply();
    }

    public static boolean isWakeNameConfirmed(Context context) {
        return prefs(context).getBoolean(KEY_WAKE_NAME_CONFIRMED, false);
    }

    public static String setWakeName(Context context, String rawName) {
        String valid = WakeMatcher.sanitizeWakeName(rawName);
        if (valid.isEmpty()) return "";
        prefs(context)
                .edit()
                .putString(KEY_WAKE_NAME, valid)
                .putBoolean(KEY_WAKE_NAME_CONFIRMED, true)
                .apply();
        return valid;
    }

    public static boolean isPersistentWakeOptedIn(Context context) {
        return prefs(context).getBoolean(KEY_PERSISTENT_WAKE_OPTED_IN, false);
    }

    public static void setPersistentWakeOptedIn(Context context, boolean optedIn) {
        prefs(context).edit().putBoolean(KEY_PERSISTENT_WAKE_OPTED_IN, optedIn).apply();
    }

    public static String getActivePlaceId(Context context) {
        return getValidActivePlaceId(context, System.currentTimeMillis());
    }

    public static String getValidActivePlaceId(Context context, long nowEpochMs) {
        SharedPreferences p = prefs(context);
        String value = p.getString(KEY_ACTIVE_PLACE_ID, null);
        if (value == null || value.trim().isEmpty()) return null;
        long confirmedAt = p.getLong(KEY_ACTIVE_PLACE_CONFIRMED_AT_MS, 0L);
        if (confirmedAt <= 0L || nowEpochMs < confirmedAt || (nowEpochMs - confirmedAt) > ACTIVE_PLACE_TTL_MS) {
            // Expired or invalid timestamp: clear bounded context cleanly.
            clearActivePlace(context);
            return null;
        }
        return value.trim();
    }

    public static long getActivePlaceConfirmedAtMs(Context context) {
        return prefs(context).getLong(KEY_ACTIVE_PLACE_CONFIRMED_AT_MS, 0L);
    }

    public static void setActivePlaceId(Context context, String locationId) {
        setActivePlaceId(context, locationId, System.currentTimeMillis());
    }

    public static void setActivePlaceId(Context context, String locationId, long confirmedAtEpochMs) {
        SharedPreferences.Editor ed = prefs(context).edit();
        if (locationId == null || locationId.trim().isEmpty()) {
            ed.remove(KEY_ACTIVE_PLACE_ID);
            ed.remove(KEY_ACTIVE_PLACE_CONFIRMED_AT_MS);
        } else {
            ed.putString(KEY_ACTIVE_PLACE_ID, locationId.trim());
            ed.putLong(KEY_ACTIVE_PLACE_CONFIRMED_AT_MS, confirmedAtEpochMs);
        }
        ed.apply();
    }

    public static void clearActivePlace(Context context) {
        prefs(context).edit()
                .remove(KEY_ACTIVE_PLACE_ID)
                .remove(KEY_ACTIVE_PLACE_CONFIRMED_AT_MS)
                .apply();
    }

    public static boolean isRearmAfterConversation(Context context) {
        // Enabled by default for bounded in-session conversation so "OK, bye Nova" is heard after readback.
        return prefs(context).getBoolean(KEY_REARM_AFTER_CONV, true);
    }

    public static void setRearmAfterConversation(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_REARM_AFTER_CONV, enabled).apply();
    }

    public static boolean isMuted(Context context) {
        return prefs(context).getBoolean(KEY_MUTED, false);
    }

    public static void setMuted(Context context, boolean muted) {
        prefs(context).edit().putBoolean(KEY_MUTED, muted).apply();
    }

    public static boolean isMigrationValidated(Context context) {
        return prefs(context).getBoolean(KEY_MIGRATION_VALIDATED, false);
    }

    public static String getMigrationSummary(Context context) {
        return prefs(context).getString(KEY_MIGRATION_SUMMARY, "");
    }

    public static void setMigrationValidated(Context context, boolean validated, String summary) {
        prefs(context)
                .edit()
                .putBoolean(KEY_MIGRATION_VALIDATED, validated)
                .putString(KEY_MIGRATION_SUMMARY, summary == null ? "" : summary)
                .apply();
    }
}
