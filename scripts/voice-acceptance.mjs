/**
 * Focused browser acceptance for the opt-in voice command.
 *
 * Uses Chromium's synthetic microphone and a mocked same-origin local
 * transcription endpoint. The mock stands in for the Python loopback runner so
 * this browser run tests UI/lifecycle behavior without model weights. It is not
 * evidence of real speech recognition.
 *
 * Run: BASE_URL=http://127.0.0.1:4173 node scripts/voice-acceptance.mjs
 * Optional STATIC_URL (defaults to BASE_URL) points V14/V15 at a separately
 * served, no-voice host.
 */
import { chromium } from "playwright-core";
import { mkdirSync } from "node:fs";

const BASE = process.env.BASE_URL ?? "http://127.0.0.1:4173";
const STATIC = process.env.STATIC_URL ?? BASE;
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
  args: [
    "--no-sandbox",
    "--disable-dev-shm-usage",
    // Synthetic microphone evidence only: this is not a physical microphone.
    "--use-fake-device-for-media-stream",
    "--use-fake-ui-for-media-stream",
  ],
});

const context = await browser.newContext({ viewport: { width: 390, height: 844 } });
const page = await context.newPage();
const requests = [];
const voiceRequests = [];
let voiceReply = "This is my reading nook.";
page.on("request", (request) => requests.push(request.url()));

await page.addInitScript(() => {
  window.__voiceAudit = { getUserMedia: 0, stops: 0 };
  const media = navigator.mediaDevices;
  if (media?.getUserMedia) {
    const original = media.getUserMedia.bind(media);
    media.getUserMedia = (...args) => {
      window.__voiceAudit.getUserMedia += 1;
      return original(...args);
    };
  }
  const originalStop = MediaStreamTrack.prototype.stop;
  MediaStreamTrack.prototype.stop = function patchedStop() {
    window.__voiceAudit.stops += 1;
    return originalStop.call(this);
  };
});

await page.route("**/api/voice/status", (route) =>
  route.fulfill({
    status: 200,
    contentType: "application/json",
    body: JSON.stringify({ state: "ready", detail: "Synthetic local model ready." }),
  }),
);
await page.route("**/api/voice/transcribe", async (route) => {
  const request = route.request();
  voiceRequests.push({
    url: request.url(),
    bytes: request.postDataBuffer()?.byteLength ?? 0,
    contentType: request.headers()["content-type"] ?? "",
    customHeader: request.headers()["x-memento-voice"] ?? "",
  });
  await route.fulfill({
    status: 200,
    contentType: "application/json",
    body: JSON.stringify({ text: voiceReply, durationSeconds: 1, model: "synthetic-test" }),
  });
});

const readMemory = () =>
  page.evaluate(
    () =>
      new Promise((resolve, reject) => {
        const open = indexedDB.open("memento");
        open.onerror = () => reject(open.error);
        open.onsuccess = () => {
          const db = open.result;
          const request = db.transaction("memory", "readonly").objectStore("memory").get("all");
          request.onsuccess = () => {
            db.close();
            resolve(request.result ?? { locations: [], objects: [], placements: [] });
          };
          request.onerror = () => reject(request.error);
        };
      }),
  );

