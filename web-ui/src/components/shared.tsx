import React, { useEffect, useLayoutEffect, useRef, useState } from "react";
import {
  ActionResponse,
  AgentClaimResponse,
  AgentWorktreeInfo,
  FileChange,
  ResourceScope,
  WorktreeInfo,
} from "../types/git";
import { statusCodeChar } from "../utils/format";

/* ==================== Cross-view contracts ==================== */

export interface ActionOptions {
  /** Toast title on success (defaults to the server message). */
  successTitle?: string;
  /** Called after a successful action (before refresh). */
  onSuccess?: (resp: ActionResponse) => void;
  /** Skip the success toast and the automatic refresh (used for chained steps). */
  quiet?: boolean;
}

/**
 * Runs a gateway mutation. `fn(false)` is executed first; if the gateway answers with a
 * safety warning (designers connected / sensitive files) the SafetyWarningModal is shown and,
 * when the user confirms, `fn(true)` is retried automatically. Resolves true on success.
 */
export type ActionRunner = (
  label: string,
  fn: (force: boolean) => Promise<ActionResponse>,
  opts?: ActionOptions
) => Promise<boolean>;

export interface ConfirmRequest {
  title: string;
  message: React.ReactNode;
  confirmLabel: string;
  tone?: "danger" | "warning" | "primary";
  checkboxLabel?: string;
  checkboxDefault?: boolean;
  onConfirm: (checked: boolean) => void;
}

export type ModalRequest =
  | { kind: "newBranch"; startPoint?: string }
  | { kind: "newWorktree"; startPoint?: string; branch?: string }
  | { kind: "newTag"; target: string }
  | { kind: "addRemote"; existingNames?: string[] }
  | { kind: "lockWorktree"; worktree: WorktreeInfo }
  | { kind: "claimWorktree"; baseRef?: string }
  | { kind: "connectAgent" };

export type ToastFn = (
  tone: "success" | "warning" | "error" | "info",
  title: string,
  detail?: string
) => void;

/* ==================== Resource grouping ==================== */

export interface FileGroup {
  key: string;
  category: string;
  displayName: string;
  scope: ResourceScope;
  files: FileChange[];
  hasSensitive: boolean;
  metadataOnly: boolean;
}

/** Groups files by Ignition resource key, preserving first-seen order. */
export function groupFilesByResource(files: FileChange[]): FileGroup[] {
  const map = new Map<string, FileGroup>();
  for (const f of files) {
    const key = f.resourceKey || f.path;
    let g = map.get(key);
    if (!g) {
      g = {
        key,
        category: displayLabel(f.resourceCategory || "File"),
        displayName: f.resourceDisplayName || f.path,
        scope: f.scope || "OTHER",
        files: [],
        hasSensitive: false,
        metadataOnly: true,
      };
      map.set(key, g);
    }
    g.files.push(f);
    if (f.sensitive) g.hasSensitive = true;
    if (!f.metadataOnly) g.metadataOnly = false;
  }
  return Array.from(map.values());
}

export function fileName(path: string): string {
  const idx = path.lastIndexOf("/");
  return idx >= 0 ? path.slice(idx + 1) : path;
}

export function fileDir(path: string): string {
  const idx = path.lastIndexOf("/");
  return idx >= 0 ? path.slice(0, idx) : "";
}

export const StatusChar: React.FC<{ status: string }> = ({ status }) => {
  const ch = statusCodeChar(status);
  const cls = ch === "!" ? "C" : ch === "?" ? "M" : ch;
  return (
    <span className={`igs-status-char igs-status-${cls}`} title={status}>
      {ch}
    </span>
  );
};

/* ==================== Context menu ==================== */

export interface ContextMenuItem {
  label: string;
  icon?: React.ReactNode;
  onSelect?: () => void;
  disabled?: boolean;
  danger?: boolean;
  separator?: boolean;
}

interface ContextMenuProps {
  x: number;
  y: number;
  title?: string;
  items: ContextMenuItem[];
  onClose: () => void;
}

