package com.memento.local.dialogue;

import com.memento.local.data.MemoryModels;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic offline command parser for natural Memento utterances:
 * - Teach: "This is my bedroom", "This is my study table in the bedroom",
 *   "Teach place Study Table in Bedroom"
 * - Remember: "I left my keys on the study table", "Remember my passport in the top drawer",
 *   "My keys are here", "I left my keys there", "I left my keys" (missing location)
 * - Recall: "Where did I leave my keys?", "Where are my keys?", "Find my wallet"
 */
public final class CommandParser {
    public enum IntentKind {
        TEACH, REMEMBER, RECALL, UNKNOWN
    }

    public static final class ParsedCommand {
        public final IntentKind kind;
        public final String placeName;
        public final MemoryModels.LocationKind locationKind;
        public final String parentPhrase; // nullable
        public final String objectPhrase;
        public final String locationPhrase; // nullable or "here"/"there"
        public final boolean deicticHere;
        public final boolean missingLocation;

        private ParsedCommand(
                IntentKind kind,
                String placeName,
                MemoryModels.LocationKind locationKind,
                String parentPhrase,
                String objectPhrase,
                String locationPhrase,
                boolean deicticHere,
                boolean missingLocation) {
            this.kind = kind;
            this.placeName = placeName;
            this.locationKind = locationKind;
            this.parentPhrase = parentPhrase;
            this.objectPhrase = objectPhrase;
            this.locationPhrase = locationPhrase;
            this.deicticHere = deicticHere;
            this.missingLocation = missingLocation;
        }

        public static ParsedCommand teach(String place, MemoryModels.LocationKind kind, String parent) {
            return new ParsedCommand(IntentKind.TEACH, place, kind, parent, null, null, false, false);
        }

        public static ParsedCommand remember(String obj, String loc, boolean deictic, boolean missingLoc) {
            return new ParsedCommand(IntentKind.REMEMBER, null, null, null, obj, loc, deictic, missingLoc);
        }

        public static ParsedCommand recall(String obj) {
            return new ParsedCommand(IntentKind.RECALL, null, null, null, obj, null, false, false);
        }

        public static ParsedCommand unknown() {
            return new ParsedCommand(IntentKind.UNKNOWN, null, null, null, null, null, false, false);
        }
    }

    private static final Pattern RECALL_WHERE_LEAVE = Pattern.compile(
            "^(?:where(?:\\s+(?:did\\s+i\\s+(?:leave|put|place|keep|set|store)|is|are|was|were|'s))?|find|locate|recall|look\\s+up)\\s+(.+?)[?!.]*$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern TEACH_THIS_IS = Pattern.compile(
            "^(?:this(?:\\s+place)?\\s+is|call\\s+this|name\\s+this|teach(?:\\s+a)?(?:\\s+place)?|add(?:\\s+a)?(?:\\s+(?:place|room|location|home|furniture|container|landmark))?)\\s+(.+?)[.!]*$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern PARENT_SPLIT = Pattern.compile(
            "^(.+?)\\s+(?:in|inside|within|under|on)\\s+(?:the\\s+|my\\s+)?(.+)$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern REMEMBER_WITH_PREP = Pattern.compile(
            "^(?:remember(?:\\s+that)?\\s+|save(?:\\s+that)?\\s+)?(?:i\\s+(?:left|put|placed|kept|stored|set|stashed)\\s+|my\\s+|the\\s+)?(.+?)\\s+(?:(?:is|are)\\s+)?(on|in|inside|at|by|near|under|next\\s+to|behind|beside|into|onto)\\s+(.+?)[.!]*$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern REMEMBER_DEICTIC = Pattern.compile(
            "^(?:remember(?:\\s+that)?\\s+)?(?:i\\s+(?:left|put|placed|kept|stored|set)\\s+|(?:my|the)\\s+)?(.+?)\\s+(?:(?:is|are)\\s+)?(here|right\\s+here|there|over\\s+there)[.!]*$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern PRONOUN = Pattern.compile(
            "^(?:i|you|he|she|we|they|it|this|that|these|those|im|youre|hes|shes|were|theyre|its|thats)$");

    private static final Pattern NON_OBJECT_TELEGRAPHIC = Pattern.compile(
            "^(?:what|who|why|how|when|where|come|stay|sit|stand|look|wait|stop|cancel|bye|hello|hi|hey|ok|okay|yes|no)$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern REMEMBER_MISSING_LOC = Pattern.compile(
            "^(?:remember(?:\\s+that)?\\s+)?(?:i\\s+(?:left|put|placed|kept|stored|set)\\s+)(.+?)[.!]*$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern DELETE_GUARD = Pattern.compile(
            "\\b(delete|erase|remove|wipe|forget|clear\\s+all)\\b",
            Pattern.CASE_INSENSITIVE);

    private CommandParser() {
    }

    public static boolean looksDestructive(String raw) {
        if (raw == null) return false;
        return DELETE_GUARD.matcher(raw.trim()).find();
    }

