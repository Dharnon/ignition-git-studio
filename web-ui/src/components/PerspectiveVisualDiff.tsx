import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { gitApi } from "../api/gitApi";
import {
  DiffResponse,
  SemanticDiffResponse,
  VisualPreviewCapture,
  VisualPreviewMetrics,
} from "../types/git";
import { copyToClipboard, formatRelativeTime, shortSha } from "../utils/format";
import {
  IconAlert,
  IconCheck,
  IconChevronDown,
  IconChevronRight,
  IconColumns,
  IconCopy,
  IconDesktop,
  IconEye,
  IconImage,
  IconMobile,
  IconRefresh,
  IconSliders,
} from "./Icons";
import { displayLabel } from "./shared";

type VisualCompareMode = "side-by-side" | "slider" | "diff";

export interface PerspectiveVisualDiffProps {
  diff: DiffResponse;
  captures: VisualPreviewCapture[];
  loading?: boolean;
  repoId?: string;
  worktreePath?: string;
  currentHeadSha?: string;
  semantic?: SemanticDiffResponse | null;
  onRefresh?: () => void;
  onToast?: (
    tone: "success" | "warning" | "error" | "info",
    title: string,
    detail?: string
  ) => void;
}

/* ---------------------------------------------------------------- */
/* Helpers                                                           */
/* ---------------------------------------------------------------- */

function isRecord(v: unknown): v is Record<string, unknown> {
  return !!v && typeof v === "object" && !Array.isArray(v);
}

function viewportIcon(vp: string): React.ReactNode {
  const lower = vp.toLowerCase();
  if (lower.includes("mobile") || lower.includes("phone")) {
    return <IconMobile size={13} />;
  }
  return <IconDesktop size={13} />;
}

function extractViewPath(filePath: string): string {
  const marker = "com.inductiveautomation.perspective/views/";
  const idx = filePath.indexOf(marker);
  const sub = idx >= 0 ? filePath.slice(idx + marker.length) : filePath;
  return sub.replace(/\/view\.json$/, "") || filePath;
}

function formatPx(val: number): string {
  return `${Math.round(val)}px`;
}

function formatPct(val: number): string {
  if (!Number.isFinite(val)) return "0.0%";
  return `${val.toFixed(val > 0 && val < 0.1 ? 2 : 1)}%`;
}

function resolveImageUrl(
  capture: VisualPreviewCapture,
  kind: "before" | "after" | "diff",
  repoId?: string,
  worktreePath?: string
): string | null {
  if (kind === "before" && capture.beforeImageUrl) return capture.beforeImageUrl;
  if (kind === "after" && capture.afterImageUrl) return capture.afterImageUrl;
  if (kind === "diff" && capture.diffImageUrl) return capture.diffImageUrl;

  const present =
    kind === "before"
      ? capture.hasBeforePng
      : kind === "after"
      ? capture.hasAfterPng
      : capture.hasDiffPng;
  if (!present || !repoId || !worktreePath) return null;
  return gitApi.visualPreviewImageUrl(repoId, worktreePath, capture.id, kind);
}

/* ---------------------------------------------------------------- */
/* Structural Wireframe Fallback Parser                              */
/* ---------------------------------------------------------------- */

type NodeChangeStatus = "unchanged" | "added" | "removed" | "modified";

interface ParsedBinding {
  prop: string;
  type: string;
  target: string;
}

interface ParsedNode {
  pathKey: string;
  name: string;
  type: string;
  shortType: string;
  direction: "row" | "column";
  justify?: string;
  basis?: string;
  grow?: number;
  labelText?: string;
  viewPath?: string;
  bgColor?: string;
  bindings: ParsedBinding[];
  positionSummary?: string;
  coordBox?: { x?: number; y?: number; width?: number; height?: number };
  signature: string;
  children: ParsedNode[];
}

