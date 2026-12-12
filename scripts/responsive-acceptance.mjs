/**
 * Responsive presentation checks for the Memento redesign.
 *
 * Covers 320, 390, 768, 900 and 1440 px layouts, mobile/desktop navigation,
 * first-viewport actions, focus visibility, target sizes, reduced motion and
 * the dark opt-in camera review. Camera input here is Chromium's synthetic
 * device, not physical sensor evidence.
 *
 * Run: BASE_URL=http://127.0.0.1:4173 node scripts/responsive-acceptance.mjs
 */
import { chromium } from "playwright-core";
import { mkdirSync } from "node:fs";

const BASE = process.env.BASE_URL ?? "http://127.0.0.1:4173";
const OUT = process.env.SHOT_DIR ?? "/home/ubuntu/verification";
mkdirSync(OUT, { recursive: true });

const results = [];
function check(step, ok, detail = "") {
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
  ],
});

async function open(width, height) {
  const context = await browser.newContext({
    viewport: { width, height },
    deviceScaleFactor: 1,
    reducedMotion: "no-preference",
  });
  const page = await context.newPage();
  await page.goto(`${BASE}/`, { waitUntil: "networkidle" });
  await page.evaluate(() => document.fonts.ready);
  return { context, page };
}

try {
  for (const [name, width, height] of [
    ["320", 320, 700],
    ["390", 390, 844],
    ["tablet", 768, 1024],
    ["900", 900, 800],
    ["desktop", 1440, 900],
  ]) {
    const { context, page } = await open(width, height);
    const overflow = await page.evaluate(
      () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
    );
    check(`R-${name}. No horizontal overflow`, overflow <= 1, `overflow=${overflow}px`);
    await page.screenshot({ path: `${OUT}/redesign-${name}.png`, fullPage: false });
    await context.close();
  }

  for (const [name, width, height] of [
    ["320", 320, 700],
    ["390", 390, 844],
  ]) {
    const { context, page } = await open(width, height);
    const brand = page.getByRole("link", { name: "Memento home" });
    const search = page.getByRole("link", { name: "Search memories with Recall" });
    const bottom = page.locator('nav[aria-label="Primary mobile"]');

    check(`M-${name}. Mobile wordmark and Search shortcut are visible`, (await brand.isVisible()) && (await search.isVisible()));
    const brandBox = await brand.boundingBox();
    const searchBox = await search.boundingBox();
    check(
      `M-${name}. Wordmark is top left and Search is top right`,
      Boolean(brandBox && searchBox && brandBox.x <= 20 && brandBox.y <= 28 && searchBox.x > width / 2),
      `brand=(${brandBox?.x},${brandBox?.y}) searchX=${searchBox?.x}`,
    );
    check(
      `M-${name}. Header controls meet 44px targets`,
      Boolean(brandBox && searchBox && brandBox.height >= 44 && searchBox.height >= 44),
      `brand=${brandBox?.height} search=${searchBox?.height}`,
    );

    const labels = await bottom.getByRole("link").allInnerTexts();
    check(
      `M-${name}. Persistent Home/Remember/Recall/Library tabs`,
      (await bottom.isVisible()) &&
        ["Home", "Remember", "Recall", "Library"].every((label) => labels.includes(label)),
      labels.join(" / "),
    );
    const bottomBox = await bottom.boundingBox();
    check(
      `M-${name}. Bottom tabs sit on the viewport edge with a safe-area container`,
      Boolean(bottomBox && Math.abs(bottomBox.y + bottomBox.height - height) <= 1),
      bottomBox ? `bottom=${bottomBox.y + bottomBox.height}` : "missing",
    );
    const tabBoxes = await Promise.all(
      (await bottom.getByRole("link").all()).map((link) => link.boundingBox()),
    );
    check(
      `M-${name}. Every mobile tab meets 44px target height`,
      tabBoxes.every((box) => box && box.height >= 44),
      tabBoxes.map((box) => box?.height).join(", "),
    );

    const remember = page.getByRole("link", { name: "Remember something" });
    const recall = page.getByRole("link", { name: "Recall a location" });
    const rememberBox = await remember.boundingBox();
    const recallBox = await recall.boundingBox();
    const navTop = bottomBox?.y ?? height;
    check(
      `M-${name}. Real Remember and Recall actions are in the first viewport`,
      Boolean(
        rememberBox &&
          recallBox &&
          (await remember.isVisible()) &&
          (await recall.isVisible()) &&
          rememberBox.y + rememberBox.height < navTop &&
          recallBox.y + recallBox.height < navTop,
      ),
      `rememberBottom=${rememberBox && rememberBox.y + rememberBox.height} recallBottom=${recallBox && recallBox.y + recallBox.height} navTop=${navTop}`,
    );

    check(
      `M-${name}. Teach and Command are easy to find on Home`,
      (await page.locator('main a[href="/teach"]').count()) > 0 &&
        (await page.locator('main a[href="/command"]').count()) > 0,
    );

    await search.click();
    await page.waitForURL("**/recall");
    check(`M-${name}. Search shortcut opens clean Recall`, new URL(page.url()).pathname === "/recall" && new URL(page.url()).search === "");
    await page.getByRole("link", { name: "Home", exact: true }).last().click();
    await page.waitForURL(`${BASE}/`);

    for (const [label, path] of [
      ["Remember", "/remember"],
      ["Recall", "/recall"],
      ["Library", "/library"],
      ["Home", "/"],
    ]) {
      await bottom.getByRole("link", { name: label, exact: true }).click();
      await page.waitForURL(`**${path}`);
      check(`M-${name}. ${label} tab navigates to ${path}`, new URL(page.url()).pathname === path);
    }

    await page.goto(`${BASE}/`, { waitUntil: "networkidle" });
    await page.keyboard.press("Tab");
    check(`F-${name}. Skip link receives first focus`, await page.getByRole("link", { name: "Skip to main content" }).evaluate((el) => el === document.activeElement));
    await page.keyboard.press("Tab");
    const focusedBrand = await page.evaluate(() => document.activeElement?.getAttribute("aria-label"));
    const outline = await brand.evaluate((el) => {
      const s = getComputedStyle(el);
      return { width: s.outlineWidth, style: s.outlineStyle, color: s.outlineColor };
    });
    check(
      `F-${name}. Wordmark focus is visible`,
      focusedBrand === "Memento home" && outline.style === "solid" && parseFloat(outline.width) >= 2,
      JSON.stringify(outline),
    );
    await page.keyboard.press("Tab");
    const focusedSearch = await page.evaluate(() => document.activeElement?.getAttribute("aria-label"));
    check(`F-${name}. Search follows the wordmark in focus order`, focusedSearch === "Search memories with Recall");

    await page.emulateMedia({ reducedMotion: "reduce" });
    const motion = await remember.evaluate((el) => getComputedStyle(el).transitionDuration);
    check(`F-${name}. Reduced motion removes long transitions`, parseFloat(motion) <= 0.01, motion);
    await context.close();
  }

  for (const [name, width, height] of [
    ["900", 900, 800],
    ["desktop", 1440, 900],
  ]) {
    const { context, page } = await open(width, height);
    const primary = page.locator('nav[aria-label="Primary"]');
    const bottom = page.locator('nav[aria-label="Primary mobile"]');
    check(`D-${name}. Desktop navigation is horizontal and visible`, await primary.isVisible());
    const labels = await primary.getByRole("link").allInnerTexts();
    check(
      `D-${name}. All seven desktop routes are present`,
      ["Home", "Teach", "Remember", "Recall", "Library", "Command", "Privacy"].every((label) => labels.includes(label)),
      labels.join(" / "),
    );
    check(`D-${name}. No bottom navigation bar on desktop`, !(await bottom.isVisible()));

    const h1 = await page.locator("h1").innerText();
    check(
      `D-${name}. Editorial headline and short copy are present`,
      h1.replace(/\s+/g, " ").trim() === "Remember where you left it." &&
        (await page.locator("h1 + p").innerText()).length > 40,
    );
    check(
      `D-${name}. Remember and Recall actions are visible`,
      (await page.getByRole("link", { name: "Remember something" }).isVisible()) &&
        (await page.getByRole("link", { name: "Recall a location" }).isVisible()),
    );
    const heroImg = page.locator('img[alt*="silver house keys"]');
    check(`D-${name}. Bundled editorial illustration is present`, (await heroImg.count()) === 1);
    const workspace = page.locator("section").filter({ hasText: "Recently remembered" }).first();
    const workspaceBox = await workspace.boundingBox();
    check(
      `D-${name}. Functional workspace spans the desktop canvas`,
      Boolean(workspaceBox && workspaceBox.width >= Math.min(760, width - 100)),
      workspaceBox ? `workspaceWidth=${workspaceBox.width}` : "missing",
    );

    await page.keyboard.press("Tab");
    await page.keyboard.press("Tab");
    const brandFocus = await page.evaluate(() => document.activeElement?.getAttribute("aria-label"));
    check(`D-${name}. Desktop focus starts on the clickable wordmark`, brandFocus === "Memento home");
    await page.getByRole("link", { name: "Command", exact: true }).click();
    await page.waitForURL("**/command");
    check(`D-${name}. Desktop Command route remains available`, new URL(page.url()).pathname === "/command");
    await context.close();
  }

  // Dark camera surround and explicit controls at mobile width.
  {
    const { context, page } = await open(390, 844);
    await page.goto(`${BASE}/teach`, { waitUntil: "networkidle" });
    await page.getByLabel("What is this place called?").fill("CameraCheck");
    await page.getByRole("button", { name: "Add this place" }).click();
    await page.getByRole("link", { name: "CameraCheck", exact: true }).waitFor();
    await page.goto(`${BASE}/remember`, { waitUntil: "networkidle" });
    await page.getByRole("button", { name: "Add a photo" }).click();
    const video = page.locator('video[aria-label="Live camera preview"]');
    await video.waitFor();
    const shell = page.locator(".camera-shell");
    const shellColor = await shell.evaluate((el) => getComputedStyle(el).backgroundColor);
    check(
      "CAM. Live camera uses a dark surround with separate Stop and Shutter controls",
      shellColor === "rgb(11, 16, 32)" &&
        (await page.getByRole("button", { name: "Stop camera" }).isVisible()) &&
        (await page.getByRole("button", { name: "Take photo" }).isVisible()),
      `background=${shellColor}`,
    );
    await page.getByRole("button", { name: "Take photo" }).scrollIntoViewIfNeeded();
    await page.screenshot({ path: `${OUT}/redesign-camera-390.png`, fullPage: false });
    await page.getByRole("button", { name: "Take photo" }).click();
    await page.locator('img[alt^="Photo to review"]').waitFor();
    check(
      "CAM. Review exposes Use, Retake and Cancel with camera off",
      (await page.getByRole("button", { name: "Use this photo" }).isVisible()) &&
        (await page.getByRole("button", { name: "Retake" }).isVisible()) &&
        (await page.getByRole("button", { name: "Cancel", exact: true }).isVisible()) &&
        (await page.locator("video").count()) === 0,
    );
    await page.screenshot({ path: `${OUT}/redesign-camera-review-390.png`, fullPage: false });
    await page.getByRole("button", { name: "Cancel", exact: true }).click();
    check("CAM. Cancel leaves no retained still", (await page.locator('img[alt^="User-confirmed photo of this spot"]').count()) === 0);
    await context.close();
  }
} finally {
  await browser.close();
}

const passed = results.filter((r) => r.ok).length;
console.log(`\n${passed}/${results.length} responsive checks passed`);
if (passed !== results.length) process.exitCode = 1;
