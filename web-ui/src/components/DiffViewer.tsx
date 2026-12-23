import React, { useEffect, useMemo, useRef, useState } from "react";
import { DiffLine, DiffResponse, InlineSpan, SemanticChange, SemanticDiffResponse, VisualPreviewCapture } from "../types/git";
import { copyToClipboard, parseInlineSpans } from "../utils/format";
import { tokenizeLine } from "../utils/syntaxHighlight";
import { IconCheck, IconArrowRight, IconAlert, IconClose, IconCopy, IconEye, IconFile, IconRefresh } from "./Icons";
import { PerspectiveVisualDiff } from "./PerspectiveVisualDiff";
import { displayLabel, shortenShas } from "./shared";

export type DiffMode = "visual" | "semantic" | "split" | "unified";

const MODE_STORAGE_KEY = "igs-diff-mode";

/** Explicit user choice, or null ("auto": Visual for Perspective views with previews, Semantic for JSON with semantic changes, else Split). */
function readStoredMode(): DiffMode | null {
  try {
    const v = window.localStorage.getItem(MODE_STORAGE_KEY);
    return v === "visual" || v === "unified" || v === "split" || v === "semantic" ? v : null;
  } catch {
    return null;
  }
}

interface DiffViewerProps {
  diff: DiffResponse | null;
  loading?: boolean;
  error?: string | null;
  emptyMessage?: string;
  /** Overrides the label shown next to the path (e.g. "Staged", "Worktree vs Live"). */
  contextLabel?: string;
  /** Extra buttons rendered in the header (e.g. "Import Resource to Live"). */
  headerActions?: React.ReactNode;
  onClose?: () => void;
  onRetry?: () => void;
  /** Pre-computed Ignition semantic diff for this file (takes precedence over the loader). */
  semanticDiff?: SemanticDiffResponse | null;
  /** Loads the Ignition semantic diff for the current file; called once per JSON diff. */
  onLoadSemanticDiff?: () => Promise<SemanticDiffResponse>;
  /** Visual preview captures uploaded for this Perspective view. */
  visualPreviews?: VisualPreviewCapture[];
  /** Whether visual preview metadata is currently loading. */
  visualLoading?: boolean;
  /** Repository id (used for preview image URLs and CLI capture hint). */
  repoId?: string;
  /** Worktree filesystem path (used for preview image URLs and CLI capture hint). */
  worktreePath?: string;
  /** Current HEAD commit SHA of the worktree (used to flag stale captures). */
  currentHeadSha?: string;
  /** Refresh callback for visual preview captures. */
  onRefreshPreviews?: () => void;
  /** Optional toast callback for copy feedback. */
  onToast?: (tone: "success" | "warning" | "error" | "info", title: string, detail?: string) => void;
}

/* ---------------------------------------------------------------- */
/* Ignition semantic diff                                            */
/* ---------------------------------------------------------------- */

const SEM_KINDS: Record<string, { cls: string; label: string }> = {
  ADDED: { cls: "is-added", label: "Added" },
  REMOVED: { cls: "is-removed", label: "Removed" },
  MODIFIED: { cls: "is-modified", label: "Modified" },
  BINDING: { cls: "is-binding", label: "Binding" },
};

const semKindOf = (k: string) => SEM_KINDS[(k || "").toUpperCase()] || { cls: "is-modified", label: displayLabel(k || "Change") };

const SemanticValue: React.FC<{ value: string; tone: "old" | "new" }> = ({ value, tone }) => (
  <code className={`igs-sem-val is-${tone}`} title={value}>
    {value}
  </code>
);