function summarizeBinding(prop: string, cfg: unknown): ParsedBinding | null {
  if (!isRecord(cfg) || !isRecord(cfg.binding)) return null;
  const b = cfg.binding;
  const type = typeof b.type === "string" ? b.type : "binding";
  let target = "";
  if (isRecord(b.config)) {
    if (typeof b.config.path === "string") target = b.config.path;
    else if (typeof b.config.expression === "string") target = b.config.expression;
    else if (typeof b.config.queryPath === "string") target = b.config.queryPath;
  }
  return { prop, type, target };
}

function parseNode(
  raw: unknown,
  parentPath: string,
  indexFallback: number
): ParsedNode | null {
  if (!isRecord(raw)) return null;
  const meta = isRecord(raw.meta) ? raw.meta : {};
  const props = isRecord(raw.props) ? raw.props : {};
  const position = isRecord(raw.position) ? raw.position : {};
  const style = isRecord(props.style) ? props.style : {};
  const name =
    typeof meta.name === "string" && meta.name.trim()
      ? meta.name.trim()
      : `node-${indexFallback}`;
  const pathKey = parentPath ? `${parentPath} / ${name}` : name;
  const type = typeof raw.type === "string" ? raw.type : "component";
  const shortType = type.replace(/^ia\./, "");
  const direction: "row" | "column" =
    props.direction === "row" ? "row" : "column";
  const justify =
    typeof props.justify === "string" ? props.justify : undefined;
  const basis =
    typeof position.basis === "string"
      ? position.basis
      : typeof position.basis === "number"
      ? `${position.basis}px`
      : undefined;
  const grow = typeof position.grow === "number" ? position.grow : undefined;

  let labelText: string | undefined;
  if (typeof props.text === "string") labelText = props.text;
  else if (isRecord(props.params) && typeof props.params.label === "string") {
    labelText = props.params.label;
  }

  const viewPath = typeof props.path === "string" ? props.path : undefined;
  const bgColor =
    typeof style.backgroundColor === "string"
      ? style.backgroundColor
      : undefined;

  const coordBox =
    typeof position.x === "number" ||
    typeof position.y === "number" ||
    typeof position.width === "number" ||
    typeof position.height === "number"
      ? {
          x: typeof position.x === "number" ? position.x : undefined,
          y: typeof position.y === "number" ? position.y : undefined,
          width:
            typeof position.width === "number" ? position.width : undefined,
          height:
            typeof position.height === "number" ? position.height : undefined,
        }
      : undefined;

  const posParts: string[] = [];
  if (basis) posParts.push(`basis ${basis}`);
  if (grow !== undefined) posParts.push(`grow ${grow}`);
  if (coordBox) {
    posParts.push(
      `${coordBox.x ?? 0},${coordBox.y ?? 0} ${coordBox.width ?? "auto"}×${coordBox.height ?? "auto"}`
    );
  }

  const bindings: ParsedBinding[] = [];
  if (isRecord(raw.propConfig)) {
    Object.entries(raw.propConfig).forEach(([prop, cfg]) => {
      const b = summarizeBinding(prop, cfg);
      if (b) bindings.push(b);
    });
  }

  // Signature excludes children so parent modifications only trigger when this node itself changes
  const sigObj = {
    type,
    props: raw.props ?? null,
    position: raw.position ?? null,
    propConfig: raw.propConfig ?? null,
  };
  const signature = JSON.stringify(sigObj);

  const rawChildren = Array.isArray(raw.children) ? raw.children : [];
  const children: ParsedNode[] = [];
  rawChildren.forEach((child, idx) => {
    const parsed = parseNode(child, pathKey, idx);
    if (parsed) children.push(parsed);
  });

  return {
    pathKey,
    name,
    type,
    shortType,
    direction,
    justify,
    basis,
    grow,
    labelText,
    viewPath,
    bgColor,
    bindings,
    positionSummary: posParts.length > 0 ? posParts.join(" · ") : undefined,
    coordBox,
    signature,
    children,
  };
}

interface ParsedView {
  width: number;
  height: number;
  root: ParsedNode | null;
  parseError: boolean;
}

