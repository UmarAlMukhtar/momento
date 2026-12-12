package com.memento.local.dialogue;

import com.memento.local.data.MemoryModels;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Pure-Java deterministic text normalization and fuzzy similarity helpers. */
public final class TextNorm {
    private TextNorm() {
    }

    public static String cleanName(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("\\s+", " ").trim();
    }

    public static String capitalize(String raw) {
        String cleaned = cleanName(raw);
        if (cleaned.isEmpty()) return "";
        if (cleaned.equals(cleaned.toLowerCase(Locale.ROOT))) {
            String[] words = cleaned.split(" ");
            StringBuilder sb = new StringBuilder(cleaned.length());
            for (int i = 0; i < words.length; i++) {
                if (i > 0) sb.append(' ');
                String w = words[i];
                if (!w.isEmpty()) {
                    sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
                }
            }
            return sb.toString();
        }
        return cleaned;
    }

    public static String normalize(String raw) {
        if (raw == null) return "";
        return raw.toLowerCase(Locale.ROOT)
                .replaceAll("['’]", "")
                .replaceAll("[^a-z0-9]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    public static String stripPossessive(String raw) {
        String cleaned = cleanName(raw);
        return cleaned.replaceFirst("^(?i)(?:my|the|a|an|our|this|that)\\s+", "").trim();
    }

    public static double phraseSimilarity(String a, String b) {
        String na = normalize(a);
        String nb = normalize(b);
        if (na.isEmpty() || nb.isEmpty()) return 0.0;
        if (na.equals(nb)) return 1.0;
        if (na.contains(nb) || nb.contains(na)) {
            int shorter = Math.min(na.length(), nb.length());
            int longer = Math.max(na.length(), nb.length());
            return 0.72 + 0.25 * ((double) shorter / (double) longer);
        }
        Set<String> ta = new HashSet<>(Arrays.asList(na.split(" ")));
        Set<String> tb = new HashSet<>(Arrays.asList(nb.split(" ")));
        int overlap = 0;
        for (String t : ta) {
            if (tb.contains(t)) overlap++;
        }
        int union = ta.size() + tb.size() - overlap;
        double jaccard = union == 0 ? 0.0 : (double) overlap / (double) union;
        int dist = levenshtein(na, nb);
        int maxLen = Math.max(na.length(), nb.length());
        double editSim = maxLen == 0 ? 0.0 : 1.0 - ((double) dist / (double) maxLen);
        return Math.max(jaccard, editSim * 0.92);
    }

    public static MemoryModels.LocationKind inferLocationKind(String name) {
        String n = normalize(name);
        if (n.matches(".*\\b(home|house|flat|apartment|building|office)\\b.*")) {
            return MemoryModels.LocationKind.HOME;
        }
        if (n.matches(".*\\b(drawer|box|bag|basket|case|pouch|bin|jar|tin|tray|chest|folder|cabinet|cupboard|safe|pocket|backpack|suitcase)\\b.*")) {
            return MemoryModels.LocationKind.CONTAINER;
        }
        if (n.matches(".*\\b(table|desk|shelf|shelves|wardrobe|closet|dresser|nightstand|bedside|sofa|couch|chair|bench|counter|worktop|mantel|rack|stand|bookcase|sideboard)\\b.*")) {
            return MemoryModels.LocationKind.FURNITURE;
        }
        if (n.matches(".*\\b(room|bedroom|kitchen|study|living|lounge|bathroom|hall|hallway|garage|attic|basement|balcony|porch|studio|nursery)\\b.*")) {
            return MemoryModels.LocationKind.ROOM;
        }
        if (n.matches(".*\\b(door|window|wall|corner|hook|peg|entry|entrance|stair|stairs|mirror|fridge|fireplace)\\b.*")) {
            return MemoryModels.LocationKind.LANDMARK;
        }
        return MemoryModels.LocationKind.OTHER;
    }

    private static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] curr = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            curr[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[b.length()];
    }
}
