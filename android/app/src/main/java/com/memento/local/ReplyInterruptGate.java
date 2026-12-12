package com.memento.local;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/** Filters wake phrases heard while a reply is playing. */
final class ReplyInterruptGate {
    private static final double MIN_WORD_CONFIDENCE = 0.85;
    private static final long STABLE_PARTIAL_MS = 300;
    // Allow about two more partial revisions to distinguish "hey" followed by another name.
    private static final long STABLE_HEY_PARTIAL_MS = 480;
    private static final String[] COMPETITORS = {
        "[unk]", "you last left your", "on the table by the door", "earlier this morning",
        "no", "no but", "november", "hey nolan", "hey noah", "hey nora", "no more",
        "a new rover", "no vacancy", "no vast improvement", "know about", "no van here",
        "supernova", "hey nobody", "hello there", "no but the keys are here",
        "where are my keys", "on your study table", "leave it here", "i saw nova yesterday",
        "i found your keys on the desk", "your keys are on the study table",
        "you left your wallet by the door", "would you like me to save this",
        "i do not know where that is", "i have no idea", "car keys", "i last saved your",
        "i do not have a saved spot for your", "should i save", "at your", "did you mean",
        "would you like to remember", "okay skipped nothing was saved"
    };

    private final String wake;
    private final String[] wakeWords;
    private final String[] replyWords;
    private final boolean enabled;
    private int previousPartialForm;
    private int previousPartialStart;
    private long partialSinceMs;
    private long lastAudioMs = -1;
    private boolean accepted;

    ReplyInterruptGate(String wakeName, String spokenReply) {
        wake = words(WakeMatcher.sanitizeWakeName(wakeName));
        wakeWords = wake.split(" ");
        String reply = words(spokenReply);
        replyWords = reply.split(" ");
        enabled = !wake.isEmpty() && !reply.isEmpty()
                && !(" " + reply + " ").contains(" " + wake + " ");
    }

    boolean isEnabled() {
        return enabled;
    }

    String grammarJson() {
        JSONArray grammar = new JSONArray();
        if (enabled) {
            grammar.put(wake);
            if (!wake.startsWith("hey ")) grammar.put("hey " + wake);
        }
        for (String competitor : COMPETITORS) grammar.put(competitor);
        return grammar.toString();
    }

    boolean accept(String voskJson, boolean isFinal, long audioMs) {
        if (!enabled || accepted) return false;
        if (audioMs < 0 || audioMs < lastAudioMs) {
            previousPartialForm = 0;
            lastAudioMs = audioMs;
            return false;
        }
        lastAudioMs = audioMs;
        try {
            if (isFinal) previousPartialForm = 0;
            JSONObject result = new JSONObject(voskJson == null ? "" : voskJson);
            String phrase = result.optString(isFinal ? "text" : "partial", "")
                    .toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
            if (phrase.matches("[a-z0-9 ]+")) {
                String[] tokens = phrase.split(" ");
                int wakeStart = findWake(tokens);
                if (wakeStart >= 0) {
                    boolean includesHey = wakeStart > 0 && !wake.startsWith("hey ")
                            && "hey".equals(tokens[wakeStart - 1]);
                    int start = includesHey ? wakeStart - 1 : wakeStart;
                    if (matchesReplyEcho(tokens, start, wakeStart + wakeWords.length)) {
                        accepted = isFinal
                                ? isConfident(result, tokens, start, wakeStart + wakeWords.length)
                                : stablePartial(includesHey ? 2 : 1, start, audioMs);
                        return accepted;
                    }
                }
            }
        } catch (JSONException malformed) {
            // Invalid recognizer results clear the partial candidate.
        }
        previousPartialForm = 0;
        return false;
    }

    private int findWake(String[] tokens) {
        int match = -1;
        for (int at = 0; at <= tokens.length - wakeWords.length; at++) {
            if (!sameWords(tokens, at, wakeWords, 0, wakeWords.length)) continue;
            if (match >= 0) return -1;
            match = at;
        }
        return match;
    }

    private boolean matchesReplyEcho(String[] tokens, int wakeStart, int wakeEnd) {
        if (wakeStart > replyWords.length
                || !sameWords(tokens, 0, replyWords, 0, wakeStart)) return false;
        int suffixLength = tokens.length - wakeEnd;
        if (suffixLength == 0) return true;
        for (int at = wakeStart; at <= replyWords.length - suffixLength; at++) {
            if (sameWords(tokens, wakeEnd, replyWords, at, suffixLength)) return true;
        }
        return false;
    }

    private static boolean sameWords(String[] a, int aStart, String[] b, int bStart, int count) {
        for (int offset = 0; offset < count; offset++) {
            if (!a[aStart + offset].equals(b[bStart + offset])) return false;
        }
        return true;
    }

    private boolean stablePartial(int form, int start, long audioMs) {
        if (form != previousPartialForm || start != previousPartialStart) {
            previousPartialForm = form;
            previousPartialStart = start;
            partialSinceMs = audioMs;
        }
        long requiredMs = form == 2 ? STABLE_HEY_PARTIAL_MS : STABLE_PARTIAL_MS;
        return audioMs - partialSinceMs >= requiredMs;
    }

    private static boolean isConfident(JSONObject result, String[] text, int wakeStart, int wakeEnd) {
        JSONArray tokens = result.optJSONArray("result");
        if (tokens == null || tokens.length() != text.length) return false;
        for (int index = 0; index < tokens.length(); index++) {
            JSONObject token = tokens.optJSONObject(index);
            if (token == null || !text[index].equals(token.optString("word", ""))) return false;
            if (index >= wakeStart && index < wakeEnd) {
                double confidence = token.optDouble("conf");
                if (!(confidence >= MIN_WORD_CONFIDENCE && confidence <= 1.0)) return false;
            }
        }
        return true;
    }

    private static String words(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }
}
