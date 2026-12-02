// HexGrid for iOS — PWA prototype.
// iOS does not let a web app (or any App Store app) list or launch installed apps directly,
// so every tile is a URL: an app URL scheme, a Shortcuts "run-shortcut" link, or a web page.
"use strict";

const STORAGE_KEY = "hexgrid.v1";
const LONG_PRESS_MS = 500;
const PAN_SLOP_PX = 8;

// ---------- state ----------

const uid = () => Math.random().toString(36).slice(2, 10);

function defaultState() {
  return {
    tiles: DEFAULT_TILES.map((t) => ({ id: uid(), ...t })),
    settings: { radius: 36, labels: true, colors: true },
  };
}

function loadState() {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return defaultState();
    const s = JSON.parse(raw);
    if (!Array.isArray(s.tiles)) throw new Error("tiles missing");
    return { tiles: s.tiles, settings: { ...defaultState().settings, ...s.settings } };
  } catch (e) {
    console.warn("HexGrid: bad saved state, using defaults", e);
    toast("Zapisana konfiguracja uszkodzona — wczytano domyślną");
    return defaultState();
  }
}

let state;
const save = () => localStorage.setItem(STORAGE_KEY, JSON.stringify(state));

// ---------- layout ----------

const norm = (s) => s.toLocaleLowerCase("pl").normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/ł/g, "l");

function placeTiles(tiles, query) {
  if (query) {
    // Search: best matches spiral out from the centre.
    const q = norm(query);
    const hits = tiles
      .filter((t) => norm(t.name).includes(q))
      .sort((a, b) => norm(a.name).indexOf(q) - norm(b.name).indexOf(q) || a.name.localeCompare(b.name, "pl"));
    const slots = Hex.windmillSpiral(Hex.ringsFor(hits.length), NUM_BUCKETS);
    return hits.map((t, i) => ({ tile: t, slot: slots[i], inner: false }));
  }

  const slots = Hex.windmillSpiral(Hex.ringsFor(tiles.length), NUM_BUCKETS);
  const center = tiles.filter((t) => t.center).slice(0, 7);
  const rest = tiles.filter((t) => !center.includes(t));

  // One queue per colour bucket, plus neutral; this is what draws the windmill blades.
  const queues = Array.from({ length: COLORS.length }, () => []);
  for (const t of rest) queues[t.color in COLORS ? t.color : 6].push(t);

  const takeFor = (bucket) => {
    if (bucket >= 0 && queues[bucket].length) return queues[bucket].shift();
    if (queues[6].length) return queues[6].shift();
    let best = null;
    for (const qu of queues) if (qu.length && (!best || qu.length > best.length)) best = qu;
    return best ? best.shift() : null;
  };

  const out = [];
  slots.forEach((slot, i) => {
    let tile;
    if (i < 7 && center.length) tile = center.shift();
    else tile = takeFor(slot.bucket);
    if (tile) out.push({ tile, slot, inner: i < 7 && tile.center });
  });
  return out;
}

// ---------- rendering ----------

const $ = (sel) => document.querySelector(sel);
const stage = $("#stage");
const grid = $("#grid");
let offset = { x: 0, y: 0 };

function applyOffset() {
  grid.style.transform = `translate(${offset.x}px, ${offset.y}px)`;
}