const SemanticRow: React.FC<{ change: SemanticChange }> = ({ change }) => {
  const k = semKindOf(change.kind);
  const crumbs = (change.target || "").split("/").map((c) => c.trim()).filter(Boolean);
  const hasOld = change.oldValue !== null && change.oldValue !== undefined && change.oldValue !== "";
  const hasNew = change.newValue !== null && change.newValue !== undefined && change.newValue !== "";
  return (
    <li className={`igs-sem-row ${k.cls}`}>
      <span className={`igs-sem-kind ${k.cls}`}>{k.label}</span>
      <div className="igs-sem-main">
        <div className="igs-sem-line">
          {crumbs.length > 0 && (
            <span className="igs-sem-crumb" title={change.target}>
              {crumbs.map((c, i) => (
                <React.Fragment key={i}>
                  {i > 0 && <span className="igs-sem-crumb-sep">/</span>}
                  <span className={i === crumbs.length - 1 ? "igs-sem-crumb-leaf" : undefined}>{c}</span>
                </React.Fragment>
              ))}
            </span>
          )}
          {change.property && (
            <code className="igs-sem-prop igs-mono" title={change.property}>
              {change.property}
            </code>
          )}
          {change.summary && <span className="igs-sem-summary">{change.summary}</span>}
        </div>
        {(hasOld || hasNew) && (
          <div className="igs-sem-values igs-mono">
            {hasOld && <SemanticValue value={change.oldValue as string} tone="old" />}
            {hasOld && hasNew && <span className="igs-sem-arrow"><IconArrowRight size={14} /></span>}
            {hasNew && <SemanticValue value={change.newValue as string} tone="new" />}
          </div>
        )}
      </div>
    </li>
  );
};

const SemanticPane: React.FC<{
  semantic: SemanticDiffResponse | null;
  loading: boolean;
  error: string | null;
  onShowText: () => void;
}> = ({ semantic, loading, error, onShowText }) => {
  if (loading && !semantic) {
    return (
      <div className="igs-empty-pane">
        <IconRefresh size={18} className="igs-spin" />
        <span>Analyzing Ignition resource…</span>
      </div>
    );
  }
  if (error || !semantic || !semantic.supported) {
    return (
      <div className="igs-empty-pane">
        <IconFile size={22} />
        <span>{error ? `Semantic diff unavailable: ${error}` : semantic?.headline || "No semantic view for this file type."}</span>
        <button type="button" className="igs-btn igs-btn-sm" onClick={onShowText}>
          Show text diff
        </button>
      </div>
    );
  }
  return (
    <div className="igs-sem">
      <div className="igs-sem-head">
        <span className="igs-sem-type">{displayLabel(semantic.resourceType || "JSON")}</span>
        <span className="igs-sem-headline">{semantic.headline}</span>
        <span className="igs-sem-count">
          {semantic.changes.length} {semantic.changes.length === 1 ? "change" : "changes"}
        </span>
      </div>
      {semantic.changes.length === 0 ? (
        <div className="igs-empty-pane" style={{ padding: 24 }}>
          <span>No structural changes — only formatting or key order differs.</span>
        </div>
      ) : (
        <ul className="igs-sem-list">
          {semantic.changes.map((c, i) => (
            <SemanticRow key={i} change={c} />
          ))}
        </ul>
      )}
    </div>
  );
};

/* ---------------------------------------------------------------- */
/* Line rendering: syntax tokens merged with inline word-level spans */
/* ---------------------------------------------------------------- */

function renderCode(
  text: string,
  language: string,
  spans: InlineSpan[],
  wordClass: string | null
): React.ReactNode {
  if (!text) return "\u00a0";
  const tokens = tokenizeLine(text, language);
  if (tokens.length === 0) return text;

  const out: React.ReactNode[] = [];
  let offset = 0;
  let key = 0;
  for (const tok of tokens) {
    const tStart = offset;
    const tEnd = offset + tok.text.length;
    offset = tEnd;
    const tokClass = tok.kind === "plain" ? "" : `igs-tok-${tok.kind}`;

    if (!wordClass || spans.length === 0) {
      out.push(
        tokClass ? (
          <span key={key++} className={tokClass}>
            {tok.text}
          </span>
        ) : (
          <React.Fragment key={key++}>{tok.text}</React.Fragment>
        )
      );
      continue;
    }

    // Split token at inline span boundaries
    let cursor = tStart;
    for (const span of spans) {
      if (span.end <= cursor || span.start >= tEnd) continue;
      const s = Math.max(span.start, cursor);
      const e = Math.min(span.end, tEnd);
      if (s > cursor) {
        out.push(
          <span key={key++} className={tokClass || undefined}>
            {text.slice(cursor, s)}
          </span>
        );
      }
      out.push(
        <span key={key++} className={`${tokClass} ${wordClass}`.trim()}>
          {text.slice(s, e)}
        </span>
      );
      cursor = e;
    }
    if (cursor < tEnd) {
      out.push(
        <span key={key++} className={tokClass || undefined}>
          {text.slice(cursor, tEnd)}
        </span>
      );
    }
  }
  return out;
}

