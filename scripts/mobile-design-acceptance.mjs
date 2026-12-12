/**
 * Mobile design acceptance for the two approved screens:
 *   1. immersive Add-photo viewfinder at 390px
 *   2. Library > Places two-column contact sheet
 *
 * The camera is Chromium's synthetic fake device, not a physical sensor.
 * Run against a production preview:
 *   BASE_URL=http://127.0.0.1:4173 node scripts/mobile-design-acceptance.mjs
 */
import { chromium } from "playwright-core";
import { mkdirSync } from "node:fs";

const BASE = process.env.BASE_URL ?? "http://127.0.0.1:4173";
const OUT = process.env.SHOT_DIR ?? "/home/ubuntu/verification";
mkdirSync(OUT, { recursive: true });

const results = [];
function record(step, ok, detail = "") {
  results.push({ step, ok, detail });
  console.log(`${ok ? "PASS" : "FAIL"} — ${step}${detail ? ` :: ${detail}` : ""}`);
}

const browser = await chromium.launch({
  executablePath: process.env.CHROME_PATH ?? "/usr/bin/chromium",
  headless: true,
  args: [
    "--no-sandbox",
    "--disable-dev-shm-usage",
    "--use-fake-device-for-media-stream",
    "--use-fake-ui-for-media-stream",
    ...(process.env.FAKE_VIDEO
      ? [`--use-file-for-fake-video-capture=${process.env.FAKE_VIDEO}`]
      : []),
  ],
});

const context = await browser.newContext({
  viewport: { width: 390, height: 844 },
  deviceScaleFactor: 2,
  permissions: ["camera"],
});
const page = await context.newPage();
page.on("pageerror", (error) => console.log(`PAGE ERROR: ${error.message}`));

async function addPlace(name, kind = "room") {
  await page.getByLabel("What is this place called?").fill(name);
  await page.getByLabel("What kind of place is it?").selectOption(kind);
  await page.getByRole("button", { name: "Add this place" }).click();
  await page.getByRole("link", { name, exact: true }).waitFor();
}

async function remember(objectName, placeLabel, { photo = false, note = "" } = {}) {
  await page.goto(`${BASE}/app/remember`);
  await page.getByLabel("What is the object?").fill(objectName);
  await page.getByLabel("Where is it?").selectOption({ label: placeLabel });
  if (note) await page.getByLabel("Any detail that helps").fill(note);
  if (photo) {
    await page.getByRole("button", { name: "Add a photo" }).click();
    await page.locator('video[aria-label="Live camera preview"]').waitFor();
    await page.waitForTimeout(700);
    await page.screenshot({ path: `${OUT}/memento-camera-390-synthetic.png` });
    await page.getByRole("button", { name: "Take photo" }).click();
    await page.locator('img[alt^="Photo to review"]').waitFor();
    await page.getByRole("button", { name: "Use this photo" }).click();
    await page.locator('img[alt^="User-confirmed photo of this spot"]').waitFor();
  }
  await page.getByRole("button", { name: "Review placement" }).click();
  await page.getByRole("dialog").waitFor();
  await page.getByRole("button", { name: "Confirm and save" }).click();
  await page.getByText("Saved to this browser").waitFor();
}

