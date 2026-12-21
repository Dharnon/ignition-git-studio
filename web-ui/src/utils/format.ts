import { InlineSpan } from "../types/git";

export const GRAPH_LANE_COLORS = [
  "#38bdf8", // sky
  "#a78bfa", // violet
  "#34d399", // emerald
  "#fb923c", // orange
  "#f472b6", // pink
  "#facc15", // yellow
  "#2dd4bf", // teal
  "#f87171", // rose
];

export function laneColor(colorIndex: number): string {
  const len = GRAPH_LANE_COLORS.length;
  const idx = ((colorIndex % len) + len) % len;
  return GRAPH_LANE_COLORS[idx];
}

export function formatRelativeTime(epochSeconds: number): string {
  if (!epochSeconds || epochSeconds <= 0) {
    return "—";
  }
  const nowSec = Math.floor(Date.now() / 1000);
  const diff = nowSec - epochSeconds;
  if (diff < 60) {
    return diff <= 5 ? "just now" : `${diff}s ago`;
  }
  const mins = Math.floor(diff / 60);
  if (mins < 60) {
    return `${mins}m ago`;
  }
  const hours = Math.floor(mins / 60);
  if (hours < 24) {
    return `${hours}h ago`;
  }
  const days = Math.floor(hours / 24);
  if (days < 30) {
    return `${days}d ago`;
  }
  const months = Math.floor(days / 30);
  if (months < 12) {
    return `${months}mo ago`;
  }
  const years = Math.floor(days / 365);
  return `${years}y ago`;
}

export function formatAbsoluteTime(epochSeconds: number): string {
  if (!epochSeconds || epochSeconds <= 0) {
    return "—";
  }
  const d = new Date(epochSeconds * 1000);
  return d.toLocaleString(undefined, {
    year: "numeric",
    month: "short",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
  });
}

export function shortSha(sha: string | null | undefined): string {
  if (!sha) return "—";
  return sha.length > 7 ? sha.slice(0, 7) : sha;
}

export function parseInlineSpans(json: string | null | undefined): InlineSpan[] {
  if (!json) return [];
  try {
    const parsed = JSON.parse(json);
    if (!Array.isArray(parsed)) return [];
    return parsed
      .filter(
        (item): item is InlineSpan =>
          item &&
          typeof item.start === "number" &&
          typeof item.end === "number" &&
          item.end > item.start
      )
      .sort((a, b) => a.start - b.start);
  } catch {
    return [];
  }
}

export function scopeLabel(scope: string): string {
  switch (scope) {
    case "PROJECT":
      return "Project";
    case "CONFIG_CORE":
      return "Config (core)";
    case "CONFIG_MODE":
      return "Config (mode)";
    case "CONFIG_LOCAL":
      return "Config (local)";
    default:
      return "Other";
  }
}

export function statusCodeChar(status: string): string {
  switch (status) {
    case "ADDED":
      return "A";
    case "MODIFIED":
      return "M";
    case "DELETED":
      return "D";
    case "RENAMED":
      return "R";
    case "UNTRACKED":
      return "U";
    case "CONFLICT":
      return "!";
    default:
      return "?";
  }
}

export function copyToClipboard(text: string): Promise<boolean> {
  if (navigator.clipboard && navigator.clipboard.writeText) {
    return navigator.clipboard
      .writeText(text)
      .then(() => true)
      .catch(() => fallbackCopy(text));
  }
  return Promise.resolve(fallbackCopy(text));
}

function fallbackCopy(text: string): boolean {
  try {
    const ta = document.createElement("textarea");
    ta.value = text;
    ta.style.position = "fixed";
    ta.style.opacity = "0";
    document.body.appendChild(ta);
    ta.select();
    const ok = document.execCommand("copy");
    document.body.removeChild(ta);
    return ok;
  } catch {
    return false;
  }
}
