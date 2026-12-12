package com.memento.local;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure Java whole-token leading wake-prefix matcher and constrained Vosk
 * wake-grammar helper.
 *
 * Matches only:
 *   - "<wake>" or "Hey <wake>" as the exact utterance, or
 *   - "<wake><separator><remainder>" / "Hey <wake><separator><remainder>"
 *
 * For Vosk wake spotting, builds a constrained grammar containing strictly
 * ["<lower wake>", "hey <lower wake>", "[unk]"] and verifies exact leading
 * wake word tokens (rejecting leading "[unk]", fuzzy generic "no" / "no met" /
 * "no but", mid-sentence mentions, substrings, and old renamed wake tokens).
 */
public final class WakeMatcher {
    public static final String DEFAULT_WAKE_NAME = "Nova";
    public static final String VOSK_UNK_TOKEN = "[unk]";

    private WakeMatcher() {
    }

    public static final class MatchResult {
        public final boolean matched;
        public final String remainder;
        public final boolean wakeOnly;

        public MatchResult(boolean matched, String remainder, boolean wakeOnly) {
            this.matched = matched;
            this.remainder = remainder;
            this.wakeOnly = wakeOnly;
        }
    }

    public static final class ConstrainedWakeMatch {
        public final boolean matched;
        public final boolean hasTrailingAudio;
        public final double wakeEndSeconds;
        public final double minConfidence;
        public final String rawText;

        public ConstrainedWakeMatch(
                boolean matched,
                boolean hasTrailingAudio,
                double wakeEndSeconds,
                double minConfidence,
                String rawText) {
            this.matched = matched;
            this.hasTrailingAudio = hasTrailingAudio;
            this.wakeEndSeconds = wakeEndSeconds;
            this.minConfidence = minConfidence;
            this.rawText = rawText == null ? "" : rawText;
        }

        public static ConstrainedWakeMatch noMatch(String rawText) {
            return new ConstrainedWakeMatch(false, false, -1.0, 0.0, rawText);
        }
    }

    public static String sanitizeWakeName(String raw) {
        if (raw == null) return "";
        String cleaned = raw
                .replaceAll("[^a-zA-Z0-9\\s-]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.length() > 24) {
            cleaned = cleaned.substring(0, 24).trim();
        }
        String letters = cleaned.replaceAll("[^a-zA-Z]", "");
        if (letters.length() < 2) return "";
        if (cleaned.equals(cleaned.toLowerCase(Locale.ROOT))) {
            return Character.toUpperCase(cleaned.charAt(0)) + cleaned.substring(1);
        }
        return cleaned;
    }

    /**
     * Builds the constrained Vosk JSON grammar for Stage 1 wake spotting:
     * ["<name>", "hey <name>", "[unk]"].
     * Never adds fuzzy fallbacks such as "no", "no met", or "no but".
     */
    public static String buildConstrainedVoskGrammarJson(String wakeName) {
        String valid = sanitizeWakeName(wakeName);
        if (valid.isEmpty()) return "";
        String lower = normalizeGrammarPhrase(valid);
        if (lower.isEmpty()) return "";

        JSONArray grammar = new JSONArray();
        grammar.put(lower);
        if (!lower.startsWith("hey ")) {
            grammar.put("hey " + lower);
        }
        grammar.put(VOSK_UNK_TOKEN);
        return grammar.toString();
    }