function parseViewJson(content: string | null): ParsedView | null {
  if (!content || !content.trim()) return null;
  try {
    const json = JSON.parse(content) as unknown;
    if (!isRecord(json)) return { width: 1280, height: 720, root: null, parseError: false };
    const props = isRecord(json.props) ? json.props : {};
    const defaultSize = isRecord(props.defaultSize) ? props.defaultSize : {};
    const width =
      typeof defaultSize.width === "number" && defaultSize.width > 0
        ? defaultSize.width
        : 1280;
    const height =
      typeof defaultSize.height === "number" && defaultSize.height > 0
        ? defaultSize.height
        : 720;
    const root = parseNode(json.root, "", 0);
    return { width, height, root, parseError: false };
  } catch {
    return { width: 1280, height: 720, root: null, parseError: true };
  }
}

function indexTree(node: ParsedNode | null, out = new Map<string, ParsedNode>()): Map<string, ParsedNode> {
  if (!node) return out;
  out.set(node.pathKey, node);
  node.children.forEach((c) => indexTree(c, out));
  return out;
}

function nodeKindClass(type: string): string {
  const t = type.toLowerCase();
  if (t.includes("container.flex")) return "is-flex";
  if (t.includes("container.coord")) return "is-coord";
  if (t.includes("input.button")) return "is-button";
  if (t.includes("input.")) return "is-input";
  if (t.includes("display.table")) return "is-table";
  if (t.includes("display.view")) return "is-embedded";
  if (t.includes("display.label")) return "is-label";
  return "is-generic";
}

function buildTooltip(node: ParsedNode, status: NodeChangeStatus): string {
  const lines = [
    `${node.pathKey} (${status})`,
    `Type: ${node.type}`,
  ];
  if (node.viewPath) lines.push(`View: ${node.viewPath}`);
  if (node.labelText) lines.push(`Text: ${node.labelText}`);
  if (node.positionSummary) lines.push(`Layout: ${node.positionSummary}`);
  if (node.bindings.length > 0) {
    lines.push(
      `Bindings: ${node.bindings
        .map((b) => `${b.prop} <- ${b.type}${b.target ? ` (${b.target})` : ""}`)
        .join("; ")}`
    );
  }
  return lines.join("\n");
}

