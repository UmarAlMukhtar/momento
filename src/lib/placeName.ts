const LEADING_FILLER = /^(?:(?:hi|hey|okay|ok|um|uh)[, ]+)+/i;

const PLACE_PREFIXES = [
  /^please\s+/i,
  /^teach\s+(?:me\s+)?(?:that\s+)?(?:this|it|the place)\s+(?:is|as)\s+(?:my|our|the)?\s*/i,
  /^(?:this|that|it)(?:'s|\s+is)\s+(?:my|our|the)\s+/i,
  /^(?:this|that|it)(?:'s| is)\s+/i,
  /^(?:this|that)\s+place\s+is\s+/i,
  /^call\s+(?:this|it)\s+(?:my|our|the)?\s*/i,
  /^(?:name|label)\s+(?:this|it)\s+(?:my|our|the)?\s*/i,
  /^(?:my|our)\s+/i,
];


/**
 * Speech in the Teach session is only ever a place-name suggestion. Strip
 * common spoken wrappers, trim punctuation and return a bounded editable name.
 * This function never interprets commands or changes storage.
 */
export function parsePlaceName(input: string): string {
  let value = input.replace(/\s+/g, " ").trim();
  if (!value) return "";

  value = value.replace(LEADING_FILLER, "");
  let changed = true;
  while (changed) {
    changed = false;
    for (const prefix of PLACE_PREFIXES) {
      const next = value.replace(prefix, "").trim();
      if (next !== value && next) {
        value = next;
        changed = true;
      }
    }
  }

  value = value.replace(/[\s,;:.!?]*(?:please|thanks|thank you)[\s.!?,;:]*$/i, "").trim();
  value = value.replace(/[.!?,;:]+$/g, "").trim();
  value = value.replace(/^["“”']+|["“”']+$/g, "").trim();
  value = value.replace(/\s+/g, " ").slice(0, 80).trim();

  if (!value || /^(?:my|our|the)$/i.test(value) || /^(?:this|that|it)(?:'s|\s+is)(?:\s+(?:my|our|the))?$/i.test(value)) return "";
  if (value === value.toLowerCase()) {
    value = value.charAt(0).toUpperCase() + value.slice(1);
  }
  return value;
}
