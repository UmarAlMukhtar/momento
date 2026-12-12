package com.memento.local;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/** The stricter gate used to display the camera before the original wake decision. */
final class FastWake {
    private static final double MIN_WORD_CONFIDENCE = 0.90;
    private static final String[] NOVA_RIVALS = {
            "no", "no but", "november", "hey nolan", "hey noah", "hey nora", "no more",
            "a new rover", "no vacancy", "know about", "supernova", "hey nobody",
            "hey over there", "hey nola", "hey normal", "hey norman"
    };

    private FastWake() {}

    static String exactPhrase(String wakeName) {
        String name = WakeMatcher.sanitizeWakeName(wakeName).replace('-', ' ')
                .replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        if (name.isEmpty()) return "";
        return name.startsWith("hey ") ? name : "hey " + name;
    }

    static String verificationGrammar(String wakeName) {
        String base = WakeMatcher.buildConstrainedVoskGrammarJson(wakeName);
        if (!"hey nova".equals(exactPhrase(wakeName))) return base;
        try {
            JSONArray grammar = new JSONArray(base);
            for (String rival : NOVA_RIVALS) grammar.put(rival);
            return grammar.toString();
        } catch (Exception malformed) {
            return "";
        }
    }

    static boolean verifies(String result, String exactPhrase) {
        if (result == null || exactPhrase == null || exactPhrase.isEmpty()) return false;
        try {
            JSONObject object = new JSONObject(result);
            if (!exactPhrase.equals(object.optString("text"))) return false;
            JSONArray words = object.optJSONArray("result");
            String[] expected = exactPhrase.split(" ");
            if (words == null || words.length() != expected.length) return false;
            double previousEnd = 0;
            for (int i = 0; i < expected.length; i++) {
                JSONObject word = words.getJSONObject(i);
                double start = word.optDouble("start", Double.NaN);
                double end = word.optDouble("end", Double.NaN);
                double confidence = word.optDouble("conf", Double.NaN);
                if (!expected[i].equals(word.optString("word"))
                        || !Double.isFinite(start) || start < previousEnd
                        || !Double.isFinite(end) || end <= start
                        || !Double.isFinite(confidence) || confidence < MIN_WORD_CONFIDENCE
                        || confidence > 1.0) return false;
                previousEnd = end;
            }
            return true;
        } catch (Exception malformed) {
            return false;
        }
    }
}