function markerFor(kind: string): string {
  if (kind === "ADD") return "+";
  if (kind === "DELETE") return "-";
  return " ";
}

function wordClassFor(kind: string): string | null {
  if (kind === "ADD") return "igs-word-add";
  if (kind === "DELETE") return "igs-word-del";
  return null;
}

/* ---------------------------------------------------------------- */
/* Split (side-by-side) pairing                                      */
/* ---------------------------------------------------------------- */

type SplitRow =
  | { type: "banner"; line: DiffLine }
  | { type: "pair"; left: DiffLine | null; right: DiffLine | null };

function buildSplitRows(lines: DiffLine[]): SplitRow[] {
  const rows: SplitRow[] = [];
  let dels: DiffLine[] = [];
  let adds: DiffLine[] = [];

  const flush = () => {
    const n = Math.max(dels.length, adds.length);
    for (let i = 0; i < n; i++) {
      rows.push({ type: "pair", left: dels[i] || null, right: adds[i] || null });
    }
    dels = [];
    adds = [];
  };

  for (const line of lines) {
    if (line.kind === "DELETE") {
      if (adds.length > 0) flush();
      dels.push(line);
    } else if (line.kind === "ADD") {
      adds.push(line);
    } else {
      flush();
      if (line.kind === "HUNK" || line.kind === "HEADER") {
        rows.push({ type: "banner", line });
      } else {
        rows.push({ type: "pair", left: line, right: line });
      }
    }
  }
  flush();
  return rows;
}

/* ---------------------------------------------------------------- */
/* Component                                                         */
/* ---------------------------------------------------------------- */

