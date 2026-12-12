/**
 * Deterministic text helpers: normalization, light singularization and
 * conservative fuzzy matching. No network, no model, no hidden state.
 */

const FILLER_PREFIXES = [
  "please ",
  "could you ",
  "can you ",
  "do you know ",
  "do you remember ",
  "i need to know ",
  "tell me ",
  "memento ",
  "hey memento ",
  "ok ",
  "okay ",
];

export function cleanName(raw: string): string {
  return raw.replace(/\s+/g, " ").trim();
}

export function normalize(raw: string): string {
  return cleanName(raw)
    .toLowerCase()
    .replace(/[’']/g, "")
    .replace(/[^a-z0-9\s-]/g, " ")
    .replace(/\s+/g, " ")
    .trim();
}

/** Strip conversational filler from the front of a command. */
export function stripFiller(raw: string): string {
  let text = normalize(raw);
  let changed = true;
  while (changed) {
    changed = false;
    for (const prefix of FILLER_PREFIXES) {
      const p = normalize(prefix);
      if (text === p) {
        text = "";
        changed = true;
      } else if (text.startsWith(p + " ")) {
        text = text.slice(p.length + 1);
        changed = true;
      }
    }
  }
  return text;
}

/** Remove a leading possessive article: "my keys" -> "keys". */
export function stripPossessive(text: string): string {
  return text.replace(/^(my|our|the|a|an)\s+/i, "").trim();
}

const IRREGULAR: Record<string, string> = {
  glasses: "glasses",
  scissors: "scissors",
  keys: "key",
  headphones: "headphone",
  trousers: "trousers",
  papers: "paper",
};

/** Light, deterministic singularization used for matching only. */
export function singularize(word: string): string {
  if (IRREGULAR[word]) return IRREGULAR[word];
  if (word.length <= 3) return word;
  if (word.endsWith("ies") && word.length > 4) return word.slice(0, -3) + "y";
  if (word.endsWith("sses")) return word.slice(0, -2);
  if (word.endsWith("ses") || word.endsWith("xes") || word.endsWith("zes") || word.endsWith("ches") || word.endsWith("shes")) {
    return word.slice(0, -2);
  }
  if (word.endsWith("s") && !word.endsWith("ss") && !word.endsWith("us")) return word.slice(0, -1);
  return word;
}

/** Both the raw normalized form and a singularized variant. */
export function variants(text: string): string[] {
  const base = normalize(text);
  const singular = base
    .split(" ")
    .map((w) => singularize(w))
    .join(" ");
  return base === singular ? [base] : [base, singular];
}

export function levenshtein(a: string, b: string): number {
  if (a === b) return 0;
  if (a.length === 0) return b.length;
  if (b.length === 0) return a.length;
  let prev = Array.from({ length: b.length + 1 }, (_, i) => i);
  for (let i = 1; i <= a.length; i++) {
    const curr = [i];
    for (let j = 1; j <= b.length; j++) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      curr[j] = Math.min(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost);
    }
    prev = curr;
  }
  return prev[b.length];
}

/**
 * Compare two phrases. Returns 1 for an exact normalized match, 0.8 when one
 * phrase is a whole-word extension of the other ("blue notebook" vs
 * "notebook"), 0.6 for a small typo on a single word, and 0 otherwise.
 */
export function phraseSimilarity(a: string, b: string): number {
  const va = variants(a);
  const vb = variants(b);
  for (const x of va) {
    for (const y of vb) {
      if (x === y) return 1;
      if (x.length === 0 || y.length === 0) continue;
      if (` ${x} `.includes(` ${y} `) || ` ${y} `.includes(` ${x} `)) return 0.8;
    }
  }
  // Typo tolerance only for reasonably long single words.
  for (const x of va) {
    for (const y of vb) {
      if (!x.includes(" ") && !y.includes(" ") && x.length >= 5 && y.length >= 5) {
        if (levenshtein(x, y) <= 1) return 0.6;
      }
    }
  }
  return 0;
}
