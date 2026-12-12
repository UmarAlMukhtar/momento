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

    await page.goto(`${BASE}/`, { waitUntil: "networkidle" });
    await page.keyboard.press("Tab");
    await page.keyboard.press("Enter");
    await page.waitForTimeout(50);
    check(
      `F-${name}. Skip link moves keyboard focus to the main landmark`,
      (await page.evaluate(() => document.activeElement?.id)) === "main",
    );
    await context.close();
  }

  for (const [name, width, height] of [
    ["900", 900, 800],
    ["desktop", 1440, 900],
  ]) {
    const { context, page } = await open(width, height);
    const primary = page.locator('nav[aria-label="Primary"]');
    const bottom = page.locator('nav[aria-label="Primary mobile"]');
    const desktopSearch = page.getByRole("link", { name: "Search memories", exact: true });
    check(`D-${name}. Desktop navigation is horizontal and visible`, await primary.isVisible());
    const primaryStyle = await primary.evaluate((el) => {
      const s = getComputedStyle(el);
      return { display: s.display, visibility: s.visibility };
    });
    const bottomStyle = await bottom.evaluate((el) => getComputedStyle(el).display);
    const bodyColor = await page.evaluate(() => getComputedStyle(document.body).backgroundColor);
    check(
      `D-${name}. Computed desktop CSS uses the horizontal shell and porcelain canvas`,
      primaryStyle.display === "flex" &&
        primaryStyle.visibility === "visible" &&
        bottomStyle === "none" &&
        bodyColor === "rgb(246, 247, 250)",
      `nav=${JSON.stringify(primaryStyle)} bottom=${bottomStyle} body=${bodyColor}`,
    );
    const labels = await primary.getByRole("link").allInnerTexts();
    check(
      `D-${name}. Six desktop routes plus the consolidated Search route are present`,
      ["Home", "Teach", "Remember", "Library", "Command", "Privacy"].every((label) => labels.includes(label)) &&
        (await desktopSearch.isVisible()),
      labels.join(" / "),
    );
    const primaryBox = await primary.boundingBox();
    const searchBox = await desktopSearch.boundingBox();
    check(
      `D-${name}. Search sits at the far right of the desktop header`,
      Boolean(
        primaryBox &&
          searchBox &&
          searchBox.x > primaryBox.x + primaryBox.width &&
          searchBox.x + searchBox.width >= width - 150,
      ),
      `navRight=${primaryBox && primaryBox.x + primaryBox.width} search=(${searchBox?.x},${searchBox?.width})`,
    );
    check(`D-${name}. No bottom navigation bar on desktop`, !(await bottom.isVisible()));

    const h1 = await page.locator("h1").innerText();
    check(
      `D-${name}. Editorial headline and short copy are present`,
      h1.replace(/\s+/g, " ").trim() === "Remember where you left it." &&
        (await page.locator("h1 + p").innerText()).length > 40,
    );
    const headingText = await page.locator("h1").evaluate((el) =>
      (el.textContent ?? "").replace(/\s+/g, " ").trim(),
    );
    check(
      `D-${name}. Headline text nodes contain literal word spacing`,
      headingText === "Remember where you left it.",
      headingText,
    );
    const heroColumns = await page
      .locator("h1")
      .evaluate((el) => getComputedStyle(el.closest("section")).gridTemplateColumns);
    check(
      `D-${name}. Hero is a two-column editorial split`,
      heroColumns.split(" ").length >= 2,
      heroColumns,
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

    for (let index = 0; index < 7; index += 1) await page.keyboard.press("Tab");
    check(
      `D-${name}. Search is reachable by keyboard after the six nav links`,
      (await page.evaluate(() => document.activeElement?.getAttribute("aria-label"))) === "Search memories",
    );

    await desktopSearch.click();
    await page.waitForURL("**/recall");
    await page.waitForTimeout(250);
    const searchActive = await desktopSearch.evaluate((el) => {
      const s = getComputedStyle(el);
      return {
        path: window.location.pathname,
        background: s.backgroundColor,
        color: s.color,
        current: el.getAttribute("aria-current"),
      };
    });
    check(
      `D-${name}. Desktop Search opens clean Recall with an active state`,
      searchActive.path === "/recall" &&
        searchActive.current === "page" &&
        searchActive.background === "rgb(233, 238, 252)" &&
        searchActive.color === "rgb(28, 54, 159)",
      JSON.stringify(searchActive),
    );

    await page.getByRole("link", { name: "Command", exact: true }).click();
    await page.waitForURL("**/command");
    check(`D-${name}. Desktop Command route remains available`, new URL(page.url()).pathname === "/command");
    await context.close();
  }

  // Empty-state illustration is replaced by real recent memories after a save.
  {
    const { context, page } = await open(390, 844);
    const emptyArt = page.locator('img[alt*="silver house keys"]');
    check(
      "RET. Empty state keeps the captioned illustrative photo",
      (await emptyArt.count()) === 1 &&
        (await page.locator("figcaption").innerText()).includes("Example placement · Keys on a study table") &&
        (await page.getByText("Illustrative example", { exact: true }).count()) === 0,
    );
    await page.goto(`${BASE}/teach`, { waitUntil: "networkidle" });
    await page.getByLabel("What is this place called?").fill("ReturnRoom");
    await page.getByRole("button", { name: "Add this place" }).click();
    await page.goto(`${BASE}/remember`, { waitUntil: "networkidle" });
    await page.getByLabel("What is the object?").fill("ReturnKeys");
    await page.getByLabel("Where is it?").selectOption({ label: "ReturnRoom" });
    await page.getByRole("button", { name: "Review placement" }).click();
    await page.getByRole("button", { name: "Confirm and save" }).click();
    await page.goto(`${BASE}/`, { waitUntil: "networkidle" });
    const recentPanel = page.locator('aside[aria-labelledby="recent-preview-title"]');
    await recentPanel.waitFor();
    check(
      "RET. Returning users see real recent memories and no example art",
      (await recentPanel.getByText("ReturnKeys").count()) === 1 &&
        (await page.locator('img[alt*="silver house keys"]').count()) === 0,
    );
    const recentBox = await recentPanel.boundingBox();
    const workspace = page.locator("section").filter({ hasText: "Recently remembered" }).last();
    const workspaceBox = await workspace.boundingBox();
    check(
      "RET. Real recent memories appear before the lower workspace",
      Boolean(recentBox && workspaceBox && recentBox.y < workspaceBox.y),
      `recentY=${recentBox?.y} workspaceY=${workspaceBox?.y}`,
    );
    await page.screenshot({ path: `${OUT}/redesign-returning-390.png`, fullPage: false });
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
