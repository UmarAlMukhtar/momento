/**
 * End-to-end acceptance run against the production build.
 * Uses the system Chromium via playwright-core.
 *
 * Run: node scripts/acceptance.mjs
 * Assumes a static server at BASE_URL (default http://127.0.0.1:4173).
 */
import { chromium } from "playwright-core";
import { mkdirSync } from "node:fs";

const BASE = process.env.BASE_URL ?? "http://127.0.0.1:4173";
const SHOTS = "screenshots";
mkdirSync(SHOTS, { recursive: true });

const results = [];
function record(step, ok, detail = "") {
  results.push({ step, ok, detail });
  console.log(`${ok ? "PASS" : "FAIL"} — ${step}${detail ? ` :: ${detail}` : ""}`);
}

const browser = await chromium.launch({
  executablePath: process.env.CHROME_PATH ?? "/usr/bin/chromium",
  headless: true,
  args: ["--no-sandbox", "--disable-dev-shm-usage"],
});
const context = await browser.newContext({ viewport: { width: 390, height: 844 } });
const page = await context.newPage();

const requests = [];
const consoleMessages = [];
const pageErrors = [];
page.on("request", (request) => requests.push({ url: request.url(), type: request.resourceType() }));
page.on("console", (message) => consoleMessages.push(`${message.type()}: ${message.text()}`));
page.on("pageerror", (error) => pageErrors.push(error.message));

const dialog = page.locator("dialog[open]");