export const ContextMenu: React.FC<ContextMenuProps> = ({ x, y, title, items, onClose }) => {
  const ref = useRef<HTMLDivElement>(null);
  const [pos, setPos] = useState<{ left: number; top: number }>({ left: x, top: y });

  // Clamp to the viewport once the menu has been measured.
  useLayoutEffect(() => {
    const el = ref.current;
    if (!el) return;
    const rect = el.getBoundingClientRect();
    const margin = 8;
    let left = x;
    let top = y;
    if (left + rect.width > window.innerWidth - margin) {
      left = Math.max(margin, window.innerWidth - rect.width - margin);
    }
    if (top + rect.height > window.innerHeight - margin) {
      top = Math.max(margin, y - rect.height);
      if (top + rect.height > window.innerHeight - margin) {
        top = Math.max(margin, window.innerHeight - rect.height - margin);
      }
    }
    setPos({ left, top });
    const first = el.querySelector<HTMLButtonElement>("button:not(:disabled)");
    first?.focus({ preventScroll: true });
  }, [x, y]);

  useEffect(() => {
    const onDown = (e: MouseEvent) => {
      if (ref.current && !ref.current.contains(e.target as Node)) onClose();
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.stopPropagation();
        onClose();
        return;
      }
      if (e.key === "ArrowDown" || e.key === "ArrowUp") {
        e.preventDefault();
        const buttons = Array.from(
          ref.current?.querySelectorAll<HTMLButtonElement>("button:not(:disabled)") || []
        );
        if (buttons.length === 0) return;
        const idx = buttons.indexOf(document.activeElement as HTMLButtonElement);
        const next =
          e.key === "ArrowDown"
            ? buttons[(idx + 1) % buttons.length]
            : buttons[(idx - 1 + buttons.length) % buttons.length];
        next.focus();
      }
    };
    const onBlurish = () => onClose();
    window.addEventListener("mousedown", onDown, true);
    window.addEventListener("keydown", onKey, true);
    window.addEventListener("resize", onBlurish);
    window.addEventListener("blur", onBlurish);
    document.addEventListener("scroll", onBlurish, true);
    return () => {
      window.removeEventListener("mousedown", onDown, true);
      window.removeEventListener("keydown", onKey, true);
      window.removeEventListener("resize", onBlurish);
      window.removeEventListener("blur", onBlurish);
      document.removeEventListener("scroll", onBlurish, true);
    };
  }, [onClose]);

  return (
    <div
      ref={ref}
      className="igs-context-menu"
      role="menu"
      style={{ left: pos.left, top: pos.top }}
      onContextMenu={(e) => e.preventDefault()}
    >
      {title && <div className="igs-context-label">{title}</div>}
      {items.map((item, idx) =>
        item.separator ? (
          <div key={`sep-${idx}`} className="igs-context-sep" role="separator" />
        ) : (
          <button
            key={item.label}
            type="button"
            role="menuitem"
            className={`igs-context-item ${item.danger ? "is-danger" : ""}`}
            disabled={item.disabled}
            onClick={() => {
              onClose();
              item.onSelect?.();
            }}
          >
            <span style={{ width: 14, display: "inline-flex", justifyContent: "center" }}>
              {item.icon}
            </span>
            <span>{item.label}</span>
          </button>
        )
      )}
    </div>
  );
};

/** Debounces a value. */
export function useDebounced<T>(value: T, delayMs: number): T {
  const [v, setV] = useState(value);
  useEffect(() => {
    const t = window.setTimeout(() => setV(value), delayMs);
    return () => window.clearTimeout(t);
  }, [value, delayMs]);
  return v;
}

export function errMsg(e: unknown): string {
  if (e instanceof Error) return e.message;
  return String(e);
}

/* ==================== Agent worktree helpers ==================== */

export function displayLabel(name: string): string {
  const value = name.replace(/_/g, " ").trim();
  if (!value) return "";
  if (/^github$/i.test(value)) return "GitHub";
  if (/^gitlab$/i.test(value)) return "GitLab";
  if (/^(JSON|SQL|SSH|UDT|XML|API|CSV|HTML|CSS|YAML|SVG|PDF|UI|OPC|UA|HMI|PLC|OEE|KPI|MES)$/i.test(value)) {
    return value.toUpperCase();
  }
  if (/^udts$/i.test(value)) return "UDTs";
  // Preserve already mixed-case display names (e.g. "Tags / UDTs", "Perspective View", "Named Query").
  if (/[a-z]/.test(value) && /[A-Z]/.test(value)) return value;
  return value.charAt(0).toUpperCase() + value.slice(1).toLowerCase();
}

export const AGENT_NAMES = ["claude", "codex", "gemini", "human"] as const;
export const AGENT_STATUSES = ["WORKING", "READY", "MERGED", "ABANDONED"] as const;

export function agentNameOf(info: AgentWorktreeInfo): string {
  return (info.meta?.agentName || "human").toLowerCase();
}

/** Display title for an agent worktree: its task, falling back to the folder name. */
export function agentTaskOf(info: AgentWorktreeInfo): string {
  return info.meta?.task?.trim() || info.worktree.name;
}

/** Resources that differ from the live Gateway. */
export function changedCountOf(info: AgentWorktreeInfo): number {
  return info.changedResources.filter((r) => r.liveComparison !== "SAME").length;
}

function agentClass(name: string): string {
  const n = name.toLowerCase();
  return n === "claude" || n === "codex" || n === "gemini" ? n : "human";
}

export const AgentBadge: React.FC<{ name: string; size?: "sm" | "md" }> = ({ name, size = "sm" }) => (
  <span className={`igs-agent-badge igs-agent-${agentClass(name)} ${size === "md" ? "is-md" : ""}`} title={`Agent: ${name}`}>
    {displayLabel(name)}
  </span>
);

export const AgentStatusPill: React.FC<{ status: string | null | undefined }> = ({ status }) => {
  if (!status) return null;
  const s = status.toUpperCase();
  const cls = s === "READY" ? "is-ready" : s === "WORKING" ? "is-working" : "is-muted";
  return <span className={`igs-status-pill ${cls}`}>{displayLabel(s)}</span>;
};

/** Adapts the claim endpoint's response to the generic mutation-runner contract. */
export function claimToAction(resp: AgentClaimResponse): ActionResponse {
  return {
    ok: resp.ok,
    message: resp.message,
    code: resp.code,
    detail: resp.worktree ? resp.worktree.worktree.path : null,
    rescanned: false,
    activeDesigners: null,
    blockedPaths: null,
  };
}

/** Shortens 40-char commit SHAs inside a label ("<sha40>^" → "f734b03^"). */
export function shortenShas(label: string): string {
  return label.replace(/\b([0-9a-f]{40})\b/gi, (m) => m.slice(0, 7));
}
