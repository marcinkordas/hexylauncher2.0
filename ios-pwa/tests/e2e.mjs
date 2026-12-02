// Usage: HG_URL=http://127.0.0.1:8791/ PW_PATH=<.../node_modules/playwright> HG_SHOTS=/tmp/hg-shots node tests/e2e.mjs
// PW_PATH must point at a playwright package whose WebKit revision is installed (`playwright-core/cli.js install webkit`).
import { createRequire } from "module";
import { mkdirSync } from "fs";
const require = createRequire(import.meta.url);
const { webkit, devices } = require(process.env.PW_PATH);

const URL = process.env.HG_URL || "http://127.0.0.1:8791/";
const SHOTS = process.env.HG_SHOTS || "/tmp/hg-pwa-shots";
mkdirSync(SHOTS, { recursive: true });
if (!process.env.PW_PATH) throw new Error("set PW_PATH to a playwright package directory");
const out = (k, v) => console.log(`${k.padEnd(34)} ${typeof v === "string" ? v : JSON.stringify(v)}`);
const browser = await webkit.launch();
const ctx = await browser.newContext({ ...devices["iPhone 13"] });
const page = await ctx.newPage();
const errors = [];
page.on("pageerror", (e) => errors.push("pageerror: " + e.message));
page.on("console", (m) => m.type() === "error" && errors.push("console: " + m.text()));

await page.goto(URL);
await page.waitForTimeout(900);
await page.screenshot({ path: `${SHOTS}/01-home.png` });

const hexes = await page.$$eval(".hex", (els) => els.map((e) => {
  const r = e.getBoundingClientRect();
  return { name: e.getAttribute("aria-label"), inner: e.classList.contains("inner"), cx: Math.round(r.x + r.width / 2), cy: Math.round(r.y + r.height / 2) };
}));
out("tiles rendered", hexes.length);
out("inner (white) tiles", hexes.filter((h) => h.inner).map((h) => h.name));
const keys = new Set(hexes.map((h) => `${h.cx},${h.cy}`));
out("unique positions (== tiles?)", `${keys.size} == ${hexes.length}`);
const center = hexes[0];
const vp = page.viewportSize();
out("first tile centre vs stage centre", `${center.name} @ ${center.cx},${center.cy}; viewport ${vp.width}x${vp.height}`);

out("urlFor(shortcut HG Aparat)", await page.evaluate(() => urlFor({ kind: "shortcut", target: "HG Aparat" })));

// tap a scheme tile → WebKit can't open whatsapp:// → fallback toast expected
await page.tap('.hex[aria-label="WhatsApp"]');
await page.waitForTimeout(2200);
out("toast after failed launch", await page.textContent("#toast"));

// search
await page.fill("#search", "wia");
await page.waitForTimeout(100);
out("search 'wia' →", await page.$$eval(".hex", (els) => els.map((e) => e.getAttribute("aria-label"))));
await page.fill("#search", "zdjecia"); // no diacritics on purpose
await page.waitForTimeout(100);
out("search 'zdjecia' →", await page.$$eval(".hex", (els) => els.map((e) => e.getAttribute("aria-label"))));
await page.fill("#search", "");
await page.waitForTimeout(100);

// pan
const before = await page.$eval("#grid", (g) => g.style.transform);
await page.mouse.move(200, 300); await page.mouse.down(); await page.mouse.move(120, 220, { steps: 6 }); await page.mouse.up();
out("grid transform after drag", `${before || "(none)"} → ${await page.$eval("#grid", (g) => g.style.transform)}`);
await page.dblclick("#stage", { position: { x: 10, y: 10 } });
await page.waitForTimeout(350);
out("after double-tap recentre", await page.$eval("#grid", (g) => g.style.transform));

// long-press → editor
const box = await (await page.$('.hex[aria-label="Notatki"]')).boundingBox();
await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2);
await page.mouse.down(); await page.waitForTimeout(700); await page.mouse.up();
out("long-press opens editor", await page.$eval("#dlg-tile", (d) => d.open + " / " + document.querySelector("#f-name").value));
await page.click('#tile-form button[value="cancel"]');

// add a new tile via ＋ with a preset
await page.click("#btn-add");
await page.selectOption("#f-preset", { label: "🎬 Netflix" });
out("preset fills form", await page.evaluate(() => [f.name.value, f.kind.value, f.target.value]));
await page.screenshot({ path: `${SHOTS}/02-editor.png` });
await page.click('#tile-form button[value="save"]');
await page.waitForTimeout(100);
out("tiles after add", await page.$$eval(".hex", (els) => els.length));

// persistence
await page.reload();
await page.waitForTimeout(900);
out("tiles after reload", await page.$$eval(".hex", (els) => els.length));

// settings + export
await page.click("#btn-menu");
await page.click("#btn-export");
const exported = await page.$eval("#s-json", (t) => t.value);
out("export JSON tiles", JSON.parse(exported).tiles.length);
await page.screenshot({ path: `${SHOTS}/03-settings.png` });

// import broken JSON → error toast, state untouched
await page.fill("#s-json", "{nope");
await page.click("#btn-import");
out("bad import toast", await page.textContent("#toast"));
await page.click('#dlg-menu button[value="close"]');

// grow to 60 tiles to check the windmill layout at scale
await page.evaluate(() => {
  for (let i = 0; i < 39; i++) state.tiles.push({ id: "x" + i, name: "T" + i, glyph: String(i), color: i % 7, kind: "scheme", target: "x://" });
  render({ animate: true });
});
await page.waitForTimeout(1000);
await page.screenshot({ path: `${SHOTS}/04-60tiles.png` });
const big = await page.$$eval(".hex", (els) => new Set(els.map((e) => e.style.left + e.style.top)).size + "/" + els.length);
out("60 tiles unique positions", big);

// edit mode (fallback for long-press): real touch tap must open the editor, not launch
await page.click("#btn-menu");
await page.check("#s-edit");
await page.click('#dlg-menu button[value="close"]');
await page.tap('.hex[aria-label="Mapy"]', { force: true }); // jiggle animation = never "stable"
await page.waitForTimeout(150);
out("edit mode: touch tap opens editor", await page.$eval("#dlg-tile", (d) => d.open + " / " + document.querySelector("#f-name").value));

out("JS errors", errors.length ? errors : "none");
await browser.close();
