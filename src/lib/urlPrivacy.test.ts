import { describe, expect, it } from "vitest";
import { cleanPathname, safeAddress } from "./urlPrivacy";

const MARKER = "ZirconHarbor";
const NOTE = "behind-the-brass-heron";

describe("safeAddress", () => {
  it("drops a recall query without echoing its content", () => {
    expect(safeAddress("/recall", `?q=${MARKER}`, "")).toBe("/recall");
    expect(safeAddress("/recall", `?q=${encodeURIComponent(`Where are my ${MARKER}?`)}`, "")).toBe(
      "/recall",
    );
  });

  it("drops object name, alias, note and placement IDs from remember URLs", () => {
    const search = `?objectName=${MARKER}&aliases=${NOTE}&note=${NOTE}&locationId=0b7c9e10-6a11-4d2e-9f30-1a2b3c4d5e6f`;
    expect(safeAddress("/remember", search, "")).toBe("/remember");
  });

  it("collapses legacy object and place identifier paths", () => {
    expect(safeAddress("/library/objects/0b7c9e10-6a11-4d2e-9f30-1a2b3c4d5e6f", "", "")).toBe(
      "/app/library",
    );
    expect(safeAddress("/library/locations/0b7c9e10-6a11-4d2e-9f30-1a2b3c4d5e6f", "", "")).toBe(
      "/app/library",
    );
    expect(safeAddress("/library/objects/0b7c9e10/history", "?q=x", "#Keys")).toBe("/app/library");
    expect(
      safeAddress("/app/library/objects/0b7c9e10-6a11-4d2e-9f30-1a2b3c4d5e6f", "?q=x", "#Keys"),
    ).toBe("/app/library");
  });

  it("keeps ordinary routes untouched and never adds a query", () => {
    expect(safeAddress("/", "", "")).toBe("/");
    expect(safeAddress("/teach", "", "")).toBe("/teach");
    expect(safeAddress("/library/object", "", "")).toBe("/library/object");
    expect(safeAddress("/library/location", "", "")).toBe("/library/location");
    expect(safeAddress("/recall", "", "")).not.toContain("?");
  });

  it("preserves only the skip-link fragment and drops content hashes", () => {
    expect(safeAddress("/recall", "", "#main")).toBe("/recall#main");
    expect(safeAddress("/recall", "", `#${MARKER}`)).toBe("/recall");
    expect(safeAddress("/library", "?q=x", "#main")).toBe("/library#main");
  });
});

describe("cleanPathname", () => {
  it("does not treat the new clean detail routes as legacy IDs", () => {
    expect(cleanPathname("/library/object")).toBe("/library/object");
    expect(cleanPathname("/library/location")).toBe("/library/location");
  });

  it("leaves unrelated paths alone", () => {
    expect(cleanPathname("/library")).toBe("/library");
    expect(cleanPathname("/library/objects")).toBe("/library/objects");
    expect(cleanPathname("/privacy")).toBe("/privacy");
  });
});
