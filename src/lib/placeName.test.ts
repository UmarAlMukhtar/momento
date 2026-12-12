import { describe, expect, it } from "vitest";
import { parsePlaceName } from "./placeName";

describe("parsePlaceName", () => {
  it("keeps a bare place name", () => {
    expect(parsePlaceName("Study Table")).toBe("Study Table");
    expect(parsePlaceName("Bedroom")).toBe("Bedroom");
  });

  it("removes natural spoken wrappers", () => {
    expect(parsePlaceName("This is my bedroom")).toBe("Bedroom");
    expect(parsePlaceName("this is my bedroom.")).toBe("Bedroom");
    expect(parsePlaceName("It's the study table")).toBe("Study table");
    expect(parsePlaceName("This is the kitchen")).toBe("Kitchen");
    expect(parsePlaceName("Call this the reading nook")).toBe("Reading nook");
    expect(parsePlaceName("Teach me that this is the garage")).toBe("Garage");
  });

  it("removes polite and hesitation fillers without inventing a name", () => {
    expect(parsePlaceName("Um, this is my bedroom, please.")).toBe("Bedroom");
    expect(parsePlaceName("   ")).toBe("");
    expect(parsePlaceName("This is my")).toBe("");
  });

  it("bounds the editable suggestion", () => {
    expect(parsePlaceName("a".repeat(120))).toHaveLength(80);
  });
});
