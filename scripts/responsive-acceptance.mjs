/**
 * Responsive presentation checks for the CARO-inspired Memento direction.
 *
 * Desktop `/` is a product page with an illustrative phone. Every width below
 * 900 px replaces `/` with `/app`; `/app/*` is the operational tool at all
 * sizes. Screenshots are written to SHOT_DIR.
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
  args: ["--no-sandbox", "--disable-dev-shm-usage"],
});

async function newPage(width, height, options = {}) {
  const context = await browser.newContext({
    viewport: { width, height },
    deviceScaleFactor: 1,
    reducedMotion: "no-preference",
    ...options,
  });
  const page = await context.newPage();
  await page.addInitScript(() => {
    window.__responsiveAudit = { getUserMedia: 0 };
    const media = navigator.mediaDevices;
    if (media?.getUserMedia) {
      const original = media.getUserMedia.bind(media);
      media.getUserMedia = (...args) => {
        window.__responsiveAudit.getUserMedia += 1;
        return original(...args);
      };
    }
  });
  return { context, page };
}

async function box(locator) {
  return locator.boundingBox();
}

async function checkOverflow(page, label) {
  const overflow = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  check(`${label}. No horizontal overflow`, overflow <= 1, `overflow=${overflow}px`);
}

try {
  // ------------------------------------------------ mobile: `/` becomes `/app`
  for (const [name, width, height] of [
    ["320", 320, 700],
    ["390", 390, 844],
    ["tablet", 768, 1024],
  ]) {
    const { context, page } = await newPage(width, height);
    await page.goto(`${BASE}/`, { waitUntil: "networkidle" });
    await page.waitForURL(`${BASE}/app`);
    await page.getByRole("heading", { name: "Teach a place to save your first object." }).waitFor();
    await page.evaluate(() => document.fonts.ready);

    const state = await page.evaluate(() => ({
      path: window.location.pathname,
      historyLength: window.history.length,
      landingHeadline: document.body.innerText.includes("Put it down."),
      getUserMedia: window.__responsiveAudit.getUserMedia,
      videos: document.querySelectorAll("video").length,
    }));
    check(
      `M-${name}. Phone visit replaces / with /app`,
      state.path === "/app" && !state.landingHeadline,
      `${state.path}; landing headline present=${state.landingHeadline}`,
    );
    check(
      `M-${name}. Redirect does not create a back-stack entry`,
      state.historyLength <= 2,
      `history.length=${state.historyLength} (initial document + replace)`,
    );
    check(
      `M-${name}. No camera or microphone starts on first view`,
      state.getUserMedia === 0 && state.videos === 0,
      `getUserMedia=${state.getUserMedia}; video elements=${state.videos}`,
    );
    await checkOverflow(page, `M-${name}`);

    const brand = page.getByRole("link", { name: "Memento home" });
    const search = page.getByRole("link", { name: "Search memories" });
    const brandBox = await box(brand);
    const searchBox = await box(search);
    check(
      `M-${name}. Brand is top-left and Search is top-right`,
      Boolean(brandBox && searchBox) &&
        brandBox.x <= (width >= 640 ? 40 : 20) &&
        brandBox.y <= 24 &&
        searchBox.x > width / 2 &&
        searchBox.x + searchBox.width <= width - 12,
      `brand=(${brandBox?.x},${brandBox?.y}) searchRight=${searchBox && searchBox.x + searchBox.width}`,
    );
    check(
      `M-${name}. Brand and Search meet 44 px targets`,
      Boolean(brandBox && searchBox) && brandBox.height >= 44 && searchBox.height >= 44,
      `brand=${brandBox?.height}px search=${searchBox?.height}px`,
    );

    const nav = page.getByRole("navigation", { name: "Primary mobile" });
    const tabLabels = ["Home", "Teach", "Recall", "Library"];
    let tabsVisible = true;
    let tabsSized = true;
    for (const label of tabLabels) {
      const tab = nav.getByRole("link", { name: label, exact: true });
      const tabBox = await box(tab);
      tabsVisible &&= await tab.isVisible();
      tabsSized &&= Boolean(tabBox && tabBox.height >= 44);
    }
    const navBox = await box(nav);
    check(`M-${name}. Persistent four-tab bar is visible`, tabsVisible, tabLabels.join(" / "));
    check(`M-${name}. Every tab is at least 44 px tall`, tabsSized);
    check(
      `M-${name}. Tab bar respects the safe-area bottom edge`,
      Boolean(navBox) && Math.abs(navBox.y + navBox.height - height) <= 1,
      `navBottom=${navBox && navBox.y + navBox.height}`,
    );

    const teachAction = page.getByRole("link", { name: "Teach a place" }).first();
    const commandAction = page.getByRole("link", { name: "Speak or type a command" });
    const teachBox = await box(teachAction);
    check(
      `M-${name}. Primary capture action is in the first viewport`,
      Boolean(teachBox) && teachBox.y + teachBox.height <= height - 60,
      `teachBottom=${teachBox && teachBox.y + teachBox.height}`,
    );
    check(
      `M-${name}. Teach and Command are easy to find`,
      (await teachAction.isVisible()) && (await commandAction.isVisible()),
    );
    check(
      `M-${name}. First-run scene is concise and clearly an example`,
      (await page.getByText("Example photo", { exact: true }).count()) === 1 &&
        (await page.getByText("Example placement", { exact: false }).count()) === 0 &&
        (await page.getByText("Command box", { exact: false }).count()) === 0,
    );

    // Keyboard focus is visible on the skip link.
    await page.keyboard.press("Tab");
    const focus = await page.evaluate(() => {
      const el = document.activeElement;
      const style = el ? getComputedStyle(el) : null;
      return {
        text: el?.textContent?.trim() ?? "",
        outlineWidth: style?.outlineWidth ?? "",
        outlineStyle: style?.outlineStyle ?? "",
      };
    });
    check(
      `M-${name}. Keyboard focus is visible`,
      focus.text.includes("Skip to main content") &&
        focus.outlineStyle !== "none" &&
        parseFloat(focus.outlineWidth) >= 2,
      `${focus.text}; outline=${focus.outlineWidth} ${focus.outlineStyle}`,
    );

    await search.click();
    await page.waitForURL(`${BASE}/app/recall`);
    const recallUrl = new URL(page.url());
    check(
      `M-${name}. Search shortcut opens clean Recall`,
      recallUrl.pathname === "/app/recall" && recallUrl.search === "" && recallUrl.hash === "",
      page.url(),
    );

    for (const [label, path] of [
      ["Teach", "/app/teach"],
      ["Recall", "/app/recall"],
      ["Library", "/app/library"],
      ["Home", "/app"],
    ]) {
      await nav.getByRole("link", { name: label, exact: true }).click();
      await page.waitForURL(`**${path}`);
      check(`M-${name}. ${label} tab navigates to ${path}`, new URL(page.url()).pathname === path);
    }

    await page.screenshot({ path: `${OUT}/caro-app-${name}.png`, fullPage: false });
    await context.close();
  }

  // ------------------------------------------------------- desktop product page
  for (const [name, width, height] of [
    ["900", 900, 800],
    ["1440", 1440, 900],
  ]) {
    const { context, page } = await newPage(width, height);
    const requests = [];
    page.on("request", (request) => requests.push(request.url()));
    await page.goto(`${BASE}/`, { waitUntil: "networkidle" });
    await page.evaluate(() => document.fonts.ready);

    check(`D-${name}. Desktop / stays on the product page`, new URL(page.url()).pathname === "/");
    await checkOverflow(page, `D-${name}`);
    check(
      `D-${name}. Concise headline and one primary action are present`,
      (await page.getByRole("heading", { name: /Put it down\. Find it later\./ }).count()) === 1 &&
        (await page.getByRole("link", { name: "Open Memento" }).count()) === 1,
    );
    check(
      `D-${name}. Top-left brand and small product nav are present`,
      (await page.getByRole("link", { name: "Memento home" }).isVisible()) &&
        (await page.getByRole("link", { name: "How it works" }).isVisible()) &&
        (await page.getByRole("link", { name: "Privacy", exact: true }).isVisible()),
    );

    const device = page.locator(".desktop-hero-stage");
    const deviceBox = await box(device);
    check(
      `D-${name}. Photographic held-phone hero is visibly dominant`,
      Boolean(deviceBox) && deviceBox.width >= 380 && deviceBox.height >= 600,
      deviceBox ? `${Math.round(deviceBox.width)}×${Math.round(deviceBox.height)}` : "missing",
    );
    check(
      `D-${name}. Original phone plate is bundled and rendered`,
      (await page.locator(".desktop-phone > img").isVisible()) &&
        (await page.locator(".desktop-phone > img").evaluate((img) => img.naturalWidth)) === 700,
    );
    check(
      `D-${name}. Phone remains inside the first viewport`,
      Boolean(deviceBox) && deviceBox.y >= 0 && deviceBox.y + deviceBox.height <= height,
      `bottom=${deviceBox && deviceBox.y + deviceBox.height}`,
    );
    check(
      `D-${name}. Mockup screen mirrors the dark empty app state`,
      (await page.getByText("Example photo", { exact: true }).count()) === 1 &&
        (await page.getByText("Teach a place to save your first object.", { exact: true }).count()) === 1 &&
        (await page.getByText("Illustrative interface · no personal data", { exact: true }).count()) === 1,
    );
    check(
      `D-${name}. Mockup contains no interactive controls`,
      (await page.locator(".desktop-hero-stage a, .desktop-hero-stage button, .desktop-hero-stage input").count()) === 0,
    );
    check(
      `D-${name}. Desktop has no bottom tab bar`,
      (await page.getByRole("navigation", { name: "Primary mobile" }).count()) === 0,
    );

    const external = requests.filter(
      (url) => !url.startsWith(BASE) && !url.startsWith("data:") && !url.startsWith("blob:"),
    );
    check(`D-${name}. Product page makes no external asset calls`, external.length === 0, external.join(", "));

    await page.screenshot({ path: `${OUT}/caro-landing-${name}.png`, fullPage: false });

    const openMemento = page.locator('main a[href="/app"]').first();
    await openMemento.waitFor();
    await openMemento.click();
    await page.waitForURL(`${BASE}/app`);
    await page.getByRole("heading", { name: "Teach a place to save your first object." }).waitFor();
    check(`D-${name}. Open Memento enters the operational app`, new URL(page.url()).pathname === "/app");
    await page.screenshot({ path: `${OUT}/caro-app-desktop-${name}.png`, fullPage: false });
    await context.close();
  }

  // ------------------------------------------------ reduced motion and app focus
  {
    const { context, page } = await newPage(390, 844, { reducedMotion: "reduce" });
    await page.goto(`${BASE}/app`, { waitUntil: "networkidle" });
    await page.getByRole("heading", { name: "Teach a place to save your first object." }).waitFor();
    const durations = await page.evaluate(() => {
      const link = document.querySelector('main a[href="/app/teach"]');
      const style = link ? getComputedStyle(link) : null;
      return { transition: style?.transitionDuration ?? "", animation: style?.animationDuration ?? "" };
    });
    const toMs = (value) =>
      value.endsWith("ms") ? parseFloat(value) : parseFloat(value) * 1000;
    check(
      "A. Reduced motion is respected",
      toMs(durations.transition) <= 0.01 && toMs(durations.animation) <= 0.01,
      JSON.stringify(durations),
    );

    await page.keyboard.press("Tab");
    const skipVisible = await page.getByRole("link", { name: "Skip to main content" }).isVisible();
    check("A. Skip link appears on first Tab", skipVisible);
    await page.keyboard.press("Enter");
    check("A. Skip link moves focus to main", await page.locator("#main").evaluate((el) => el === document.activeElement));
    await context.close();
  }

  // ------------------------------------------------------- dark camera review
  {
    const { context, page } = await newPage(390, 844);
    await page.goto(`${BASE}/app/teach`, { waitUntil: "networkidle" });
    await page.getByLabel("What is this place called?").fill("Review nook");
    await page.getByRole("button", { name: "Add this place" }).click();
    await page.getByRole("link", { name: "Review nook", exact: true }).waitFor();
    await page.screenshot({ path: `${OUT}/caro-teach-390.png`, fullPage: false });
    await page.goto(`${BASE}/app/recall`, { waitUntil: "networkidle" });
    await page.screenshot({ path: `${OUT}/caro-recall-390.png`, fullPage: false });
    await page.goto(`${BASE}/app/library`, { waitUntil: "networkidle" });
    await page.screenshot({ path: `${OUT}/caro-library-390.png`, fullPage: false });
    await page.goto(`${BASE}/app/privacy`, { waitUntil: "networkidle" });
    await page.screenshot({ path: `${OUT}/caro-privacy-390.png`, fullPage: false });
    await context.close();
  }
} catch (error) {
  check("UNEXPECTED", false, error.message);
} finally {
  const failures = results.filter((result) => !result.ok);
  console.log(`\n${results.length - failures.length}/${results.length} responsive checks passed`);
  await browser.close();
  process.exitCode = failures.length ? 1 : 0;
}