export const DiffViewer: React.FC<DiffViewerProps> = ({
  diff,
  loading = false,
  error = null,
  emptyMessage = "Select a file to view its diff.",
  contextLabel,
  headerActions,
  onClose,
  onRetry,
  semanticDiff,
  onLoadSemanticDiff,
  visualPreviews,
  visualLoading = false,
  repoId,
  worktreePath,
  currentHeadSha,
  onRefreshPreviews,
  onToast,
}) => {
  const [chosenMode, setChosenMode] = useState<DiffMode | null>(readStoredMode);
  const [copied, setCopied] = useState(false);
  const [loadedSemantic, setLoadedSemantic] = useState<SemanticDiffResponse | null>(null);
  const [semLoading, setSemLoading] = useState(false);
  const [semError, setSemError] = useState<string | null>(null);
  const loaderRef = useRef(onLoadSemanticDiff);
  loaderRef.current = onLoadSemanticDiff;

  const setMode = (m: DiffMode) => {
    setChosenMode(m);
    try {
      window.localStorage.setItem(MODE_STORAGE_KEY, m);
    } catch {
      // ignore storage failures (private mode, sandboxed iframe)
    }
  };

  const isJson = !!diff && !diff.binary && (diff.language || "").toLowerCase() === "json";
  const hasProvidedSemantic = semanticDiff !== undefined && semanticDiff !== null;
  const canSemantic = isJson && (hasProvidedSemantic || !!onLoadSemanticDiff);

  // Load the semantic diff once per JSON file (keyed on the diff object, not the loader identity).
  useEffect(() => {
    setLoadedSemantic(null);
    setSemError(null);
    setSemLoading(false);
    const loader = loaderRef.current;
    if (!diff || !isJson || hasProvidedSemantic || !loader) return;
    let cancelled = false;
    setSemLoading(true);
    loader()
      .then((r) => !cancelled && setLoadedSemantic(r))
      .catch((e) => !cancelled && setSemError(e instanceof Error ? e.message : String(e)))
      .finally(() => !cancelled && setSemLoading(false));
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [diff, isJson, hasProvidedSemantic]);

  const semantic = hasProvidedSemantic ? (semanticDiff as SemanticDiffResponse) : loadedSemantic;
  const isPerspectiveView =
    !!diff &&
    !diff.binary &&
    ((diff.path || "").endsWith("/view.json") ||
      semantic?.resourceType === "PERSPECTIVE_VIEW" ||
      semantic?.resourceType === "Perspective View");
  const hasVisualPreviews = !!visualPreviews && visualPreviews.length > 0;
  const semanticUseful = !!semantic && semantic.supported && semantic.changes.length > 0;
  const autoMode: DiffMode =
    isPerspectiveView && hasVisualPreviews
      ? "visual"
      : semanticUseful
      ? "semantic"
      : "split";
  const requested = chosenMode ?? autoMode;
  const mode: DiffMode =
    requested === "visual" && !isPerspectiveView
      ? semanticUseful
        ? "semantic"
        : "split"
      : requested === "semantic" && !canSemantic
      ? "split"
      : requested;

  useEffect(() => {
    if (!copied) return;
    const t = window.setTimeout(() => setCopied(false), 1400);
    return () => window.clearTimeout(t);
  }, [copied]);

  const parsedSpans = useMemo(() => {
    const map = new Map<DiffLine, InlineSpan[]>();
    if (diff) {
      for (const l of diff.lines) {
        if (l.inlineSpansJson) map.set(l, parseInlineSpans(l.inlineSpansJson));
      }
    }
    return map;
  }, [diff]);

  const splitRows = useMemo(() => (diff ? buildSplitRows(diff.lines) : []), [diff]);

  if (loading && !diff) {
    return (
      <div className="igs-diff-container">
        <div className="igs-empty-pane">
          <IconRefresh size={18} className="igs-spin" />
          <span>Loading diff…</span>
        </div>
      </div>
    );
  }

  if (error) {
    return (
      <div className="igs-diff-container">
        <div className="igs-empty-pane">
          <span style={{ color: "var(--igs-danger)" }}>
            <IconAlert size={20} />
          </span>
          <span style={{ color: "var(--igs-text-muted)" }}>Could not load diff</span>
          <span style={{ fontSize: 11.5 }}>
            {error}
          </span>
          {onRetry && (
            <button type="button" className="igs-btn igs-btn-sm" onClick={onRetry}>
              <IconRefresh size={12} /> Retry
            </button>
          )}
        </div>
      </div>
    );
  }

  if (!diff) {
    return (
      <div className="igs-diff-container">
        <div className="igs-empty-pane">
          <IconFile size={22} />
          <span>{emptyMessage}</span>
        </div>
      </div>
    );
  }

  const lang = diff.language || "text";
  const spansFor = (l: DiffLine) => parsedSpans.get(l) || [];
  const contentLines = diff.lines.filter((l) => l.kind !== "HEADER");
  const noTextChanges = !diff.binary && contentLines.length === 0;

  const handleCopy = () => {
    copyToClipboard(diff.path).then((ok) => setCopied(ok));
  };

  return (
    <div className="igs-diff-container">
      <div className="igs-diff-header">
        <div className="igs-diff-title">
          <IconFile size={13} />
          <span className="igs-diff-path igs-mono" title={diff.path}>
            {diff.path.split("/").slice(-3).join("/")}
          </span>
          <button
            type="button"
            className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm"
            onClick={handleCopy}
            title={copied ? "Copied!" : "Copy path"}
            aria-label="Copy path"
          >
            {copied ? (
              <IconCheck size={14} />
            ) : (
              <IconCopy size={12} />
            )}
          </button>
          <span className="igs-diff-stats">
            <span className="igs-pill igs-pill-success igs-stat-add" style={{ height: 19 }}>
              +{diff.additions}
            </span>
            <span className="igs-pill igs-pill-danger igs-stat-del" style={{ height: 19 }}>
              −{diff.deletions}
            </span>
          </span>
          {lang !== "text" && (
            <span className="igs-scope-pill" title="Syntax language">
              {displayLabel(lang)}
            </span>
          )}
          {loading && <IconRefresh size={12} className="igs-spin" />}
        </div>
        <div style={{ display: "flex", alignItems: "center", gap: 6 }}>
          {headerActions}
          <div className="igs-segmented" role="group" aria-label="Diff layout">
            {isPerspectiveView && (
              <button
                type="button"
                className={`igs-segmented-btn ${mode === "visual" ? "is-active" : ""}`}
                onClick={() => setMode("visual")}
                aria-pressed={mode === "visual"}
                title="Visual Perspective preview diff"
              >
                <IconEye size={12} />
                Visual
                {visualLoading && <IconRefresh size={10} className="igs-spin" />}
              </button>
            )}
            {canSemantic && (
              <button
                type="button"
                className={`igs-segmented-btn igs-sem-toggle ${mode === "semantic" ? "is-active" : ""}`}
                onClick={() => setMode("semantic")}
                aria-pressed={mode === "semantic"}
                title={semantic?.headline || "Ignition-aware structural diff (components, props, bindings)"}
              >
                Semantic
                {semLoading && <IconRefresh size={10} className="igs-spin" />}
              </button>
            )}
            <button
              type="button"
              className={`igs-segmented-btn ${mode === "split" ? "is-active" : ""}`}
              onClick={() => setMode("split")}
              aria-pressed={mode === "split"}
            >
              Split
            </button>
            <button
              type="button"
              className={`igs-segmented-btn ${mode === "unified" ? "is-active" : ""}`}
              onClick={() => setMode("unified")}
              aria-pressed={mode === "unified"}
            >
              Unified
            </button>
          </div>
          {onClose && (
            <button
              type="button"
              className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm"
              onClick={onClose}
              aria-label="Close diff"
              title="Close diff"
            >
              <IconClose size={13} />
            </button>
          )}
        </div>
      </div>

      <div className="igs-diff-banner is-info igs-diff-sides" title={`${diff.oldLabel || "a"} to ${diff.newLabel || "b"}`}>
        <span className="igs-truncate" style={{ color: "var(--igs-danger)" }}>
          − {shortenShas(diff.oldLabel || "a")}
        </span>
        <span style={{ opacity: 0.6, flexShrink: 0 }}><IconArrowRight size={14} /></span>
        <span className="igs-truncate" style={{ color: "var(--igs-success)" }}>
          + {shortenShas(diff.newLabel || "b")}
        </span>
        {contextLabel && (
          <span className="igs-pill igs-pill-accent igs-truncate" style={{ height: 18, marginLeft: "auto", flexShrink: 1, minWidth: 0 }}>
            {contextLabel}
          </span>
        )}
      </div>

      {diff.binary && (
        <div className="igs-diff-banner">
          <IconAlert size={13} />
          <span>Binary file — content diff not shown (e.g. thumbnail.png, images, jars).</span>
        </div>
      )}
      {diff.truncated && (
        <div className="igs-diff-banner">
          <IconAlert size={13} />
          <span>Diff truncated — file is too large to render completely.</span>
        </div>
      )}

      {mode === "visual" && isPerspectiveView ? (
        <div className="igs-diff-body igs-vdiff-body">
          <PerspectiveVisualDiff
            diff={diff}
            captures={visualPreviews || []}
            loading={visualLoading}
            repoId={repoId}
            worktreePath={worktreePath}
            currentHeadSha={currentHeadSha}
            semantic={semantic}
            onRefresh={onRefreshPreviews}
            onToast={onToast}
          />
        </div>
      ) : mode === "semantic" ? (
        <div className="igs-diff-body">
          <SemanticPane semantic={semantic} loading={semLoading} error={semError} onShowText={() => setMode("split")} />
        </div>
      ) : diff.binary ? (
        <div className="igs-empty-pane">
          <IconFile size={22} />
          <span>Binary content changed.</span>
        </div>
      ) : noTextChanges ? (
        <div className="igs-empty-pane">
          <span>No textual changes (mode or metadata only).</span>
        </div>
      ) : (
        <div className="igs-diff-body igs-mono">
          {mode === "unified" ? (
            <table className="igs-diff-table">
              <colgroup>
                <col style={{ width: 46 }} />
                <col style={{ width: 46 }} />
                <col style={{ width: 20 }} />
                <col />
              </colgroup>
              <tbody>
                {diff.lines.map((line, idx) =>
                  line.kind === "HUNK" || line.kind === "HEADER" ? (
                    <tr key={idx} className={`igs-diff-line-${line.kind}`}>
                      <td className="igs-diff-ln" />
                      <td className="igs-diff-ln" />
                      <td colSpan={2}>{line.text}</td>
                    </tr>
                  ) : (
                    <tr key={idx} className={`igs-diff-line-${line.kind}`}>
                      <td className="igs-diff-ln">{line.oldLineNumber ?? ""}</td>
                      <td className="igs-diff-ln">{line.newLineNumber ?? ""}</td>
                      <td className="igs-diff-marker">{markerFor(line.kind)}</td>
                      <td>{renderCode(line.text, lang, spansFor(line), wordClassFor(line.kind))}</td>
                    </tr>
                  )
                )}
              </tbody>
            </table>
          ) : (
            <table className="igs-diff-table">
              <colgroup>
                <col style={{ width: 46 }} />
                <col style={{ width: 20 }} />
                <col />
                <col style={{ width: 1 }} />
                <col style={{ width: 46 }} />
                <col style={{ width: 20 }} />
                <col />
              </colgroup>
              <tbody>
                {splitRows.map((row, idx) => {
                  if (row.type === "banner") {
                    return (
                      <tr key={idx} className={`igs-diff-line-${row.line.kind}`}>
                        <td className="igs-diff-ln" />
                        <td colSpan={6}>{row.line.text}</td>
                      </tr>
                    );
                  }
                  const { left, right } = row;
                  const isContext = left !== null && left === right;
                  const leftKind = isContext ? "CONTEXT" : left ? left.kind : "EMPTY";
                  const rightKind = isContext ? "CONTEXT" : right ? right.kind : "EMPTY";
                  return (
                    <tr key={idx}>
                      {left ? (
                        <>
                          <td className={`igs-diff-ln igs-diff-line-${leftKind}`}>
                            {left.oldLineNumber ?? ""}
                          </td>
                          <td className={`igs-diff-marker igs-diff-line-${leftKind}`}>
                            {isContext ? " " : markerFor(left.kind)}
                          </td>
                          <td className={`igs-diff-line-${leftKind}`}>
                            {renderCode(
                              left.text,
                              lang,
                              spansFor(left),
                              isContext ? null : wordClassFor(left.kind)
                            )}
                          </td>
                        </>
                      ) : (
                        <>
                          <td className="igs-diff-ln igs-diff-empty-cell" />
                          <td className="igs-diff-empty-cell" />
                          <td className="igs-diff-empty-cell" />
                        </>
                      )}
                      <td className="igs-diff-sbs-divider" />
                      {right ? (
                        <>
                          <td className={`igs-diff-ln igs-diff-line-${rightKind}`}>
                            {right.newLineNumber ?? ""}
                          </td>
                          <td className={`igs-diff-marker igs-diff-line-${rightKind}`}>
                            {isContext ? " " : markerFor(right.kind)}
                          </td>
                          <td className={`igs-diff-line-${rightKind}`}>
                            {renderCode(
                              right.text,
                              lang,
                              spansFor(right),
                              isContext ? null : wordClassFor(right.kind)
                            )}
                          </td>
                        </>
                      ) : (
                        <>
                          <td className="igs-diff-ln igs-diff-empty-cell" />
                          <td className="igs-diff-empty-cell" />
                          <td className="igs-diff-empty-cell" />
                        </>
                      )}
                    </tr>
                  );
                })}
              </tbody>
            </table>
          )}
        </div>
      )}
    </div>
  );
};