    public static ParsedCommand parse(String rawInput) {
        String text = TextNorm.cleanName(rawInput);
        if (text.isEmpty()) return ParsedCommand.unknown();

        // 1. Recall queries
        Matcher recall = RECALL_WHERE_LEAVE.matcher(text);
        if (recall.matches()) {
            String obj = TextNorm.stripPossessive(recall.group(1));
            if (!obj.isEmpty()) return ParsedCommand.recall(obj);
        }

        // 2. Teach commands ("This is my bedroom", "This is my study table in the bedroom")
        Matcher teach = TEACH_THIS_IS.matcher(text);
        if (teach.matches()) {
            return parseTeachBody(teach.group(1));
        }

        // 3. Remember deictic ("I left my keys here" / "My keys are there")
        Matcher deictic = REMEMBER_DEICTIC.matcher(text);
        if (deictic.matches()) {
            String obj = cleanObjectPhrase(deictic.group(1));
            String deicticWord = TextNorm.normalize(deictic.group(2));
            if (PRONOUN.matcher(TextNorm.normalize(obj)).matches()) {
                return ParsedCommand.remember(null, deicticWord, true, false);
            }
            if (!obj.isEmpty() && !NON_OBJECT_TELEGRAPHIC.matcher(obj).matches()) {
                return ParsedCommand.remember(obj, deicticWord, true, false);
            }
        }

        // 4. Remember with location preposition ("I left my keys on the study table")
        Matcher rem = REMEMBER_WITH_PREP.matcher(text);
        if (rem.matches()) {
            String rawObj = rem.group(1);
            String rawLoc = rem.group(3);
            // Guard against matching random non-remember sentences starting without verb/possessive.
            String lower = text.toLowerCase();
            boolean hasRememberCue = lower.startsWith("i left ")
                    || lower.startsWith("i put ")
                    || lower.startsWith("i placed ")
                    || lower.startsWith("i kept ")
                    || lower.startsWith("i stored ")
                    || lower.startsWith("i set ")
                    || lower.startsWith("remember ")
                    || lower.startsWith("save ")
                    || lower.startsWith("my ")
                    || lower.startsWith("the ")
                    || lower.contains(" is ")
                    || lower.contains(" are ");
            if (hasRememberCue) {
                String obj = cleanObjectPhrase(rawObj);
                String loc = TextNorm.stripPossessive(rawLoc);
                boolean isHere = loc.equalsIgnoreCase("here") || loc.equalsIgnoreCase("there");
                if (!obj.isEmpty() && !loc.isEmpty() && !PRONOUN.matcher(TextNorm.normalize(obj)).matches()) {
                    return ParsedCommand.remember(obj, loc, isHere, false);
                }
            }
        }

        // 5. Remember with missing location ("I left my keys")
        Matcher missingLoc = REMEMBER_MISSING_LOC.matcher(text);
        if (missingLoc.matches()) {
            String obj = cleanObjectPhrase(missingLoc.group(1));
            if (!obj.isEmpty() && !PRONOUN.matcher(TextNorm.normalize(obj)).matches()) {
                return ParsedCommand.remember(obj, null, false, true);
            }
        }

        return ParsedCommand.unknown();
    }

    static String placementItemAnswer(String text) {
        ParsedCommand parsed = parse(text);
        String item = parsed.kind == IntentKind.REMEMBER && parsed.deicticHere
                ? parsed.objectPhrase : parsed.kind == IntentKind.UNKNOWN ? cleanObjectPhrase(text) : null;
        String normalized = TextNorm.normalize(item);
        if (normalized.isEmpty() || PRONOUN.matcher(normalized).matches()
                || NON_OBJECT_TELEGRAPHIC.matcher(normalized).matches()) return "";
        return item;
    }

    /** Parses a place-name utterance inside focused Teach mode (accepts bare "Study Table" too). */
    public static ParsedCommand parsePlaceTeachUtterance(String rawInput) {
        String text = TextNorm.cleanName(rawInput).replaceAll("[.!?]+$", "").trim();
        if (text.isEmpty()) return ParsedCommand.unknown();
        Matcher teach = TEACH_THIS_IS.matcher(text);
        if (teach.matches()) {
            return parseTeachBody(teach.group(1));
        }
        return parseTeachBody(text);
    }

    private static ParsedCommand parseTeachBody(String body) {
        String stripped = TextNorm.stripPossessive(body).replaceAll("[.!?]+$", "").trim();
        if (stripped.isEmpty()) return ParsedCommand.unknown();

        String place = stripped;
        String parent = null;
        Matcher parentMatcher = PARENT_SPLIT.matcher(stripped);
        if (parentMatcher.matches()) {
            String left = TextNorm.stripPossessive(parentMatcher.group(1));
            String right = TextNorm.stripPossessive(parentMatcher.group(2));
            if (!left.isEmpty() && !right.isEmpty()) {
                place = left;
                parent = right;
            }
        }
        place = TextNorm.capitalize(place);
        MemoryModels.LocationKind kind = TextNorm.inferLocationKind(place);
        return ParsedCommand.teach(place, kind, parent == null ? null : TextNorm.capitalize(parent));
    }

    private static String cleanObjectPhrase(String raw) {
        String s = TextNorm.cleanName(raw)
                .replaceFirst("^(?i)(?:that\\s+)?i\\s+(?:left|put|placed|kept|stored|set|stashed)\\s+", "")
                .replaceFirst("^(?i)(?:my|the|a|an|our)\\s+", "")
                .replaceFirst("(?i)\\s+(?:is|are)$", "")
                .trim();
        return TextNorm.capitalize(s);
    }
}