    /**
     * Strictly verifies output from the constrained Vosk wake-grammar recognizer
     * (configured with setWords(true) and ["<name>", "hey <name>", "[unk]"]).
     *
     * Rules:
     * - Leading word tokens must match EXACTLY ["hey", <wake tokens>...] or [<wake tokens>...].
     * - Any leading "[unk]" (e.g. mid-sentence "I saw Nova" -> "[unk] [unk] nova [unk]")
     *   or non-matching text ("no", "no met", "no but", "[unk]") is strictly rejected.
     * - Returns the exact end timestamp of the final wake word token when available so
     *   MementoWakeService can slice trailing command PCM from its bounded RAM buffer
     *   for the separate unconstrained command decoder.
     */
    public static ConstrainedWakeMatch parseConstrainedVoskResult(String voskJson, String wakeName) {
        String validWake = sanitizeWakeName(wakeName);
        if (validWake.isEmpty() || voskJson == null || voskJson.trim().isEmpty()) {
            return ConstrainedWakeMatch.noMatch("");
        }
        String[] wakeTokens = normalizeGrammarPhrase(validWake).split("\\s+");
        if (wakeTokens.length == 0 || wakeTokens[0].isEmpty()) {
            return ConstrainedWakeMatch.noMatch("");
        }

        try {
            JSONObject obj = new JSONObject(voskJson);
            String rawText = obj.optString("text", "").trim();
            JSONArray words = obj.optJSONArray("result");

            if (words != null && words.length() > 0) {
                int matchedCount = matchLeadingWordObjects(words, wakeTokens);
                if (matchedCount <= 0) {
                    return ConstrainedWakeMatch.noMatch(rawText);
                }
                double endSec = words.getJSONObject(matchedCount - 1).optDouble("end", -1.0);
                double minConf = 1.0;
                for (int i = 0; i < matchedCount; i++) {
                    JSONObject w = words.getJSONObject(i);
                    if (w.has("conf")) {
                        minConf = Math.min(minConf, w.optDouble("conf", 1.0));
                    }
                }
                boolean hasTrailing = words.length() > matchedCount;
                return new ConstrainedWakeMatch(true, hasTrailing, endSec, minConf, rawText);
            }

            // Fallback when word-level array is absent: strictly inspect text tokens.
            if (rawText.isEmpty()) {
                return ConstrainedWakeMatch.noMatch("");
            }
            String[] tokens = rawText.toLowerCase(Locale.ROOT).trim().split("\\s+");
            int matchedCount = matchLeadingStringTokens(tokens, wakeTokens);
            if (matchedCount <= 0) {
                return ConstrainedWakeMatch.noMatch(rawText);
            }
            boolean hasTrailing = tokens.length > matchedCount;
            return new ConstrainedWakeMatch(true, hasTrailing, -1.0, 1.0, rawText);
        } catch (Exception malformed) {
            return ConstrainedWakeMatch.noMatch("");
        }
    }

    /**
     * Combines a verified wake name with trailing text decoded by the separate
     * unconstrained command decoder. Strips an accidental repeated wake prefix
     * and returns empty string if no command words were spoken (wake-only).
     */
    public static String formatWakeHandoffUtterance(String wakeName, String decodedTrailingText) {
        String validWake = sanitizeWakeName(wakeName);
        String trailing = decodedTrailingText == null ? "" : decodedTrailingText.trim();
        if (validWake.isEmpty() || trailing.isEmpty()) {
            return "";
        }
        // Strip accidental repeated wake token if unconstrained decoder caught the tail of wake.
        MatchResult repeated = matchLeadingWake(trailing, validWake);
        String command = repeated.matched ? repeated.remainder : trailing;
        // Strip stray [unk] tokens if any ever appear.
        command = command.replace(VOSK_UNK_TOKEN, " ").replaceAll("\\s+", " ").trim();
        if (command.isEmpty()) {
            return "";
        }
        return validWake + ", " + command;
    }

    /**
     * Matches an explicit farewell addressed to the CURRENT chosen wake name:
     * "OK, bye Nova", "okay bye Nova", "bye Nova", "goodbye Nova", "bye bye Nova",
     * "OK goodbye Nova", etc. Strictly ignores old renamed wake names.
     */
    public static boolean isFarewellUtterance(String utterance, String wakeName) {
        String validWake = sanitizeWakeName(wakeName);
        String raw = utterance == null ? "" : utterance.trim();
        if (validWake.isEmpty() || raw.isEmpty()) return false;

        String[] tokens = validWake.split("\\s+");
        StringBuilder tokenPattern = new StringBuilder();
        for (int i = 0; i < tokens.length; i++) {
            if (i > 0) tokenPattern.append("\\s+");
            tokenPattern.append(Pattern.quote(tokens[i]));
        }

        Pattern farewellRegex = Pattern.compile(
                "^(?:(?:ok|okay|o\\.?\\s*k\\.?)\\s*[,.:;!?]*\\s+)?(?:good\\s*bye|bye(?:\\s+bye)?)(?:\\s*[,.:;!?]*\\s+)"
                        + tokenPattern + "\\s*[.!?,;:]*$",
                Pattern.CASE_INSENSITIVE);
        return farewellRegex.matcher(raw).matches();
    }

