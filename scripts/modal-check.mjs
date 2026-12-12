import { chromium } from "playwright-core";

const browser = await chromium.launch({
  executablePath: "/usr/bin/chromium",
  headless: true,
  args: [
    "--use-fake-device-for-media-stream",
    "--use-fake-ui-for-media-stream",
    "--no-sandbox",
  ],
});
const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
await page.goto("http://127.0.0.1:8094/app/teach", { waitUntil: "networkidle" });
await page.getByPlaceholder("e.g. Bedroom").fill("Study");
await page.getByRole("button", { name: "Add this place" }).click();
await page.waitForTimeout(400);
await page.goto("http://127.0.0.1:8094/app/remember", { waitUntil: "networkidle" });

async function openCamera() {
  await page.getByRole("button", { name: "Add a photo" }).click();
  await page.waitForSelector("dialog[open][aria-label]");
  await page.waitForTimeout(400);
}

async function focusInside() {
  return page.evaluate(() => {
    const dialog = document.querySelector("dialog[open][aria-label]");
    if (!dialog) return false;
    return dialog.contains(document.activeElement);
  });
}

await openCamera();
const initial = await page.evaluate(() => ({
  active: document.activeElement?.getAttribute("aria-label"),
  modal: document.querySelector("dialog[open]")?.matches(":modal"),
  backgroundInert: document.querySelector("main")?.inert ?? null,
}));
console.log("initial", initial);

let escaped = false;
for (let i = 0; i < 12; i += 1) {
  await page.keyboard.press("Tab");
  if (!(await focusInside())) escaped = true;
}
console.log("live tab trap", { escaped });
await page.getByRole("button", { name: "Text only" }).focus();
await page.keyboard.press("Tab");
console.log("from Text only tab inside", await focusInside());
await page.keyboard.press("Shift+Tab");
console.log("shift-tab inside", await focusInside());

await page.keyboard.press("Escape");
await page.waitForSelector("dialog[open]", { state: "detached" });
console.log("escape restored", await page.evaluate(() => document.activeElement?.textContent?.trim()));

await openCamera();
await page.getByRole("button", { name: "Take photo" }).click();
await page.waitForTimeout(500);
console.log("review open", await page.evaluate(() => document.querySelector("dialog[open]")?.getAttribute("aria-label")));
let reviewEscaped = false;
for (let i = 0; i < 12; i += 1) {
  await page.keyboard.press("Tab");
  if (!(await focusInside())) reviewEscaped = true;
}
console.log("review tab trap", { escaped: reviewEscaped });
await page.keyboard.press("Escape");
await page.waitForSelector("dialog[open]", { state: "detached" });

await openCamera();
const handled = await page.evaluate(() => window.__mementoHandleBack?.());
await page.waitForTimeout(300);
console.log("android back", { handled, dialog: await page.locator("dialog[open]").count() });

await page.goto("http://127.0.0.1:8094/app/library", { waitUntil: "networkidle" });
await page.getByRole("tab", { name: /Places/ }).click();
console.log("places compact", await page.evaluate(() => {
  const header = document.querySelector("header p.muted");
  const summary = document.querySelector("[aria-live=polite]");
  return {
    descriptionHidden: header ? getComputedStyle(header).display === "none" : null,
    summaryHidden: summary ? getComputedStyle(summary).display === "none" : null,
    tabsVisible: !!document.querySelector("[role=tablist]"),
    searchVisible: !!document.querySelector("#library-search"),
  };
}));

await browser.close();