try {
  await page.goto(`${BASE}/app/teach`);
  await page.getByLabel("What is this place called?").fill("Bedroom");
  await page.getByRole("button", { name: "Add this place" }).click();
  await page.getByRole("link", { name: "Bedroom", exact: true }).waitFor();
  await page.getByLabel("What is this place called?").fill("Study Table");
  await page.getByRole("button", { name: "Add this place" }).click();
  await page.getByRole("link", { name: "Study Table", exact: true }).waitFor();

  await page.goto(`${BASE}/app/command`);
  await page.getByRole("button", { name: "Speak a command" }).waitFor();
  record(
    "V1. Voice stays off until the explicit start",
    (await page.evaluate(() => window.__voiceAudit.getUserMedia)) === 0,
    "0 microphone requests before the tap",
  );

  await page.getByRole("button", { name: "Speak a command" }).click();
  await page.getByText(/Recording/).waitFor();
  await page.waitForTimeout(900);
  await page.getByRole("button", { name: "Stop and transcribe" }).click();
  await page.getByText(/Transcript added to the command box/).waitFor();
  const firstTranscript = await page.getByLabel("Your command").inputValue();
  record(
    "V2. Transcript is editable and not auto-run",
    firstTranscript === "This is my reading nook." &&
      (await page.getByText("You said: “This is my reading nook.”").count()) === 0,
    `input="${firstTranscript}"; no command entry created`,
  );
  const afterFirst = await page.evaluate(() => window.__voiceAudit);
  record(
    "V3. Stopping the recording stops the microphone",
    afterFirst.stops >= 1,
    `${afterFirst.stops} track stop(s)`,
  );
  const firstRequest = voiceRequests[0];
  record(
    "V4. Audio goes only to the bounded same-origin endpoint",
    Boolean(firstRequest) &&
      firstRequest.url === `${BASE}/api/voice/transcribe` &&
      firstRequest.bytes > 1000 &&
      firstRequest.bytes <= 2 * 1024 * 1024 &&
      firstRequest.contentType.startsWith("audio/webm") &&
      firstRequest.customHeader === "1",
    firstRequest
      ? `${firstRequest.bytes} bytes; ${firstRequest.contentType}; header=${firstRequest.customHeader}`
      : "no request",
  );

  const requestsBeforeCancel = voiceRequests.length;
  await page.getByRole("button", { name: "Speak a command" }).click();
  await page.getByText(/Recording/).waitFor();
  await page.getByRole("button", { name: "Cancel", exact: true }).click();
  await page.getByText(/Recording cancelled. Nothing was sent/).waitFor();
  record(
    "V5. Cancel discards audio without a request",
    voiceRequests.length === requestsBeforeCancel,
    `${voiceRequests.length} transcription requests; cancellation made none`,
  );

  voiceReply = "Remember my wallet is on the study table.";
  await page.getByRole("button", { name: "Speak a command" }).click();
  await page.getByText(/Recording/).waitFor();
  await page.waitForTimeout(700);
  await page.getByRole("button", { name: "Stop and transcribe" }).click();
  await page.getByText(/Transcript added to the command box/).waitFor();
  record(
    "V6. Spoken text reaches the normal deterministic command box",
    (await page.getByLabel("Your command").inputValue()) === voiceReply,
    "transcript is editable input, not an autonomous command",
  );
  await page.getByRole("button", { name: "Run", exact: true }).click();
  await page.getByText("Confirm this placement").waitFor();
  record(
    "V7. Spoken placement uses the existing review/confirm path",
    (await page.getByText("Nothing has been saved yet.").count()) === 1,
    "review card shown; nothing saved before confirmation",
  );

  await page.getByRole("button", { name: "Add a photo" }).click();
  const preview = page.locator('video[aria-label="Live camera preview"]');
  await preview.waitFor();
  await page.waitForFunction(() => {
    const video = document.querySelector('video[aria-label="Live camera preview"]');
    return Boolean(video && video.videoWidth > 0);
  });
  await page.getByRole("button", { name: "Take photo" }).click();
  await page.locator('img[alt^="Photo to review"]').waitFor();
  await page.getByRole("button", { name: "Use this photo" }).click();
  await page.locator('img[alt^="User-confirmed photo of this spot"]').waitFor();
  await page.getByRole("button", { name: "Confirm and save" }).click();
  await page.getByText("Placement saved").waitFor();
  const stored = await readMemory();
  const wallet = stored.placements.find((placement) => {
    const object = stored.objects.find((candidate) => candidate.id === placement.objectId);
    return object?.name === "Wallet";
  });
  record(
    "V8. One confirmation saves one placement with optional photo",
    Boolean(wallet?.photo?.dataUrl.startsWith("data:image/jpeg;base64,")) &&
      wallet.photo.bytes <= 96 * 1024,
    wallet?.photo ? `${wallet.photo.width}×${wallet.photo.height}, ${wallet.photo.bytes} bytes` : "no photo",
  );

  await page.goto(`${BASE}/app/recall`);
  await page.getByLabel("Where is it?").fill("Where is my wallet?");
  await page.getByRole("button", { name: "Ask" }).click();
  const answer = page.locator("article").filter({ hasText: "Last confirmed location" });
  await answer.waitFor();
  const answerText = await answer.innerText();
  record(
    "V9. Recall shows spoken context, provenance and the saved photo",
    answerText.includes("Wallet") &&
      answerText.includes("Bedroom → Study Table") &&
      answerText.includes("Recorded through the command box") &&
      (await answer.locator('img[alt*="User-confirmed photo for Wallet"]').count()) === 1,
    "location, command provenance and photo shown together",
  );

  await page.goto(`${BASE}/app/command`);
  await page.getByRole("button", { name: "Speak a command" }).waitFor();
  const beforeTimeout = voiceRequests.length;
  voiceReply = "Where is my wallet?";
  await page.getByRole("button", { name: "Speak a command" }).click();
  await page.getByText(/Recording/).waitFor();
  await page.getByText(/0:0[0-9] remaining/).waitFor();
  await page.waitForTimeout(15_700);
  await page.getByText(/Transcript added to the command box/).waitFor({ timeout: 5_000 });
  record(
    "V10. Recording is time-limited and auto-transcribes",
    voiceRequests.length === beforeTimeout + 1 &&
      (await page.getByLabel("Your command").inputValue()) === "Where is my wallet?",
    "15-second limit stopped the microphone and produced editable text",
  );

  const audioBodies = voiceRequests.filter((request) => request.bytes > 0);
  record(
    "V11. Voice flow made no third-party request",
    requests.every((url) => url.startsWith(BASE)) && audioBodies.length === voiceRequests.length,
    `${requests.length} same-origin requests; ${voiceRequests.length} audio bodies`,
  );

  // Denied microphone: deterministic permission failure, typed command still works.
  const deniedContext = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const deniedPage = await deniedContext.newPage();
  await deniedPage.addInitScript(() => {
    const media = navigator.mediaDevices ?? {};
    media.getUserMedia = async () => {
      throw new DOMException("Permission denied", "NotAllowedError");
    };
    Object.defineProperty(navigator, "mediaDevices", { value: media, configurable: true });
  });
  await deniedPage.route("**/api/voice/status", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({ state: "ready", detail: "Synthetic local model ready." }),
    }),
  );
  await deniedPage.goto(`${BASE}/app/command`);
  await deniedPage.getByRole("button", { name: "Speak a command" }).click();
  await deniedPage.getByText(/Microphone permission was not granted/).waitFor();
  record(
    "V12. Denied microphone explains the fallback and records nothing",
    (await deniedPage.getByText(/Typed commands still work/).count()) >= 1,
    "permission error shown; no stream started",
  );
  await deniedPage.getByLabel("Your command").fill("This is my fallback room.");
  await deniedPage.getByRole("button", { name: "Run", exact: true }).click();
  await deniedPage.getByText("Place added").waitFor();
  record(
    "V13. Typed commands remain usable after microphone denial",
    (await deniedPage.getByText(/fallback room/).count()) >= 1,
    "deterministic command completed",
  );
  await deniedContext.close();

  // No runner: this is the actual hosted/static fallback, not a mocked error.
  const unavailableContext = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const unavailablePage = await unavailableContext.newPage();
  await unavailablePage.goto(`${STATIC}/app/command`);
  await unavailablePage.getByText(/The local voice runner is not available here/).waitFor();
  record(
    "V14. Missing local runner leaves typed commands usable",
    (await unavailablePage.getByRole("button", { name: "Speak a command" }).count()) === 0,
    "local-runner instructions shown; voice button absent",
  );
  await unavailablePage.getByLabel("Your command").fill("This is my offline room.");
  await unavailablePage.getByRole("button", { name: "Run", exact: true }).click();
  await unavailablePage.getByText("Place added").waitFor();
  record(
    "V15. Hosted/static fallback still completes a typed command",
    (await unavailablePage.getByText(/offline room/).count()) >= 1,
    "deterministic command completed without a runner",
  );
  await unavailableContext.close();
} catch (error) {
  record("UNEXPECTED", false, error.message);
  await page.screenshot({ path: `${SHOTS}/voice-failure.png`, fullPage: true }).catch(() => {});
} finally {
  const failures = results.filter((result) => !result.ok);
  console.log(`\n${results.length - failures.length}/${results.length} voice checks passed`);
  console.log("NETWORK:", JSON.stringify([...new Set(requests)], null, 2));
  await browser.close();
  process.exitCode = failures.length ? 1 : 0;
}
