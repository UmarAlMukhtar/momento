import { describe, expect, it } from "vitest";
import { inferLocationKind, parseCommand } from "./parser";

describe("parseCommand — teach", () => {
  it("parses 'This is my bedroom.'", () => {
    expect(parseCommand("This is my bedroom.")).toMatchObject({
      intent: "teach",
      name: "bedroom",
      kind: "room",
    });
  });

  it("parses 'This is my study table'", () => {
    expect(parseCommand("This is my study table")).toMatchObject({
      intent: "teach",
      name: "study table",
      kind: "furniture",
    });
  });

  it("parses explicit registration commands", () => {
    expect(parseCommand("Add location Top Drawer")).toMatchObject({
      intent: "teach",
      name: "Top Drawer",
      kind: "container",
    });
    expect(parseCommand("Teach me that this is the kitchen")).toMatchObject({
      intent: "teach",
      name: "kitchen",
      kind: "room",
    });
  });
});

describe("parseCommand — remember", () => {
  it("parses 'Remember my keys are on the study table.'", () => {
    expect(parseCommand("Remember my keys are on the study table.")).toEqual({
      intent: "remember",
      objectName: "keys",
      location: { type: "explicit", phrase: "study table" },
      raw: "Remember my keys are on the study table.",
    });
  });

  it("parses a bare placement statement", () => {
    expect(parseCommand("My passport is in the top drawer")).toMatchObject({
      intent: "remember",
      objectName: "passport",
      location: { type: "explicit", phrase: "top drawer" },
    });
  });

  it("parses 'Keys, here.' with an implicit current place", () => {
    expect(parseCommand("Keys, here.")).toMatchObject({
      intent: "remember",
      objectName: "Keys",
      location: { type: "here" },
    });
  });

  it("parses 'put my keys on the table'", () => {
    expect(parseCommand("put my keys on the table")).toMatchObject({
      intent: "remember",
      objectName: "keys",
      location: { type: "explicit", phrase: "table" },
    });
  });

  it("keeps multi-word prepositional locations", () => {
    expect(parseCommand("Remember my glasses are next to the blue notebook")).toMatchObject({
      intent: "remember",
      objectName: "glasses",
      location: { type: "explicit", phrase: "blue notebook" },
    });
  });
});

describe("parseCommand — recall", () => {
  it.each([
    ["Where are my keys?", "keys"],
    ["where is my passport", "passport"],
    ["Where's the charger?", "charger"],
    ["where did I put my wallet", "wallet"],
    ["Find my headphones", "headphones"],
    ["Do you know where my keys are?", "keys"],
  ])("parses %s", (query, expected) => {
    expect(parseCommand(query)).toMatchObject({ intent: "recall", objectName: expected });
  });
});

describe("parseCommand — forget", () => {
  it("parses 'Forget my keys.'", () => {
    expect(parseCommand("Forget my keys.")).toMatchObject({ intent: "forget", objectName: "keys" });
  });

  it("parses 'delete my keys from memory'", () => {
    expect(parseCommand("delete my keys from memory")).toMatchObject({
      intent: "forget",
      objectName: "keys",
    });
  });
});

describe("parseCommand — honest fallbacks", () => {
  it("returns empty for whitespace", () => {
    expect(parseCommand("   ").intent).toBe("empty");
  });

  it("returns unknown rather than guessing", () => {
    const result = parseCommand("The weather is nice today and I have many things to do");
    expect(result.intent).toBe("unknown");
  });

  it("recognises help", () => {
    expect(parseCommand("help").intent).toBe("help");
  });
});

describe("inferLocationKind", () => {
  it("infers common kinds", () => {
    expect(inferLocationKind("Home")).toBe("home");
    expect(inferLocationKind("Kitchen")).toBe("room");
    expect(inferLocationKind("Wardrobe")).toBe("furniture");
    expect(inferLocationKind("Blue box")).toBe("container");
    expect(inferLocationKind("Garden gate")).toBe("other");
  });
});