const WireframeNode: React.FC<{
  node: ParsedNode;
  otherMap: Map<string, ParsedNode>;
  side: "before" | "after";
  parentIsCoord?: boolean;
  depth?: number;
}> = ({ node, otherMap, side, parentIsCoord = false, depth = 0 }) => {
  const peer = otherMap.get(node.pathKey);
  let status: NodeChangeStatus = "unchanged";
  if (!peer) {
    status = side === "after" ? "added" : "removed";
  } else if (peer.signature !== node.signature) {
    status = "modified";
  }

  const isContainer = node.type.includes("container.");
  const isCoordContainer = node.type.includes("container.coord");
  const isTable = node.type.toLowerCase().includes("table");
  const flexDir = node.direction === "row" ? "row" : "column";
  const statusClass =
    status === "unchanged" ? "" : `is-diff-${status}`;

  const inlineStyle: React.CSSProperties = {};
  if (parentIsCoord && node.coordBox) {
    inlineStyle.position = "absolute";
    if (node.coordBox.x !== undefined) inlineStyle.left = `${Math.max(0, Math.min(92, node.coordBox.x / 10))}%`;
    if (node.coordBox.y !== undefined) inlineStyle.top = `${Math.max(0, Math.min(92, node.coordBox.y / 6))}%`;
    if (node.coordBox.width !== undefined) inlineStyle.width = `${Math.max(10, Math.min(100, node.coordBox.width / 10))}%`;
    if (node.coordBox.height !== undefined) inlineStyle.height = `${Math.max(12, Math.min(100, node.coordBox.height / 6))}%`;
  } else if (node.basis) {
    inlineStyle.flexBasis = node.basis;
  }
  if (node.grow !== undefined) {
    inlineStyle.flexGrow = node.grow;
  }
  if (depth === 0 && node.bgColor) {
    inlineStyle.borderColor = "var(--igs-border)";
  }

  const statusLabel =
    status === "added"
      ? "Added"
      : status === "removed"
      ? "Removed"
      : status === "modified"
      ? "Modified"
      : null;

  return (
    <div
      className={`igs-vdiff-node ${nodeKindClass(node.type)} ${statusClass} ${depth === 0 ? "is-root" : ""}`}
      style={inlineStyle}
      title={buildTooltip(node, status)}
    >
      <div className="igs-vdiff-node-head">
        <span className="igs-vdiff-node-name igs-truncate">{node.name}</span>
        <span className="igs-vdiff-node-type igs-mono">{node.shortType}</span>
        {node.bindings.length > 0 && (
          <span className="igs-vdiff-binding-chip" title={node.bindings.map((b) => `${b.prop}: ${b.type}`).join(", ")}>
            {node.bindings.map((b) => b.type).join(", ")}
          </span>
        )}
        {statusLabel && (
          <span className={`igs-vdiff-node-status ${statusClass}`}>{statusLabel}</span>
        )}
      </div>

      {(node.labelText || node.viewPath) && !isContainer && (
        <div className="igs-vdiff-node-meta igs-truncate">
          {node.labelText ? `"${node.labelText}"` : node.viewPath}
        </div>
      )}

      {isTable && (
        <div className="igs-vdiff-table-skel" aria-hidden="true">
          <span />
          <span />
          <span />
        </div>
      )}

      {isContainer && node.children.length > 0 && (
        <div
          className={`igs-vdiff-children ${isCoordContainer ? "is-coord" : `is-${flexDir}`}`}
          style={
            !isCoordContainer && node.justify
              ? { justifyContent: node.justify }
              : undefined
          }
        >
          {node.children.map((child) => (
            <WireframeNode
              key={child.pathKey}
              node={child}
              otherMap={otherMap}
              side={side}
              parentIsCoord={isCoordContainer}
              depth={depth + 1}
            />
          ))}
        </div>
      )}

      {isContainer && node.children.length === 0 && (
        <div className="igs-vdiff-node-empty">Empty container</div>
      )}
    </div>
  );
};

