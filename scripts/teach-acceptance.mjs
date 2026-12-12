import assert from "node:assert/strict";
import { chromium } from "playwright-core";

const BASE = process.env.BASE_URL ?? "http://127.0.0.1:8094";
const browser = await chromium.launch({
  executablePath: "/usr/bin/chromium",
  headless: true,
  args: [
    "--no-sandbox",
    "--use-fake-device-for-media-stream",
    "--use-fake-ui-for-media-stream",
  ],
});

let passed = 0;
function check(name, condition, detail = "") {
  assert.ok(condition, `${name}${detail ? ` :: ${detail}` : ""}`);
  passed += 1;
  console.log(`PASS — ${name}`);
}

async function newContext({ camera = "grant", voice = "ready" } = {}) {
  const context = await browser.newContext({
    viewport: { width: 390, height: 844 },
    permissions: ["camera", "microphone"],
  });
  await context.addInitScript(
    ({ camera, voice }) => {
      window.__teach = { calls: [], order: [], gumCalls: [], trackStops: 0 };
      const bridge = {
        checkSupport() {
          window.__teach.calls.push("checkSupport");
          window.__teach.order.push("voice-check");
          setTimeout(() => {
            if (voice === "unavailable") {
              window.__mementoAndroidVoice?.({
                type: "status",
                state: "missing",
                detail: "No offline English model is installed. Type instead.",
              });
            } else {
              window.__mementoAndroidVoice?.({
                type: "status",
                state: "ready",
                detail: "On-device English test engine ready.",
              });
            }
          }, 5);
        },
        startListening() {
          window.__teach.calls.push("startListening");
          window.__teach.order.push("voice-start");
          setTimeout(() => window.__mementoAndroidVoice?.({ type: "requesting" }), 5);
          if (voice === "mic-denied") {
            setTimeout(
              () =>
                window.__mementoAndroidVoice?.({
                  type: "error",
                  state: "permission",
                  detail: "Microphone permission was not granted. Typed place names still work.",
                }),
              20,
            );
            return;
          }
          setTimeout(() => window.__mementoAndroidVoice?.({ type: "listening" }), 25);
        },
        stopListening() {
          window.__teach.calls.push("stopListening");
          setTimeout(() => window.__mementoAndroidVoice?.({ type: "processing" }), 5);
          setTimeout(
            () => window.__mementoAndroidVoice?.({ type: "result", text: "This is my bedroom" }),
            25,
          );
        },
        cancelListening() {
          window.__teach.calls.push("cancelListening");
        },
      };
      window.MementoVoice = bridge;

      const originalStop = MediaStreamTrack.prototype.stop;
      MediaStreamTrack.prototype.stop = function stop() {
        window.__teach.trackStops += 1;
        return originalStop.call(this);
      };

      const original = navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);
      navigator.mediaDevices.getUserMedia = async (constraints) => {
        window.__teach.gumCalls.push(constraints);
        if (camera === "deny") throw new DOMException("denied", "NotAllowedError");
        const stream = await original(constraints);
        window.__teach.order.push("camera");
        return stream;
      };
    },
    { camera, voice },
  );
  return context;
}

async function openGuided(page) {
  await page.getByRole("button", { name: "Teach with camera and voice" }).click();
  const dialog = page.getByRole("dialog", { name: "Guided place teaching session" });
  await dialog.waitFor();
  return dialog;
}

async function waitForVoice(dialog, text, page) {
  await page.waitForFunction(
    (expected) => document.querySelector("#teach-voice-status")?.textContent?.includes(expected),
    text,
    { timeout: 5000 },
  );
}

