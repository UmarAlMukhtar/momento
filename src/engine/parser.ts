/**
 * Deterministic command parser.
 *
 * Every command is interpreted with plain string rules. There is no model,
 * no network request and no hidden inference: the same input always produces
 * the same parse result, and anything ambiguous is reported as unknown so the
 * interface can ask a follow-up question instead of guessing.
 */

import type { LocationKind } from "./types";
import { cleanName, normalize, stripFiller, stripPossessive } from "./text";

export type RememberLocation =
  | { type: "explicit"; phrase: string }
  | { type: "here" }
  | { type: "missing" };

export type ParsedCommand =
  | { intent: "teach"; name: string; kind: LocationKind; raw: string }
  | { intent: "remember"; objectName: string; location: RememberLocation; raw: string }
  | { intent: "recall"; objectName: string; raw: string }
  | { intent: "forget"; objectName: string; raw: string }
  | { intent: "help"; raw: string }
  | { intent: "empty"; raw: string }
  | { intent: "unknown"; raw: string; reason: string };

const KIND_WORDS: ReadonlyArray<{ pattern: RegExp; kind: LocationKind }> = [
  { pattern: /\b(home|house|flat|apartment|building|hostel|dorm)\b/, kind: "home" },
  { pattern: /\b(drawer|box|basket|bin|bag|backpack|suitcase|pouch|jar|tin|container|case|wallet|pocket)\b/, kind: "container" },
  { pattern: /\b(desk|table|bed|sofa|couch|chair|wardrobe|dresser|shelf|bookcase|sideboard|nightstand|cabinet|counter)\b/, kind: "furniture" },
  { pattern: /\b(bedroom|kitchen|bathroom|living room|lounge|dining room|study|office|garage|hallway|corridor|balcony|attic|basement|laundry|nursery|toilet|entrance)\b/, kind: "room" },
];

export function inferLocationKind(name: string): LocationKind {
  const n = normalize(name);
  for (const { pattern, kind } of KIND_WORDS) {
    if (pattern.test(n)) return kind;
  }
  return "other";
}

function tidyName(raw: string): string {
  return cleanName(raw.replace(/[.?!,;:]+$/g, "").replace(/^[,;:\s]+/g, ""));
}

const TEACH_PATTERNS: ReadonlyArray<RegExp> = [
  /^(?:this is|this is called)\s+(?:my\s+|the\s+|our\s+)?(.+)$/i,
  /^(?:teach(?:\s+me)?(?:\s+that)?|learn)\s+(?:this is\s+)?(?:my\s+|the\s+|our\s+)?(.+)$/i,
  /^(?:add|create|register|save|new)\s+(?:a\s+|an\s+|the\s+)?(?:new\s+)?(?:location|place|room|spot)\s*:?\s+(.+)$/i,
  /^(?:call this place|name this place)\s+(.+)$/i,
];