const StructuralFallback: React.FC<{
  diff: DiffResponse;
  repoId?: string;
  worktreePath?: string;
  onRefresh?: () => void;
  onToast?: PerspectiveVisualDiffProps["onToast"];
}> = ({ diff, repoId, worktreePath, onRefresh, onToast }) => {
  const [copied, setCopied] = useState(false);

  const beforeView = useMemo(() => parseViewJson(diff.oldContent), [diff.oldContent]);
  const afterView = useMemo(() => parseViewJson(diff.newContent), [diff.newContent]);

  const beforeMap = useMemo(() => indexTree(beforeView?.root ?? null), [beforeView]);
  const afterMap = useMemo(() => indexTree(afterView?.root ?? null), [afterView]);

  const viewPath = useMemo(() => extractViewPath(diff.path), [diff.path]);
  const captureCmd = `node tools/git-studio-preview.mjs --repo "${repoId || "<repoId>"}" --worktree "${worktreePath || "<worktreePath>"}" --view "${viewPath}"`;

  useEffect(() => {
    if (!copied) return;
    const t = window.setTimeout(() => setCopied(false), 1600);
    return () => window.clearTimeout(t);
  }, [copied]);

  const handleCopyCmd = () => {
    copyToClipboard(captureCmd).then((ok) => {
      setCopied(ok);
      onToast?.(
        ok ? "info" : "error",
        ok ? "Preview command copied" : "Copy failed",
        ok ? captureCmd : undefined
      );
    });
  };

  const renderFrame = (
    label: string,
    side: "before" | "after",
    view: ParsedView | null,
    otherMap: Map<string, ParsedNode>
  ) => (
    <div className="igs-vdiff-card">
      <div className="igs-vdiff-card-head">
        <span className="igs-vdiff-card-title">{label}</span>
        {view && !view.parseError && (
          <span className="igs-vdiff-card-dim igs-mono">
            {view.width} × {view.height}
          </span>
        )}
      </div>
      <div className="igs-vdiff-wireframe-wrap">
        {!view ? (
          <div className="igs-vdiff-placeholder">
            <IconImage size={20} />
            <span>
              {side === "before"
                ? "New view — no previous layout"
                : "View deleted in this revision"}
            </span>
          </div>
        ) : view.parseError || !view.root ? (
          <div className="igs-vdiff-placeholder">
            <IconAlert size={18} />
            <span>Could not parse Perspective view.json</span>
          </div>
        ) : (
          <WireframeNode
            node={view.root}
            otherMap={otherMap}
            side={side}
          />
        )}
      </div>
    </div>
  );

  return (
    <div className="igs-vdiff">
      <div className="igs-vdiff-toolbar">
        <div className="igs-vdiff-toolbar-group">
          <span className="igs-vdiff-fallback-badge">
            <IconEye size={13} />
            Structural layout
          </span>
          <span className="igs-vdiff-legend">
            <span className="igs-vdiff-legend-item">
              <span className="igs-vdiff-swatch is-added" /> Added
            </span>
            <span className="igs-vdiff-legend-item">
              <span className="igs-vdiff-swatch is-modified" /> Modified
            </span>
            <span className="igs-vdiff-legend-item">
              <span className="igs-vdiff-swatch is-removed" /> Removed
            </span>
          </span>
        </div>
        {onRefresh && (
          <button
            type="button"
            className="igs-btn igs-btn-ghost igs-btn-sm"
            onClick={onRefresh}
            title="Check for uploaded visual captures"
          >
            <IconRefresh size={12} /> Refresh
          </button>
        )}
      </div>

      <div className="igs-vdiff-stage">
        <div className="igs-vdiff-grid">
          {renderFrame("Before", "before", beforeView, afterMap)}
          {renderFrame("After", "after", afterView, beforeMap)}
        </div>
      </div>

      <div className="igs-vdiff-fallback-bar">
        <span className="igs-vdiff-fallback-msg">
          Structural layout preview — run headless Chromium capture for pixel-accurate Ignition rendering
        </span>
        <button
          type="button"
          className="igs-btn igs-btn-sm"
          onClick={handleCopyCmd}
          title={captureCmd}
        >
          {copied ? <IconCheck size={12} /> : <IconCopy size={12} />}
          {copied ? "Copied" : "Copy command"}
        </button>
      </div>
    </div>
  );
};

/* ---------------------------------------------------------------- */
/* Before/After Curtain Slider                                       */
/* ---------------------------------------------------------------- */