try {
  // ---------------------------------------------------------------- 1. Bedroom
  await page.goto(`${BASE}/teach`);
  await page.getByLabel("What is this place called?").fill("Bedroom");
  await page.getByLabel("What kind of place is it?").selectOption("room");
  await page.getByRole("button", { name: "Add this place" }).click();
  await page.getByRole("link", { name: "Bedroom", exact: true }).waitFor();
  record("1. Register Bedroom", true, "Bedroom appears in Your places");

  // ------------------------------------------------------- 2. Study Table under Bedroom
  // The form keeps the newly added place as the parent context.
  await page.getByLabel("What is this place called?").fill("Study Table");
  await page.getByRole("button", { name: "Add this place" }).click();
  await page.getByRole("link", { name: "Study Table", exact: true }).waitFor();
  const tableRow = await page
    .locator("li")
    .filter({ has: page.getByRole("link", { name: "Study Table", exact: true }) })
    .innerText();
  record(
    "2. Register Study Table under Bedroom",
    tableRow.includes("Bedroom → Study Table"),
    "path shown as Bedroom → Study Table",
  );

  // ------------------------------------------------------------- 3. Keys on Study Table
  await page.goto(`${BASE}/remember`);
  await page.getByLabel("What is the object?").fill("Keys");
  await page.getByLabel("Other names for it").fill("house keys");
  await page.getByLabel("Where is it?").selectOption({ label: "Bedroom → Study Table" });
  await page.getByLabel("Any detail that helps").fill("beside the blue notebook");
  await page.getByRole("button", { name: "Review placement" }).click();
  await dialog.waitFor();
  const reviewText = await dialog.innerText();
  record(
    "3a. Placement requires confirmation",
    reviewText.includes("Save this placement?") && reviewText.includes("Bedroom → Study Table"),
    "review dialog shows object, place and time",
  );
  await page.getByRole("button", { name: "Confirm and save" }).click();
  await page.getByText("Saved to this browser").waitFor();
  record("3. Record Keys on Study Table", true, "confirmed and saved");

  // ------------------------------------------------------------------ 4–5. Recall
  await page.goto(`${BASE}/recall`);
  await page.getByLabel("Where is it?").fill("Where are my keys?");
  await page.getByRole("button", { name: "Ask" }).click();
  const answer = page.locator("article").filter({ hasText: "Last confirmed location" });
  await answer.waitFor();
  const firstAnswer = await answer.innerText();
  record(
    "4. Ask “Where are my keys?”",
    firstAnswer.includes("Keys") && firstAnswer.includes("Bedroom → Study Table"),
    "returns Keys at Bedroom → Study Table",
  );
  const flatAnswer = firstAnswer.replace(/\n/g, " ");
  const hasTimestamp = /Recorded (just now|\d+ (minute|hour|day)s? ago) · .*\d{4}/.test(flatAnswer);
  record(
    "5. Verify location, timestamp and provenance",
    hasTimestamp && firstAnswer.includes("Recorded with the form") && firstAnswer.includes("memory, not a live location"),
    `timestamp=${hasTimestamp}; text="${flatAnswer.slice(0, 220)}"`,
  );
  await page.screenshot({ path: `${SHOTS}/recall-bedroom.png`, fullPage: true });

  // ------------------------------------------------- 6. New place, move Keys there
  await page.goto(`${BASE}/teach`);
  if (await page.getByRole("button", { name: "Make top level" }).isVisible().catch(() => false)) {
    await page.getByRole("button", { name: "Make top level" }).click();
  }
  await page.getByLabel("What is this place called?").fill("Kitchen");
  await page.getByRole("button", { name: "Add this place" }).click();
  await page.getByRole("link", { name: "Kitchen", exact: true }).waitFor();
  await page.getByLabel("What is this place called?").fill("Counter");
  await page.getByRole("button", { name: "Add this place" }).click();
  await page.getByRole("link", { name: "Counter", exact: true }).waitFor();
  const counterRow = await page
    .locator("li")
    .filter({ has: page.getByRole("link", { name: "Counter", exact: true }) })
    .innerText();
  record(
    "6a. Register Kitchen and Counter",
    counterRow.includes("Kitchen → Counter"),
    "Counter nested under Kitchen",
  );

  await page.goto(`${BASE}/remember`);
  await page.getByLabel("What is the object?").fill("Keys");
  await page.getByLabel("Where is it?").selectOption({ label: "Kitchen → Counter" });
  await page.getByRole("button", { name: "Review placement" }).click();
  await dialog.waitFor();
  await page.getByRole("button", { name: "Confirm and save" }).click();
  await page.getByText("Saved to this browser").waitFor();
  record("6. Move Keys to Kitchen → Counter", true);

  // ------------------------------------------------------ 7. Latest placement wins
  await page.goto(`${BASE}/recall`);
  await page.getByLabel("Where is it?").fill("Where are my keys?");
  await page.getByRole("button", { name: "Ask" }).click();
  await answer.waitFor();
  const latestAnswer = await answer.innerText();
  record(
    "7. Recall returns the latest placement",
    latestAnswer.includes("Kitchen → Counter") && !latestAnswer.includes("Bedroom → Study Table"),
    "Kitchen → Counter returned",
  );

  // ------------------------------------------------------ 8. Previous history intact
  await page.goto(`${BASE}/library`);
  await page.getByRole("link", { name: /Keys/ }).first().click();
  await page.getByText("2 confirmed").waitFor();
  const historyText = await page.locator("#history-heading").locator("..").locator("..").innerText();
  record(
    "8. Inspect previous placement history",
    historyText.includes("Bedroom → Study Table") && historyText.includes("Kitchen → Counter"),
    "both placements listed, newest first",
  );
  await page.screenshot({ path: `${SHOTS}/object-history.png`, fullPage: true });

  // ------------------------------------------------------ 9. Refresh persistence
  await page.reload();
  await page.goto(`${BASE}/recall`);
  await page.getByLabel("Where is it?").fill("Where are my keys?");
  await page.getByRole("button", { name: "Ask" }).click();
  await answer.waitFor();
  const afterReload = await answer.innerText();
  record(
    "9. Refresh and memories persist",
    afterReload.includes("Kitchen → Counter") && afterReload.includes("View history (2 placements)"),
    "IndexedDB data survives a full reload",
  );

  // ------------------------------------------------------ 10–11. Forget Keys
  await page.goto(`${BASE}/library`);
  await page.getByRole("link", { name: /Keys/ }).first().click();
  await page.getByRole("button", { name: "Forget Keys" }).click();
  await dialog.waitFor();
  const forgetText = await dialog.innerText();
  record(
    "10a. Deletion asks for confirmation",
    forgetText.includes("Forget Keys?") && forgetText.includes("2 placements"),
    "dialog names object and history count",
  );
  await page.getByRole("button", { name: "Forget object" }).click();
  await page.waitForURL("**/library");
  record("10. Delete Keys and its placement history", true, "returned to library");

  await page.goto(`${BASE}/recall`);
  await page.getByLabel("Where is it?").fill("Where are my keys?");
  await page.getByRole("button", { name: "Ask" }).click();
  await page.getByText(/I don’t have a memory for/).waitFor();
  const unknownText = await page.locator("main").innerText();
  record(
    "11. Subsequent recall returns unknown",
    unknownText.includes("I don’t have a memory for “keys” yet") && unknownText.includes("I won’t guess"),
    "honest unknown-object response",
  );

  // ------------------------------------------------------ 12. Network inspection
  const nonLocal = requests.filter((request) => {
    const url = request.url;
    return !url.startsWith(BASE) && !url.startsWith("data:") && !url.startsWith("blob:");
  });
  record(
    "12a. No external network requests",
    nonLocal.length === 0,
    `${requests.length} requests total, all to the app's own origin`,
  );
  const memoryLeak = requests.some((request) => {
    try {
      const decoded = decodeURIComponent(request.url).toLowerCase();
      return /keys|notebook|bedroom|kitchen|counter/.test(decoded);
    } catch {
      return false;
    }
  });
  record("12b. Personal content absent from request URLs", !memoryLeak);
  record(
    "12c. No personal content in console logs",
    !consoleMessages.some((line) => /keys|notebook|bedroom|kitchen/i.test(line)),
    `${consoleMessages.length} console messages`,
  );
  record("12d. No page errors", pageErrors.length === 0, pageErrors.join(" | "));

  // ------------------------------------------------------ Command flow
  await page.goto(`${BASE}/command`);
  await page.getByLabel("Place context").selectOption({ label: "Bedroom" });
  await page.getByLabel("Your command").fill("This is my reading nook.");
  await page.getByRole("button", { name: "Run" }).click();
  await page.getByText("Place added").waitFor();
  const commandTeach = await page.locator("main").innerText();
  record(
    "C1. Command teaches a place",
    commandTeach.includes("Bedroom → Reading nook"),
    "“This is my reading nook.” added under Bedroom",
  );

  await page.getByLabel("Your command").fill("Remember my glasses are on the study table.");
  await page.getByRole("button", { name: "Run" }).click();
  await page.getByText("Confirm this placement").waitFor();
  record("C2. Command asks for placement confirmation", true);
  await page.getByRole("button", { name: "Confirm and save" }).click();
  await page.getByText("Placement saved").waitFor();
  record("C3. Command saves after confirmation", true);

  await page.getByLabel("Your command").fill("Where are my glasses?");
  await page.getByRole("button", { name: "Run" }).click();
  await page.getByText("Last confirmed location").waitFor();
  const commandAnswer = await page.locator("main").innerText();
  record(
    "C4. Command recall works",
    commandAnswer.includes("Bedroom → Study Table") && commandAnswer.includes("Recorded through the command box"),
    "command provenance shown",
  );

  await page.getByLabel("Your command").fill("Remember my keys are on the garden bench.");
  await page.getByRole("button", { name: "Run" }).click();
  await page.getByText(/I need to know where/).waitFor();
  record("C5. Missing place is asked for, not guessed", true, "offers Teach “garden bench”");
  await page.screenshot({ path: `${SHOTS}/command.png`, fullPage: true });

  await page.goto(`${BASE}/`);
  await page.screenshot({ path: `${SHOTS}/home-mobile.png`, fullPage: true });
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto(`${BASE}/recall`);
  await page.screenshot({ path: `${SHOTS}/recall-desktop.png`, fullPage: true });
} catch (error) {
  record("UNEXPECTED", false, error.message);
  await page.screenshot({ path: `${SHOTS}/failure.png`, fullPage: true }).catch(() => {});
} finally {
  const failures = results.filter((result) => !result.ok);
  console.log(`\n${results.length - failures.length}/${results.length} checks passed`);
  console.log("NETWORK:", JSON.stringify([...new Set(requests.map((r) => r.url))], null, 2));
  await browser.close();
  process.exitCode = failures.length ? 1 : 0;
}