try {
  // Teach a room, a piece of furniture inside it, and a second room with a
  // child place. The Bedroom itself will deliberately have no photograph.
  await page.goto(`${BASE}/app/teach`);
  await addPlace("Bedroom", "room");
  await addPlace("Study Table", "furniture");
  await page.getByRole("button", { name: "Make top level" }).click();
  await addPlace("Kitchen", "room");
  await addPlace("Counter", "furniture");
  await page.getByRole("button", { name: "Make top level" }).click();
  await addPlace("Entryway", "room");

  // New place WITH a cover: open its existing Place detail, capture, confirm
  // Use this photo, then explicitly Save cover. Nothing is stored before Save.
  await page.goto(`${BASE}/app/library`);
  await page.getByRole("tab", { name: /Places/ }).click();
  await page.getByRole("link", { name: /Open Kitchen, text only/ }).click();
  await page.getByRole("heading", { name: "Kitchen", exact: true }).waitFor();
  await page.getByRole("button", { name: "Add a cover photo" }).click();
  await page.locator('video[aria-label="Live camera preview"]').waitFor();
  await page.waitForTimeout(400);
  await page.getByRole("button", { name: "Take photo" }).click();
  await page.locator('img[alt^="Photo to review"]').waitFor();
  await page.getByRole("button", { name: "Use this photo" }).click();
  record(
    "C1. Cover is a draft until explicit Save cover",
    (await page.locator('img[alt="User-confirmed cover photo for Kitchen"]').count()) === 0 &&
      (await page.getByRole("button", { name: "Save cover" }).count()) === 1,
  );
  await page.getByRole("button", { name: "Save cover" }).click();
  await page.locator('img[alt="User-confirmed cover photo for Kitchen"]').waitFor();
  record("C2. Save cover persists an explicit place cover", true);

  await remember("AmberFinch", "Bedroom → Study Table", {
    photo: true,
    note: "beside the brass tray",
  });
  await remember("SlateRobin", "Bedroom → Study Table", { note: "text only on purpose" });
  await remember("CopperLamp", "Bedroom", { note: "the room itself has no photo" });
  // A placement photo at Kitchen exists too, so the gallery must prefer the
  // explicitly confirmed place cover over it.
  await remember("CopperKettle", "Kitchen", { photo: true, note: "under the window" });

  await page.goto(`${BASE}/app/library`);
  await page.getByRole("tab", { name: /Places/ }).click();
  const sheet = page.getByRole("list", { name: "Places contact sheet" });
  await sheet.waitFor();
  await page.waitForTimeout(500);

  const tiles = sheet.locator("li");
  record("M1. Places uses the contact-sheet layout", (await tiles.count()) === 5, `${await tiles.count()} tiles`);
  record(
    "M2. Two-column CSS columns are active at 390px",
    (await sheet.evaluate((element) => getComputedStyle(element).columnCount)) === "2",
  );

  const tableTile = sheet.getByRole("link", { name: /Open Study Table/ });
  record("M3. Exact-place photograph appears on its own tile", (await tableTile.count()) === 1);
  record(
    "M4. The photograph is the real confirmed still",
    (await tableTile.locator('img[alt="User-confirmed photo for AmberFinch at Study Table"]').count()) === 1,
  );

  const kitchenTile = sheet.getByRole("link", { name: /Open Kitchen, place cover photo/ });
  record("C3. Explicit cover takes gallery priority over a placement photo", (await kitchenTile.count()) === 1);
  record(
    "C4. The tile shows the cover, not CopperKettle's placement photo",
    (await kitchenTile.locator('img[alt="User-confirmed cover photo for Kitchen"]').count()) === 1 &&
      (await kitchenTile.locator('img[alt*="CopperKettle"]').count()) === 0,
  );
  record("C5. Cover tile shows its confirmed date", /Place cover · [A-Z][a-z]{2} \d{1,2}, \d{4}/.test(await kitchenTile.innerText()));
  const dateText = await tableTile.innerText();
  record("M5. Tile shows the actual confirmed date", /\b[A-Z][a-z]{2} \d{1,2}, \d{4}\b/.test(dateText), dateText.split("\n")[0]);

  const bedroomTile = sheet.getByRole("link", { name: /Open Bedroom, text only/ });
  record("M6. Parent room has no borrowed child-place photo", (await bedroomTile.locator("img").count()) === 0);
  record("M7. Parent room tile is explicitly text-first", (await bedroomTile.innerText()).includes("Text only"));
  const bedroomContrast = await bedroomTile.evaluate((element) => {
    const name = Array.from(element.querySelectorAll("p")).find((p) => p.textContent?.trim() === "Bedroom");
    const parse = (value) => value.match(/\d+(?:\.\d+)?/g).slice(0, 3).map(Number);
    const luminance = (rgb) => {
      const channels = rgb.map((value) => {
        const c = value / 255;
        return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
      });
      return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2];
    };
    const foreground = luminance(parse(getComputedStyle(name).color));
    const background = luminance(parse(getComputedStyle(element).backgroundColor));
    const [light, dark] = foreground > background ? [foreground, background] : [background, foreground];
    return { ratio: (light + 0.05) / (dark + 0.05), color: getComputedStyle(name).color };
  });
  record("M8. Text-first tile label meets AA contrast", bedroomContrast.ratio >= 4.5, `${bedroomContrast.ratio.toFixed(1)}:1 · ${bedroomContrast.color}`);

  await page.screenshot({ path: `${OUT}/memento-places-390.png`, fullPage: true });

  // Explicit removal releases the cover; the exact-place placement photo
  // becomes the fallback without inventing anything.
  await kitchenTile.click();
  await page.getByRole("heading", { name: "Kitchen", exact: true }).waitFor();
  await page.getByRole("button", { name: "Remove cover" }).click();
  await page.getByRole("dialog").waitFor();
  await page.getByRole("dialog").getByRole("button", { name: "Remove cover", exact: true }).click();
  await page.getByText("Cover photo removed from Kitchen").waitFor();
  record(
    "C6. Removing a cover releases it from the place",
    (await page.locator('img[alt="User-confirmed cover photo for Kitchen"]').count()) === 0,
  );
  await page.goto(`${BASE}/app/library`);
  await page.getByRole("tab", { name: /Places/ }).click();
  const fallbackKitchen = sheet.getByRole("link", { name: /Open Kitchen, photo of CopperKettle/ });
  record("C7. Gallery falls back to the exact-place placement photo", (await fallbackKitchen.count()) === 1);

  await page.getByRole("searchbox", { name: "Search memories" }).fill("Study Table");
  await page.waitForTimeout(250);
  record("M9. Place search filters the contact sheet", (await tiles.count()) === 1, `${await tiles.count()} tile`);
  await page.getByRole("searchbox", { name: "Search memories" }).fill("");

  await bedroomTile.click();
  await page.getByRole("heading", { name: "Bedroom", exact: true }).waitFor();
  record("M10. A tile opens the actual location details", page.url().endsWith("/app/library/location"));
  record("M11. Location detail keeps real child and placement history", (await page.locator("main").innerText()).includes("Study Table"));

  await page.goto(`${BASE}/app/library`);
  await page.getByRole("tab", { name: /Places/ }).click();
  record("M12. Contact sheet survives a full page reload", (await sheet.locator("li").count()) === 5);
} catch (error) {
  record("UNEXPECTED", false, error.message);
  await page.screenshot({ path: `${OUT}/memento-mobile-failure.png`, fullPage: true });
} finally {
  await browser.close();
}

const passed = results.filter((result) => result.ok).length;
console.log(`\n${passed}/${results.length} mobile design checks passed`);
if (passed !== results.length) process.exitCode = 1;