const CurtainSlider: React.FC<{
  beforeUrl: string | null;
  afterUrl: string | null;
  beforeAlt: string;
  afterAlt: string;
}> = ({ beforeUrl, afterUrl, beforeAlt, afterAlt }) => {
  const [pct, setPct] = useState(50);
  const frameRef = useRef<HTMLDivElement | null>(null);
  const draggingRef = useRef(false);

  const updateFromClientX = useCallback((clientX: number) => {
    const el = frameRef.current;
    if (!el) return;
    const rect = el.getBoundingClientRect();
    if (rect.width <= 0) return;
    const next = Math.max(0, Math.min(100, ((clientX - rect.left) / rect.width) * 100));
    setPct(Math.round(next * 10) / 10);
  }, []);

  const onPointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    draggingRef.current = true;
    try {
      e.currentTarget.setPointerCapture(e.pointerId);
    } catch {
      // ignore if capture unsupported
    }
    updateFromClientX(e.clientX);
  };

  const onPointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!draggingRef.current) return;
    updateFromClientX(e.clientX);
  };

  const endDrag = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!draggingRef.current) return;
    draggingRef.current = false;
    try {
      e.currentTarget.releasePointerCapture(e.pointerId);
    } catch {
      // ignore
    }
  };

  if (!beforeUrl || !afterUrl) {
    return (
      <div className="igs-vdiff-card">
        <div className="igs-vdiff-card-head">
          <span className="igs-vdiff-card-title">Slider</span>
        </div>
        <div className="igs-vdiff-placeholder">
          <IconImage size={20} />
          <span>Both before and after captures are required for curtain comparison.</span>
        </div>
      </div>
    );
  }

  return (
    <div className="igs-vdiff-card">
      <div className="igs-vdiff-card-head">
        <span className="igs-vdiff-card-title">Before</span>
        <span className="igs-vdiff-card-title">After</span>
      </div>
      <div
        ref={frameRef}
        className="igs-vdiff-slider-frame"
        onPointerDown={onPointerDown}
        onPointerMove={onPointerMove}
        onPointerUp={endDrag}
        onPointerCancel={endDrag}
      >
        <img
          src={afterUrl}
          alt={afterAlt}
          className="igs-vdiff-slider-img is-base"
          draggable={false}
        />
        <div
          className="igs-vdiff-slider-overlay"
          style={{ clipPath: `inset(0 ${100 - pct}% 0 0)` }}
        >
          <img
            src={beforeUrl}
            alt={beforeAlt}
            className="igs-vdiff-slider-img"
            draggable={false}
          />
        </div>
        <div
          className="igs-vdiff-slider-divider"
          style={{ left: `${pct}%` }}
          aria-hidden="true"
        >
          <span className="igs-vdiff-slider-handle">
            <IconSliders size={14} />
          </span>
        </div>
      </div>
      <div className="igs-vdiff-slider-control">
        <span className="igs-vdiff-slider-end">Before</span>
        <input
          type="range"
          min={0}
          max={100}
          step={1}
          value={Math.round(pct)}
          onChange={(e) => setPct(Number(e.target.value))}
          aria-label="Before and after split position"
          className="igs-vdiff-range"
        />
        <span className="igs-vdiff-slider-end">After</span>
      </div>
    </div>
  );
};

/* ---------------------------------------------------------------- */
/* Main Component                                                    */
/* ---------------------------------------------------------------- */

