import * as R from "remeda";

/// The clay mascot's shared drawing: its colour, its outline, and the wonky head path. Projects and agents both use it.

/// Tailwind's default 500 and 600 shades, no oranges, each toned down a touch towards warm grey (see `muted`).
const COLORS = [
  { from: "#06b6d4", to: "#0891b2", mantine: "cyan" }, // cyan
  { from: "#0ea5e9", to: "#0284c7", mantine: "blue" }, // sky
  { from: "#f43f5e", to: "#e11d48", mantine: "red" }, // rose
  { from: "#10b981", to: "#059669", mantine: "green" }, // emerald
  { from: "#8b5cf6", to: "#7c3aed", mantine: "violet" }, // violet
  { from: "#ec4899", to: "#db2777", mantine: "pink" }, // pink
  { from: "#14b8a6", to: "#0d9488", mantine: "teal" }, // teal
  { from: "#6366f1", to: "#4f46e5", mantine: "indigo" }, // indigo
];

export type Point = { x: number; y: number };

/// The clay's colour (`from`) and its darker second tone (`to`), picked by id, so it stays put when lists reorder.
export function clayColour(id: string): { from: string; to: string } {
  const colour = pick(id);
  return { from: muted(colour.from), to: muted(colour.to) };
}

/// The Mantine palette colour nearest the clay's, for Mantine's own colour variants (a `light` ThemeIcon).
export function clayMantineColour(id: string): string {
  return pick(id).mantine;
}

/// The id's palette entry.
function pick(id: string) {
  return COLORS[R.sumBy([...id], (c) => c.charCodeAt(0)) % COLORS.length];
}

/// A palette colour with its brightness taken down a little, so it doesn't shout.
function muted(colour: string): string {
  return `color-mix(in oklab, ${colour} 80%, #7d756c)`;
}

/// A clay form's crisp outline: its own colour, darker.
export function edge(colour: string): string {
  return `color-mix(in oklab, ${colour} 70%, black)`;
}

/// A closed path round the corners: each corner rounded by `radius`, each side bowed out or in by `bow()`, away from
/// `centre`.
export function headPath(corners: Point[], centre: Point, radius: number, bow: () => number): string {
  const towards = (from: Point, to: Point) => {
    const d = Math.hypot(to.x - from.x, to.y - from.y);
    return { x: from.x + ((to.x - from.x) / d) * radius, y: from.y + ((to.y - from.y) / d) * radius };
  };
  const at = (i: number) => corners[(i + corners.length) % corners.length];
  const exits = corners.map((c, i) => towards(c, at(i + 1)));
  const entries = corners.map((c, i) => towards(c, at(i - 1)));
  const parts = [`M${fmt(exits[0])}`];
  for (let i = 1; i <= corners.length; i++) {
    const from = exits[i - 1];
    const to = entries[i % corners.length];
    const mid = { x: (from.x + to.x) / 2, y: (from.y + to.y) / 2 };
    const out = Math.hypot(mid.x - centre.x, mid.y - centre.y);
    const b = bow();
    const control = { x: mid.x + ((mid.x - centre.x) / out) * b, y: mid.y + ((mid.y - centre.y) / out) * b };
    parts.push(`Q${fmt(control)} ${fmt(to)}`, `Q${fmt(at(i))} ${fmt(exits[i % corners.length])}`);
  }
  return `${parts.join(" ")}Z`;
}

function fmt(p: Point): string {
  return `${p.x.toFixed(2)} ${p.y.toFixed(2)}`;
}

/// A repeatable stream of numbers in [0, 1) from an id (FNV-1a into mulberry32).
export function seededRandom(seed: string): () => number {
  let h = 2166136261;
  for (const ch of seed) {
    h = Math.imul(h ^ ch.charCodeAt(0), 16777619);
  }
  return () => {
    h = (h + 0x6d2b79f5) | 0;
    let t = Math.imul(h ^ (h >>> 15), 1 | h);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