const RECALL_PATTERNS: ReadonlyArray<RegExp> = [
  /^(?:where\s+(?:did|have)\s+i\s+(?:put|leave|place|keep))\s+(?:my|our|the)?\s*(.+)$/i,
  /^(?:where(?:'s|\s+is|\s+are|\s+was|\s+were))\s+(?:my|our|the|a|an)?\s*(.+)$/i,
  /^(?:find|locate|look up|search for)\s+(?:my|our|the)?\s*(.+)$/i,
  /^(?:do you (?:know|remember) where)\s+(?:my|our|the)?\s*(.+?)(?:\s+(?:is|are))?$/i,
];

const FORGET_PATTERNS: ReadonlyArray<RegExp> = [
  /^(?:forget|remove|delete|erase)\s+(?:about\s+)?(?:my|our|the)?\s*(.+?)(?:\s+from (?:my )?memory)?$/i,
  /^(?:i don'?t need to remember|stop remembering)\s+(?:my|our|the)?\s*(.+)$/i,
];

const REMEMBER_PATTERNS: ReadonlyArray<RegExp> = [
  /^(?:remember(?: that)?|note(?: that)?|save(?: that)?|record(?: that)?)\s+(?:my|our|the|a|an)?\s*(.+?)\s+(?:are|is)\s+(?:located\s+)?(?:on|in|at|inside|under|beside|near|next to|within|by|behind|above|below|on top of|in front of)\s+(.+)$/i,
  /^(?:remember(?: that)?|note(?: that)?|save(?: that)?|record(?: that)?)\s+(?:my|our|the|a|an)?\s*(.+?)\s+(?:on|in|at|inside|under|beside|near|next to|within|by|behind|above|below|on top of|in front of)\s+(.+)$/i,
  /^(?:my|our)\s+(.+?)\s+(?:are|is)\s+(?:located\s+)?(?:on|in|at|inside|under|beside|near|next to|within|by|behind|above|below|on top of|in front of)\s+(.+)$/i,
  /^(?:put|place|leave)\s+(?:my|our|the)?\s*(.+?)\s+(?:on|in|at|inside|under|beside|near|next to|within|by|behind|above|below|on top of|in front of)\s+(.+)$/i,
  /^(?:remember(?: that)?|save|record)\s+(?:my|our|the)?\s*(.+?)\s*,?\s+(?:here|right here)$/i,
  /^(.+?)\s*,\s*(?:here|right here)$/i,
];

function parseRemember(body: string): ParsedCommand | null {
  const text = tidyName(body);
  if (!text) return null;
  for (const pattern of REMEMBER_PATTERNS) {
    const match = text.match(pattern);
    if (!match) continue;
    const objectName = tidyName(stripPossessive(tidyName(match[1])));
    const locationRaw = match[2] ? tidyName(match[2]) : "";
    if (!objectName) continue;
    if (!match[2]) {
      return { intent: "remember", objectName, location: { type: "here" }, raw: body };
    }
    const locationPhrase = tidyName(stripPossessive(locationRaw));
    if (!locationPhrase || locationPhrase === "here" || locationPhrase === "right here") {
      return { intent: "remember", objectName, location: { type: "here" }, raw: body };
    }
    return { intent: "remember", objectName, location: { type: "explicit", phrase: locationPhrase }, raw: body };
  }
  return null;
}

export function parseCommand(input: string): ParsedCommand {
  const raw = input ?? "";
  const normalized = stripFiller(raw);
  if (!normalized) return { intent: "empty", raw };

  if (/^(help|what can you do|commands?|how do i use (this|you))$/.test(normalized)) {
    return { intent: "help", raw };
  }

  // Teach before recall so "this is my bedroom" is never mistaken for a query.
  if (/^(this is|teach|learn|add|create|register|save|new|call this|name this)\b/.test(normalized)) {
    for (const pattern of TEACH_PATTERNS) {
      const match = raw.trim().match(pattern);
      if (!match) continue;
      const name = tidyName(stripPossessive(tidyName(match[1])));
      if (name) {
        return { intent: "teach", name, kind: inferLocationKind(name), raw };
      }
    }
  }

  for (const pattern of RECALL_PATTERNS) {
    const match = raw.trim().match(pattern);
    if (!match) continue;
    const objectName = tidyName(stripPossessive(tidyName(match[1]))).replace(/\s+(?:is|are|was|were)$/i, "");
    if (objectName && !/^(you|i|we|it|there|this|that)$/.test(normalize(objectName))) {
      return { intent: "recall", objectName, raw };
    }
  }

  for (const pattern of FORGET_PATTERNS) {
    const match = raw.trim().match(pattern);
    if (!match) continue;
    const objectName = tidyName(stripPossessive(tidyName(match[1])));
    if (objectName) return { intent: "forget", objectName, raw };
  }

  const remember = parseRemember(raw);
  if (remember) return remember;

  // A bare "keys, here" is covered above; a bare noun is not a command.
  return {
    intent: "unknown",
    raw,
    reason:
      "I couldn’t tell whether that was a place, a placement, a question or a request to forget something.",
  };
}

export const COMMAND_EXAMPLES = [
  "This is my bedroom.",
  "Remember my keys are on the study table.",
  "Where are my keys?",
  "Forget my keys.",
] as const;