function render({ animate = false } = {}) {
  const { radius, labels, colors } = state.settings;
  const w = Hex.SQRT3 * radius;
  const h = 2 * radius;
  document.documentElement.style.setProperty("--hex-w", `${w}px`);
  document.documentElement.style.setProperty("--hex-h", `${h}px`);
  document.documentElement.style.setProperty("--hex-r", `${radius}px`);

  const placed = placeTiles(state.tiles, $("#search").value.trim());
  const frag = document.createDocumentFragment();

  for (const { tile, slot, inner } of placed) {
    const p = Hex.toPixel(slot.q, slot.r, radius);
    const el = document.createElement("button");
    el.className = "hex" + (inner ? " inner" : "") + (animate ? " pop" : "");
    el.dataset.id = tile.id;
    el.style.left = `${p.x - w / 2}px`;
    el.style.top = `${p.y - h / 2}px`;
    el.style.setProperty("--delay", `${slot.ring * 45}ms`);
    if (!inner && colors) el.style.setProperty("--tint", (COLORS[tile.color] || COLORS[6]).hex);
    el.setAttribute("aria-label", tile.name);

    const glyph = document.createElement("span");
    glyph.className = "glyph";
    glyph.textContent = tile.glyph || tile.name.slice(0, 2);
    el.append(glyph);

    if (labels) {
      const lab = document.createElement("span");
      lab.className = "label";
      lab.textContent = tile.name;
      el.append(lab);
    }
    frag.append(el);
  }

  grid.replaceChildren(frag);
  if (!placed.length) {
    const empty = document.createElement("p");
    empty.className = "empty";
    empty.textContent = $("#search").value ? "Brak wyników — Enter szuka w sieci" : "Pusto — dodaj kafelek przyciskiem ＋";
    grid.append(empty);
  }
}

// ---------- launching ----------

function urlFor(tile) {
  switch (tile.kind) {
    case "shortcut":
      return "shortcuts://run-shortcut?name=" + encodeURIComponent(tile.target);
    case "scheme":
    case "url":
      return tile.target;
    default:
      return null;
  }
}

function launch(tile) {
  const url = urlFor(tile);
  if (!url) return toast(`„${tile.name}”: brak celu`);

  if (tile.kind === "url") {
    // In standalone mode this hands the page to Safari instead of navigating the launcher away.
    window.open(url, "_blank", "noopener");
    return;
  }

  // If the page is still visible after a moment, iOS did not hand off to another app.
  let left = false;
  const onHide = () => { if (document.hidden) left = true; };
  document.addEventListener("visibilitychange", onHide);
  setTimeout(() => {
    document.removeEventListener("visibilitychange", onHide);
    if (!left && !document.hidden) {
      toast(tile.kind === "shortcut"
        ? `Nie otwarto. Czy masz w Skrótach skrót „${tile.target}”?`
        : `Nie otwarto „${tile.name}”. Aplikacja zainstalowana? Scheme: ${tile.target}`);
    }
  }, 1800);

  window.location.href = url;
}

// ---------- gestures (tap / long-press / pan) ----------

let gesture = null;

stage.addEventListener("pointerdown", (e) => {
  if (e.button !== 0) return;
  const hex = e.target.closest(".hex");
  gesture = { id: e.pointerId, x0: e.clientX, y0: e.clientY, ox: offset.x, oy: offset.y, hex, panning: false, longFired: false };
  if (hex) {
    hex.classList.add("pressed");
    gesture.timer = setTimeout(() => {
      gesture.longFired = true;
      hex.classList.remove("pressed");
      if (navigator.vibrate) navigator.vibrate(10);
      openTileEditor(state.tiles.find((t) => t.id === hex.dataset.id));
    }, LONG_PRESS_MS);
  }
  stage.setPointerCapture(e.pointerId);
});

stage.addEventListener("pointermove", (e) => {
  if (!gesture || e.pointerId !== gesture.id) return;
  const dx = e.clientX - gesture.x0;
  const dy = e.clientY - gesture.y0;
  if (!gesture.panning && Math.hypot(dx, dy) > PAN_SLOP_PX) {
    gesture.panning = true;
    clearTimeout(gesture.timer);
    gesture.hex?.classList.remove("pressed");
  }
  if (gesture.panning) {
    offset = { x: gesture.ox + dx, y: gesture.oy + dy };
    applyOffset();
  }
});

function endGesture(e, cancelled) {
  if (!gesture || e.pointerId !== gesture.id) return;
  clearTimeout(gesture.timer);
  gesture.hex?.classList.remove("pressed");
  if (!cancelled && !gesture.panning && !gesture.longFired && gesture.hex) {
    const tile = state.tiles.find((t) => t.id === gesture.hex.dataset.id);
    // Edit mode is the fallback in case iOS cancels the long-press with pointercancel.
    if (tile) editMode ? openTileEditor(tile) : launch(tile);
  }
  gesture = null;
}
stage.addEventListener("pointerup", (e) => endGesture(e, false));
stage.addEventListener("pointercancel", (e) => endGesture(e, true));
stage.addEventListener("contextmenu", (e) => e.preventDefault());