    public static MatchResult matchLeadingWake(String utterance, String wakeName) {
        String validWake = sanitizeWakeName(wakeName);
        String raw = utterance == null ? "" : utterance.trim();
        if (validWake.isEmpty() || raw.isEmpty()) {
            return new MatchResult(false, raw, false);
        }

        String[] tokens = validWake.split("\\s+");
        StringBuilder tokenPattern = new StringBuilder();
        for (int i = 0; i < tokens.length; i++) {
            if (i > 0) tokenPattern.append("\\s+");
            tokenPattern.append(Pattern.quote(tokens[i]));
        }

        Pattern regex = Pattern.compile(
                "^(?:hey\\s+)?" + tokenPattern + "(?:$|([\\s,.:;!?]+)(.*))$",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        Matcher matcher = regex.matcher(raw);
        if (!matcher.matches()) {
            return new MatchResult(false, raw, false);
        }

        String tail = matcher.group(2);
        String remainder = tail == null ? "" : tail.replaceFirst("^[\\s,.:;!?]+", "").trim();
        return new MatchResult(true, remainder, remainder.isEmpty());
    }

    private static String normalizeGrammarPhrase(String sanitizedWakeName) {
        return sanitizedWakeName
                .replace('-', ' ')
                .replaceAll("\\s+", " ")
                .trim()
                .toLowerCase(Locale.ROOT);
    }

    private static int matchLeadingWordObjects(JSONArray words, String[] wakeTokens) {
        int len = words.length();
        // Check "hey <wakeTokens...>" first when wake name itself doesn't start with "hey".
        if (!"hey".equals(wakeTokens[0]) && len >= wakeTokens.length + 1) {
            String first = words.optJSONObject(0) == null
                    ? "" : words.optJSONObject(0).optString("word", "").trim().toLowerCase(Locale.ROOT);
            if ("hey".equals(first) && matchesWordSlice(words, 1, wakeTokens)) {
                return wakeTokens.length + 1;
            }
        }
        // Check direct "<wakeTokens...>" at index 0.
        if (len >= wakeTokens.length && matchesWordSlice(words, 0, wakeTokens)) {
            return wakeTokens.length;
        }
        return 0;
    }

    private static boolean matchesWordSlice(JSONArray words, int offset, String[] expected) {
        for (int i = 0; i < expected.length; i++) {
            JSONObject item = words.optJSONObject(offset + i);
            if (item == null) return false;
            String actual = item.optString("word", "").trim().toLowerCase(Locale.ROOT);
            if (!expected[i].equals(actual)) return false;
        }
        return true;
    }

    private static int matchLeadingStringTokens(String[] tokens, String[] wakeTokens) {
        if (!"hey".equals(wakeTokens[0]) && tokens.length >= wakeTokens.length + 1 && "hey".equals(tokens[0])) {
            if (matchesStringSlice(tokens, 1, wakeTokens)) {
                return wakeTokens.length + 1;
            }
        }
        if (tokens.length >= wakeTokens.length && matchesStringSlice(tokens, 0, wakeTokens)) {
            return wakeTokens.length;
        }
        return 0;
    }

    private static boolean matchesStringSlice(String[] tokens, int offset, String[] expected) {
        for (int i = 0; i < expected.length; i++) {
            if (!expected[i].equals(tokens[offset + i])) return false;
        }
        return true;
    }
}
