// Preset tiles. iOS gives web apps no list of installed apps, so this is hand-curated.
// URL schemes are the publicly known ones; NONE are verified on a real iPhone yet.
// Any app without a scheme (Camera, Clock, banks…) → kind "shortcut" + an iOS Shortcut
// named exactly like `target` that contains a single "Open App" action.
"use strict";

// 0..5 = windmill buckets (same hues as Android ColorExtractor.BUCKET_COLORS), 6 = neutral.
const COLORS = [
  { id: 0, name: "czerwony", hex: "#FF5252" },
  { id: 1, name: "pomarańczowy", hex: "#FF9800" },
  { id: 2, name: "żółty", hex: "#FFEB3B" },
  { id: 3, name: "zielony", hex: "#4CAF50" },
  { id: 4, name: "niebieski", hex: "#2196F3" },
  { id: 5, name: "fioletowy", hex: "#9C27B0" },
  { id: 6, name: "neutralny", hex: "#9898C0" },
];
const NUM_BUCKETS = 6;

const PRESETS = [
  // Apple
  { name: "Wiadomości", glyph: "💬", color: 3, kind: "scheme", target: "sms:" },
  { name: "FaceTime", glyph: "📹", color: 3, kind: "scheme", target: "facetime:" },
  { name: "Mail", glyph: "✉️", color: 4, kind: "scheme", target: "message://" },
  { name: "Mapy", glyph: "🗺️", color: 3, kind: "scheme", target: "maps://" },
  { name: "Muzyka", glyph: "🎵", color: 0, kind: "scheme", target: "music://" },
  { name: "Kalendarz", glyph: "📅", color: 0, kind: "scheme", target: "calshow://" },
  { name: "Notatki", glyph: "📝", color: 2, kind: "scheme", target: "mobilenotes://" },
  { name: "Zdjęcia", glyph: "🖼️", color: 1, kind: "scheme", target: "photos-redirect://" },
  { name: "Skróty", glyph: "⚡", color: 5, kind: "scheme", target: "shortcuts://" },
  { name: "App Store", glyph: "🅰️", color: 4, kind: "scheme", target: "itms-apps://" },
  { name: "Szukaj w sieci", glyph: "🔎", color: 4, kind: "scheme", target: "x-web-search://" },
  // Apple apps without a public scheme → Shortcut
  { name: "Aparat", glyph: "📷", color: 6, kind: "shortcut", target: "HG Aparat" },
  { name: "Telefon", glyph: "📞", color: 3, kind: "shortcut", target: "HG Telefon" },
  { name: "Zegar", glyph: "⏰", color: 6, kind: "shortcut", target: "HG Zegar" },
  { name: "Ustawienia", glyph: "⚙️", color: 6, kind: "shortcut", target: "HG Ustawienia" },
  { name: "Safari", glyph: "🧭", color: 4, kind: "shortcut", target: "HG Safari" },
  // Third party
  { name: "WhatsApp", glyph: "🟢", color: 3, kind: "scheme", target: "whatsapp://" },
  { name: "Telegram", glyph: "✈️", color: 4, kind: "scheme", target: "tg://" },
  { name: "Messenger", glyph: "💭", color: 4, kind: "scheme", target: "fb-messenger://" },
  { name: "Instagram", glyph: "📸", color: 5, kind: "scheme", target: "instagram://" },
  { name: "YouTube", glyph: "▶️", color: 0, kind: "scheme", target: "youtube://" },
  { name: "Spotify", glyph: "🎧", color: 3, kind: "scheme", target: "spotify:" },
  { name: "Netflix", glyph: "🎬", color: 0, kind: "scheme", target: "nflx://" },
  { name: "Google Maps", glyph: "📍", color: 3, kind: "scheme", target: "comgooglemaps://" },
  { name: "Gmail", glyph: "📧", color: 0, kind: "scheme", target: "googlegmail://" },
  { name: "Slack", glyph: "#", color: 5, kind: "scheme", target: "slack://" },
  { name: "Notion", glyph: "N", color: 6, kind: "scheme", target: "notion://" },
  { name: "Waze", glyph: "🚗", color: 4, kind: "scheme", target: "waze://" },
  { name: "Uber", glyph: "U", color: 6, kind: "scheme", target: "uber://" },
  { name: "X", glyph: "𝕏", color: 6, kind: "scheme", target: "twitter://" },
];

// Default home: 19 tiles = two full rings (symmetric hex). First 7 go to the white centre (like Android favourites).
const DEFAULT_TILES = [
  "Telefon", "Wiadomości", "Safari", "Aparat", "Zdjęcia", "Mail", "WhatsApp",
  "Kalendarz", "Muzyka", "Mapy", "Notatki", "Zegar", "Ustawienia", "Skróty",
  "YouTube", "Spotify", "Telegram", "Messenger", "Instagram",
].map((name, i) => {
  const p = PRESETS.find((x) => x.name === name);
  return { ...p, center: i < 7 };
});