// Double-tap on empty space recentres (like Android animateToOrigin).
stage.addEventListener("dblclick", (e) => {
  if (e.target.closest(".hex")) return;
  offset = { x: 0, y: 0 };
  grid.classList.add("glide");
  applyOffset();
  setTimeout(() => grid.classList.remove("glide"), 300);
});

// ---------- search ----------

const search = $("#search");
search.addEventListener("input", () => {
  offset = { x: 0, y: 0 };
  applyOffset();
  render();
});
search.addEventListener("keydown", (e) => {
  if (e.key !== "Enter") return;
  e.preventDefault();
  const first = placeTiles(state.tiles, search.value.trim())[0];
  if (first) launch(first.tile);
  else if (search.value.trim()) window.location.href = "x-web-search://?" + encodeURIComponent(search.value.trim());
  search.value = "";
  search.blur();
  render();
});

// ---------- tile editor ----------

const dlgTile = $("#dlg-tile");
const f = {
  preset: $("#f-preset"), name: $("#f-name"), glyph: $("#f-glyph"), kind: $("#f-kind"),
  target: $("#f-target"), hint: $("#f-hint"), center: $("#f-center"), colors: $("#f-colors"),
};
let editing = null; // tile being edited, or null for a new one

PRESETS.forEach((p, i) => {
  const o = document.createElement("option");
  o.value = i;
  o.textContent = `${p.glyph} ${p.name}`;
  f.preset.append(o);
});

COLORS.forEach((c) => {
  const l = document.createElement("label");
  l.className = "swatch";
  l.title = c.name;
  l.style.setProperty("--c", c.hex);
  l.innerHTML = `<input type="radio" name="color" value="${c.id}"><span></span>`;
  f.colors.append(l);
});

const HINTS = {
  shortcut: (t) => `W aplikacji Skróty utwórz skrót o nazwie dokładnie „${t || "HG Nazwa"}” z jedną akcją „Otwórz aplikację” i wybierz w niej aplikację. Działa dla każdej aplikacji, ale na ułamek sekundy mignie aplikacja Skróty.`,
  scheme: () => "Np. whatsapp:// albo spotify: — zadziała tylko, jeśli aplikacja jest zainstalowana i obsługuje ten scheme.",
  url: () => "Pełny adres https://… — otworzy się w Safari.",
};

function refreshHint() {
  f.hint.textContent = HINTS[f.kind.value](f.target.value.trim());
  f.target.placeholder = { shortcut: "HG Aparat", scheme: "whatsapp://", url: "https://…" }[f.kind.value];
}
f.kind.addEventListener("change", () => {
  if (f.kind.value === "shortcut" && !f.target.value) f.target.value = "HG " + f.name.value;
  refreshHint();
});
f.target.addEventListener("input", refreshHint);

function fillForm(t) {
  f.name.value = t.name || "";
  f.glyph.value = t.glyph || "";
  f.kind.value = t.kind || "shortcut";
  f.target.value = t.target || "";
  f.center.checked = !!t.center;
  const c = f.colors.querySelector(`input[value="${t.color ?? 6}"]`);
  if (c) c.checked = true;
  refreshHint();
}

f.preset.addEventListener("change", () => {
  const p = PRESETS[f.preset.value];
  if (p) fillForm({ ...p, center: f.center.checked });
});

function readForm() {
  return {
    name: f.name.value.trim(),
    glyph: f.glyph.value.trim(),
    kind: f.kind.value,
    target: f.target.value.trim(),
    center: f.center.checked,
    color: Number(f.colors.querySelector("input:checked")?.value ?? 6),
  };
}

function openTileEditor(tile) {
  editing = tile || null;
  $("#tile-title").textContent = tile ? "Edytuj kafelek" : "Nowy kafelek";
  $("#btn-delete").hidden = !tile;
  f.preset.value = "";
  fillForm(tile || { kind: "shortcut", color: 6 });
  dlgTile.showModal();
}