export const PerspectiveVisualDiff: React.FC<PerspectiveVisualDiffProps> = ({
  diff,
  captures,
  loading = false,
  repoId,
  worktreePath,
  currentHeadSha,
  onRefresh,
  onToast,
}) => {
  const viewports = useMemo(() => {
    const seen = new Set<string>();
    const list: string[] = [];
    captures.forEach((c) => {
      const vp = c.viewport || "desktop";
      if (!seen.has(vp)) {
        seen.add(vp);
        list.push(vp);
      }
    });
    return list;
  }, [captures]);

  const [selectedViewport, setSelectedViewport] = useState<string>(viewports[0] || "desktop");
  const [compareMode, setCompareMode] = useState<VisualCompareMode>("side-by-side");
  const [showErrors, setShowErrors] = useState(false);

  useEffect(() => {
    if (viewports.length > 0 && !viewports.includes(selectedViewport)) {
      setSelectedViewport(viewports[0]);
    }
  }, [viewports, selectedViewport]);

  const activeCapture = useMemo(() => {
    if (captures.length === 0) return null;
    return captures.find((c) => (c.viewport || "desktop") === selectedViewport) || captures[0];
  }, [captures, selectedViewport]);

  useEffect(() => {
    setShowErrors(false);
  }, [activeCapture?.id]);

  if (loading && captures.length === 0) {
    return (
      <div className="igs-empty-pane">
        <IconRefresh size={18} className="igs-spin" />
        <span>Loading visual previews…</span>
      </div>
    );
  }

  if (!activeCapture) {
    return (
      <StructuralFallback
        diff={diff}
        repoId={repoId}
        worktreePath={worktreePath}
        onRefresh={onRefresh}
        onToast={onToast}
      />
    );
  }

  const beforeUrl = resolveImageUrl(activeCapture, "before", repoId, worktreePath);
  const afterUrl = resolveImageUrl(activeCapture, "after", repoId, worktreePath);
  const diffUrl = resolveImageUrl(activeCapture, "diff", repoId, worktreePath);

  const isStale =
    activeCapture.stale ||
    (!!currentHeadSha && !!activeCapture.headSha && currentHeadSha !== activeCapture.headSha);

  const metrics: VisualPreviewMetrics | null =
    activeCapture.afterMetrics ?? activeCapture.beforeMetrics ?? null;

  const consoleErrors = metrics?.consoleErrors ?? 0;
  const qualityWarnings = metrics?.qualityWarnings ?? 0;
  const overflowPx = metrics?.horizontalOverflowPx ?? 0;
  const diffPct = metrics?.pixelDiffPercent ?? 0;
  const renderTimeMs = metrics?.renderTimeMs ?? 0;
  const hasErrorSamples =
    consoleErrors > 0 && activeCapture.consoleErrorSamples.length > 0;

  return (
    <div className="igs-vdiff">
      <div className="igs-vdiff-toolbar">
        <div className="igs-vdiff-toolbar-group">
          <div className="igs-segmented" role="group" aria-label="Viewport">
            {viewports.map((vp) => (
              <button
                key={vp}
                type="button"
                className={`igs-segmented-btn ${activeCapture.viewport === vp ? "is-active" : ""}`}
                onClick={() => setSelectedViewport(vp)}
                aria-pressed={activeCapture.viewport === vp}
              >
                {viewportIcon(vp)}
                {displayLabel(vp)}
              </button>
            ))}
          </div>

          <div className="igs-segmented" role="group" aria-label="Visual comparison mode">
            <button
              type="button"
              className={`igs-segmented-btn ${compareMode === "side-by-side" ? "is-active" : ""}`}
              onClick={() => setCompareMode("side-by-side")}
              aria-pressed={compareMode === "side-by-side"}
            >
              <IconColumns size={13} />
              Side by side
            </button>
            <button
              type="button"
              className={`igs-segmented-btn ${compareMode === "slider" ? "is-active" : ""}`}
              onClick={() => setCompareMode("slider")}
              aria-pressed={compareMode === "slider"}
            >
              <IconSliders size={13} />
              Slider
            </button>
            <button
              type="button"
              className={`igs-segmented-btn ${compareMode === "diff" ? "is-active" : ""}`}
              onClick={() => setCompareMode("diff")}
              aria-pressed={compareMode === "diff"}
            >
              <IconEye size={13} />
              Pixel diff
            </button>
          </div>
        </div>

        <div className="igs-vdiff-toolbar-group">
          {loading && <IconRefresh size={12} className="igs-spin" />}
          {onRefresh && (
            <button
              type="button"
              className="igs-btn igs-btn-ghost igs-btn-sm"
              onClick={onRefresh}
              title="Refresh visual previews"
            >
              <IconRefresh size={12} /> Refresh
            </button>
          )}
        </div>
      </div>

      {isStale && (
        <div className="igs-vdiff-stale" role="status">
          <IconAlert size={13} />
          <span>
            Captured on an older commit ({shortSha(activeCapture.headSha)}) — re-run preview to verify current HEAD.
          </span>
        </div>
      )}

      <div className="igs-vdiff-stage">
        {compareMode === "side-by-side" && (
          <div className="igs-vdiff-grid">
            <div className="igs-vdiff-card">
              <div className="igs-vdiff-card-head">
                <span className="igs-vdiff-card-title">Before</span>
                {activeCapture.beforeMetrics && (
                  <span className="igs-vdiff-card-dim igs-mono">
                    {activeCapture.beforeMetrics.width} × {activeCapture.beforeMetrics.height}
                  </span>
                )}
              </div>
              <div className="igs-vdiff-img-frame">
                {beforeUrl ? (
                  <img
                    src={beforeUrl}
                    alt={`${activeCapture.viewPath} before (${activeCapture.viewport})`}
                    className="igs-vdiff-img"
                  />
                ) : (
                  <div className="igs-vdiff-placeholder">
                    <IconImage size={20} />
                    <span>New view — no baseline capture</span>
                  </div>
                )}
              </div>
            </div>

            <div className="igs-vdiff-card">
              <div className="igs-vdiff-card-head">
                <span className="igs-vdiff-card-title">After</span>
                {activeCapture.afterMetrics && (
                  <span className="igs-vdiff-card-dim igs-mono">
                    {activeCapture.afterMetrics.width} × {activeCapture.afterMetrics.height}
                  </span>
                )}
              </div>
              <div className="igs-vdiff-img-frame">
                {afterUrl ? (
                  <img
                    src={afterUrl}
                    alt={`${activeCapture.viewPath} after (${activeCapture.viewport})`}
                    className="igs-vdiff-img"
                  />
                ) : (
                  <div className="igs-vdiff-placeholder">
                    <IconImage size={20} />
                    <span>No after capture available</span>
                  </div>
                )}
              </div>
            </div>
          </div>
        )}

        {compareMode === "slider" && (
          <CurtainSlider
            beforeUrl={beforeUrl}
            afterUrl={afterUrl}
            beforeAlt={`${activeCapture.viewPath} before (${activeCapture.viewport})`}
            afterAlt={`${activeCapture.viewPath} after (${activeCapture.viewport})`}
          />
        )}

        {compareMode === "diff" && (
          <div className="igs-vdiff-card">
            <div className="igs-vdiff-card-head">
              <span className="igs-vdiff-card-title">Pixel diff</span>
              <span className="igs-vdiff-legend-item">
                <span className="igs-vdiff-swatch is-diff-pixel" />
                Changed pixels
              </span>
            </div>
            <div className="igs-vdiff-img-frame">
              {diffUrl ? (
                <img
                  src={diffUrl}
                  alt={`${activeCapture.viewPath} pixel diff (${activeCapture.viewport})`}
                  className="igs-vdiff-img"
                />
              ) : (
                <div className="igs-vdiff-placeholder">
                  <IconImage size={20} />
                  <span>No pixel diff image available for this capture.</span>
                </div>
              )}
            </div>
          </div>
        )}
      </div>

      <div className="igs-vdiff-qa">
        <div className="igs-vdiff-qa-row">
          {metrics && (
            <>
              <span className="igs-vdiff-metric">
                <span className="igs-mono">{formatPct(diffPct)}</span> changed
              </span>
              <span className={`igs-vdiff-metric ${overflowPx > 0 ? "is-warn" : "is-ok"}`}>
                <span className="igs-mono">{formatPx(overflowPx)}</span> overflow
              </span>
              {hasErrorSamples ? (
                <button
                  type="button"
                  className={`igs-vdiff-metric is-btn is-error`}
                  onClick={() => setShowErrors((v) => !v)}
                  aria-expanded={showErrors}
                >
                  {showErrors ? <IconChevronDown size={11} /> : <IconChevronRight size={11} />}
                  <span className="igs-mono">{consoleErrors}</span>{" "}
                  {consoleErrors === 1 ? "console error" : "console errors"}
                </button>
              ) : (
                <span className={`igs-vdiff-metric ${consoleErrors > 0 ? "is-error" : "is-ok"}`}>
                  <span className="igs-mono">{consoleErrors}</span>{" "}
                  {consoleErrors === 1 ? "console error" : "console errors"}
                </span>
              )}
              <span className={`igs-vdiff-metric ${qualityWarnings > 0 ? "is-warn" : "is-ok"}`}>
                <span className="igs-mono">{qualityWarnings}</span>{" "}
                {qualityWarnings === 1 ? "quality warning" : "quality warnings"}
              </span>
              <span className="igs-vdiff-metric igs-dim">
                <span className="igs-mono">{Math.round(renderTimeMs)} ms</span>
              </span>
            </>
          )}
          <span className="igs-vdiff-qa-meta">
            <span>{activeCapture.renderer}</span>
            <span>·</span>
            <span>
              {activeCapture.capturedBy} · {formatRelativeTime(activeCapture.capturedEpochSeconds)}
            </span>
          </span>
        </div>

        {activeCapture.note && (
          <div className="igs-vdiff-note">{activeCapture.note}</div>
        )}

        {showErrors && hasErrorSamples && (
          <ul className="igs-vdiff-errors igs-mono">
            {activeCapture.consoleErrorSamples.map((sample, i) => (
              <li key={i}>{sample}</li>
            ))}
          </ul>
        )}
      </div>
    </div>
  );
};