try {
  // 1. Direct entry stays sensor-off and the manual form remains usable.
  {
    const context = await newContext();
    const page = await context.newPage();
    await page.goto(`${BASE}/app/teach`, { waitUntil: "networkidle" });
    check("direct /app/teach has no guided dialog", (await page.getByRole("dialog", { name: "Guided place teaching session" }).count()) === 0);
    check("direct /app/teach starts no camera", (await page.evaluate(() => window.__teach.gumCalls.length)) === 0);
    check("direct /app/teach starts no voice engine", (await page.evaluate(() => window.__teach.calls.length)) === 0);
    await page.locator("#new-place-name").fill("Desk");
    await page.getByRole("button", { name: "Add this place" }).click();
    await page.waitForTimeout(250);
    check("manual Teach form saves without sensors", (await page.getByText("Desk", { exact: true }).count()) > 0);
    await context.close();
  }

  // 2. Empty Home primary action opens the guided session.
  {
    const context = await newContext();
    const page = await context.newPage();
    await page.goto(`${BASE}/app`, { waitUntil: "networkidle" });
    await page.getByRole("link", { name: "Teach a place" }).click();
    const dialog = page.getByRole("dialog", { name: "Guided place teaching session" });
    await dialog.waitFor();
    await page.waitForTimeout(300);
    check("empty Home Teach a place opens guided session", (await dialog.count()) === 1);
    check("Home CTA starts camera", (await page.evaluate(() => window.__teach.gumCalls.length)) === 1);
    await dialog.getByRole("button", { name: "Cancel guided teaching" }).click();
    await context.close();
  }

  // 3. Explicit session ordering, editable suggestion, optional photo and save.
  {
    const context = await newContext();
    const page = await context.newPage();
    await page.goto(`${BASE}/app/teach`, { waitUntil: "networkidle" });
    const dialog = await openGuided(page);
    await waitForVoice(dialog, "Listening", page);
    const order = await page.evaluate(() => window.__teach.order);
    const gum = await page.evaluate(() => window.__teach.gumCalls);
    check("camera starts before voice", order[0] === "camera" && order.indexOf("voice-check") > 0);
    check("guided session asks for video only", gum.length === 1 && gum[0].audio === false);
    check("microphone shows the active listening pulse", (await dialog.locator(".teach-mic").getAttribute("class")).includes("teach-mic-listening"));
    check("Type instead is visible in the camera", (await dialog.getByRole("button", { name: "Type instead" }).count()) === 1);
    check("nothing is saved before confirmation", (await page.locator("body").innerText()).includes("0 places"));

    await dialog.getByRole("button", { name: "Take a cover photo" }).click();
    await page.getByText("Review photo").waitFor();
    await dialog.getByRole("button", { name: "Use this photo" }).click();
    await page.waitForTimeout(100);
    await page.evaluate(() =>
      window.__mementoAndroidVoice?.({ type: "result", text: "This is my study table" }),
    );
    await page.waitForTimeout(100);
    check("speech becomes an editable place suggestion", (await dialog.locator("#teach-session-name").inputValue()) === "Study table");
    check("Use this photo keeps the session open", (await dialog.getByRole("button", { name: "Review place" }).count()) === 1);

    await dialog.getByRole("button", { name: "Review place" }).click();
    check("Review shows the explicitly used cover", (await dialog.getByAltText("Selected place cover").count()) === 1);
    check("Review shows a visible Save place action", (await dialog.getByRole("button", { name: "Save place" }).count()) === 1);
    await dialog.getByRole("button", { name: "Save place" }).click();
    await page.waitForTimeout(400);
    check("Save place is the explicit save", (await page.getByRole("dialog", { name: "Guided place teaching session" }).count()) === 0);
    check("saved place appears in Teach", (await page.getByText("Study table", { exact: true }).count()) > 0);
    await page.goto(`${BASE}/app/library`, { waitUntil: "networkidle" });
    await page.getByRole("tab", { name: /Places/ }).click();
    await page.waitForTimeout(100);
    check("saved cover appears in Places", (await page.locator("#panel-places img").count()) === 1);
    await page.goto(`${BASE}/app`, { waitUntil: "networkidle" });
    await page.getByRole("link", { name: "Teach a place" }).click();
    await page.waitForTimeout(250);
    check("returning Home Teach a place opens guided session", (await page.getByRole("dialog", { name: "Guided place teaching session" }).count()) === 1);
    await context.close();
  }

  // 4. Camera denial continues with voice and typing.
  {
    const context = await newContext({ camera: "deny" });
    const page = await context.newPage();
    await page.goto(`${BASE}/app/teach`, { waitUntil: "networkidle" });
    const dialog = await openGuided(page);
    await waitForVoice(dialog, "Listening", page);
    check("camera denial keeps voice available", (await dialog.locator("video").count()) === 0 && (await dialog.locator("#teach-voice-status").innerText()).includes("Listening"));
    check("camera denial keeps typed entry available", (await dialog.locator("#teach-session-name").count()) === 1);
    await dialog.getByRole("button", { name: "Cancel guided teaching" }).click();
    await context.close();
  }

  // 5. Microphone denial keeps camera and typing, then saves after review.
  {
    const context = await newContext({ voice: "mic-denied" });
    const page = await context.newPage();
    await page.goto(`${BASE}/app/teach`, { waitUntil: "networkidle" });
    const dialog = await openGuided(page);
    await waitForVoice(dialog, "Microphone permission was not granted", page);
    check("microphone denial keeps the camera live", (await dialog.locator("video").count()) === 1);
    check("microphone denial offers Retry", (await dialog.getByRole("button", { name: "Retry" }).count()) === 1);
    await dialog.locator("#teach-session-name").fill("Kitchen");
    await dialog.getByRole("button", { name: "Review place" }).click();
    await dialog.getByRole("button", { name: "Save place" }).click();
    await page.waitForTimeout(300);
    check("typed fallback saves after explicit confirmation", (await page.getByText("Kitchen", { exact: true }).count()) > 0);
    await context.close();
  }

  // 6. Both sensors unavailable leaves typing and explicit save.
  {
    const context = await newContext({ camera: "deny", voice: "unavailable" });
    const page = await context.newPage();
    await page.goto(`${BASE}/app/teach`, { waitUntil: "networkidle" });
    const dialog = await openGuided(page);
    await page.waitForTimeout(250);
    check("both sensors unavailable shows camera fallback", (await dialog.getByText("Camera unavailable").count()) === 1);
    check("both sensors unavailable disables the microphone", await dialog.locator(".teach-mic").isDisabled());
    await dialog.locator("#teach-session-name").fill("Garage");
    await dialog.getByRole("button", { name: "Review place" }).click();
    await dialog.getByRole("button", { name: "Save place" }).click();
    await page.waitForTimeout(300);
    check("typed-only Teach saves after confirmation", (await page.getByText("Garage", { exact: true }).count()) > 0);
    await context.close();
  }

  // 7. Stop, Back, Cancel and history navigation release the session.
  {
    const context = await newContext();
    const page = await context.newPage();
    await page.goto(`${BASE}/app/teach`, { waitUntil: "networkidle" });
    let dialog = await openGuided(page);
    await waitForVoice(dialog, "Listening", page);
    await dialog.getByRole("button", { name: "Stop", exact: true }).click();
    await waitForVoice(dialog, "Heard", page);
    check("Stop asks the engine to recognize", (await page.evaluate(() => window.__teach.calls.includes("stopListening"))) === true);
    check("Stop returns an editable name", (await dialog.locator("#teach-session-name").inputValue()) === "Bedroom");
    await dialog.getByRole("button", { name: "Cancel guided teaching" }).click();

    dialog = await openGuided(page);
    await waitForVoice(dialog, "Listening", page);
    const handled = await page.evaluate(() => window.__mementoHandleBack?.());
    await page.waitForTimeout(100);
    check("Android Back is consumed by the session", handled === true);
    check("Back closes and cancels voice", (await page.getByRole("dialog", { name: "Guided place teaching session" }).count()) === 0 && (await page.evaluate(() => window.__teach.calls.includes("cancelListening"))) === true);
    check("Back stops camera tracks", (await page.evaluate(() => window.__teach.trackStops)) > 0);

    dialog = await openGuided(page);
    await waitForVoice(dialog, "Listening", page);
    await dialog.getByRole("button", { name: "Cancel guided teaching" }).click();
    await page.waitForTimeout(100);
    check("Cancel releases both sensors", (await page.evaluate(() => window.__teach.calls.includes("cancelListening"))) === true && (await page.evaluate(() => window.__teach.trackStops)) > 1);

    await page.goto(`${BASE}/app`, { waitUntil: "networkidle" });
    await page.goBack();
    await page.waitForTimeout(100);
    check("Back/Forward does not reopen the guided session", (await page.getByRole("dialog", { name: "Guided place teaching session" }).count()) === 0);
    await context.close();
  }


  // 8. Desktop loopback path uses the same explicit session and a second audio request.
  {
    const context = await browser.newContext({
      viewport: { width: 900, height: 900 },
      permissions: ["camera", "microphone"],
    });
    await context.addInitScript(() => {
      window.__teach = { gumCalls: [] };
      const original = navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);
      navigator.mediaDevices.getUserMedia = async (constraints) => {
        window.__teach.gumCalls.push(constraints);
        return original(constraints);
      };
    });
    const page = await context.newPage();
    await page.route("**/api/voice/status", (route) =>
      route.fulfill({ status: 200, contentType: "application/json", body: JSON.stringify({ state: "ready", detail: "Local test model ready." }) }),
    );
    await page.route("**/api/voice/transcribe", (route) =>
      route.fulfill({ status: 200, contentType: "application/json", body: JSON.stringify({ text: "This is my bedroom" }) }),
    );
    await page.goto(`${BASE}/app/teach`, { waitUntil: "networkidle" });
    const dialog = await openGuided(page);
    await waitForVoice(dialog, "Listening", page);
    const gum = await page.evaluate(() => window.__teach.gumCalls);
    check("desktop requests video first, then audio", gum.length === 2 && gum[0].audio === false && gum[1].audio === true);
    await page.waitForTimeout(700);
    await dialog.getByRole("button", { name: "Stop", exact: true }).click();
    await waitForVoice(dialog, "Heard", page);
    check("desktop loopback result becomes an editable name", (await dialog.locator("#teach-session-name").inputValue()) === "Bedroom");
    await context.close();
  }

  console.log(`\n${passed}/${passed} focused Teach checks passed.`);
} finally {
  await browser.close();
}