dlgTile.addEventListener("close", () => {
  if (dlgTile.returnValue !== "save") return;
  const data = readForm();
  if (!data.name) return;
  if (data.center && !(editing && editing.center) && state.tiles.filter((t) => t.center).length >= 7) {
    data.center = false;
    toast("Środek ma już 7 kafelków — dodano na zewnątrz");
  }
  if (editing) Object.assign(editing, data);
  else state.tiles.push({ id: uid(), ...data });
  save();
  render();
});

$("#btn-delete").addEventListener("click", () => {
  if (!editing || !confirm(`Usunąć „${editing.name}”?`)) return;
  state.tiles = state.tiles.filter((t) => t !== editing);
  save();
  dlgTile.close("cancel");
  render();
});

$("#btn-test").addEventListener("click", () => {
  const d = readForm();
  if (d.target) launch({ ...d, name: d.name || d.target });
});

$("#btn-add").addEventListener("click", () => openTileEditor(null));

// ---------- settings ----------

const dlgMenu = $("#dlg-menu");
const s = { radius: $("#s-radius"), labels: $("#s-labels"), colors: $("#s-colors"), edit: $("#s-edit"), json: $("#s-json") };
let editMode = false; // session-only on purpose: the launcher always starts in launch mode

$("#btn-menu").addEventListener("click", () => {
  s.radius.value = state.settings.radius;
  s.labels.checked = state.settings.labels;
  s.colors.checked = state.settings.colors;
  s.edit.checked = editMode;
  s.json.value = "";
  const standalone = navigator.standalone || matchMedia("(display-mode: standalone)").matches;
  $("#s-mode").textContent = standalone
    ? "Tryb: aplikacja z ekranu głównego. Ta konfiguracja jest osobna od tej w Safari."
    : "Tryb: karta Safari. Udostępnij → „Do ekranu początkowego”, żeby mieć pełny ekran. Konfiguracja z Safari NIE przechodzi do aplikacji z ekranu — użyj Eksport/Import.";
  dlgMenu.showModal();
});

s.radius.addEventListener("input", () => { state.settings.radius = Number(s.radius.value); save(); render(); });
s.labels.addEventListener("change", () => { state.settings.labels = s.labels.checked; save(); render(); });
s.colors.addEventListener("change", () => { state.settings.colors = s.colors.checked; save(); render(); });
s.edit.addEventListener("change", () => {
  editMode = s.edit.checked;
  document.body.classList.toggle("editing", editMode);
});

$("#btn-export").addEventListener("click", async () => {
  s.json.value = JSON.stringify(state, null, 1);
  try {
    await navigator.clipboard.writeText(s.json.value);
    toast("Skopiowano do schowka");
  } catch {
    s.json.select();
    toast("Zaznaczono — skopiuj ręcznie");
  }
});

$("#btn-import").addEventListener("click", () => {
  try {
    const next = JSON.parse(s.json.value);
    if (!Array.isArray(next.tiles)) throw new Error("brak pola tiles");
    next.tiles = next.tiles.map((t) => ({ id: t.id || uid(), ...t }));
    state = { tiles: next.tiles, settings: { ...state.settings, ...next.settings } };
    save();
    render({ animate: true });
    toast(`Zaimportowano ${state.tiles.length} kafelków`);
  } catch (e) {
    toast("Import nieudany: " + e.message);
  }
});

$("#btn-reset").addEventListener("click", () => {
  if (!confirm("Przywrócić domyślne kafelki? Twoje zmiany zostaną utracone.")) return;
  state = defaultState();
  save();
  render({ animate: true });
});

// ---------- misc ----------

let toastTimer;
function toast(msg) {
  const el = $("#toast");
  el.textContent = msg;
  el.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove("show"), 3500);
}

// Coming back from another app: recentre and replay the ring animation, like the Android home.
document.addEventListener("visibilitychange", () => {
  if (document.hidden) return;
  if (dlgTile.open || dlgMenu.open) return;
  offset = { x: 0, y: 0 };
  applyOffset();
  render({ animate: true });
});

if ("serviceWorker" in navigator && window.isSecureContext) {
  navigator.serviceWorker.register("sw.js").catch((e) => console.warn("SW registration failed", e));
}

state = loadState();
render({ animate: true });
