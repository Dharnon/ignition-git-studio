import React, { useEffect, useMemo, useState } from "react";
import { gitApi } from "../api/gitApi";
import { ConflictFile, ConflictListResponse, ConflictStrategy } from "../types/git";
import { IconAlert, IconArrowLeft, IconCheck, IconClose, IconGitMerge, IconRefresh } from "./Icons";
import { ActionRunner, ConfirmRequest, displayLabel, fileName } from "./shared";

interface ConflictResolverViewProps {
  repoId: string;
  currentBranch: string;
  /** Owned by App so the sidebar banner and this view always agree. */
  conflicts: ConflictListResponse | null;
  loading: boolean;
  busy: boolean;
  onAction: ActionRunner;
  onConfirm: (req: ConfirmRequest) => void;
  onReload: () => void;
  onBack: () => void;
  /** Called after the merge was completed or aborted. */
  onFinished: () => void;
}

interface ResolvedEntry {
  file: ConflictFile;
  strategy: ConflictStrategy;
}

const MARKER_RE = /^(<{7}|={7}|>{7})(\s|$)/m;

function countMarkerBlocks(text: string): number {
  return (text.match(/^<{7}(\s|$)/gm) || []).length;
}

function jsonError(text: string): string | null {
  try {
    JSON.parse(text);
    return null;
  } catch (error) {
    const reason = error instanceof Error ? error.message : "Invalid JSON";
    if (/line \d+/i.test(reason)) return reason;
    const position = reason.match(/position (\d+)/i)?.[1];
    const marker = text.search(MARKER_RE);
    const offset = position ? Number(position) : marker >= 0 ? marker : text.length;
    const line = text.slice(0, offset).split(/\r\n?|\n/).length;
    return 'Line ' + line + ': ' + reason;
  }
}

const STRATEGY_LABEL: Record<ConflictStrategy, string> = {
  OURS: "kept ours",
  THEIRS: "took theirs",
  MANUAL: "manual edit",
};

/** Read-only code pane; lines absent from the other side are tinted so the conflict pops out. */
const CodePane: React.FC<{
  title: string;
  subtitle: string;
  tone: "ours" | "theirs";
  content: string | null;
  other: string | null;
}> = ({ title, subtitle, tone, content, other }) => {
  const lines = useMemo(() => (content ?? "").split("\n"), [content]);
  const otherSet = useMemo(() => new Set((other ?? "").split("\n")), [other]);
  return (
    <section className={`igs-cf-pane is-${tone}`}>
      <header className="igs-cf-pane-head">
        <span className={`igs-cf-side-dot is-${tone}`} />
        <span className="igs-cf-pane-title">{title}</span>
        <span className="igs-cf-pane-sub igs-truncate">{subtitle}</span>
      </header>
      {content === null ? (
        <div className="igs-empty-pane" style={{ padding: 18 }}>
          <span>Deleted on this side.</span>
        </div>
      ) : (
        <pre className="igs-cf-code igs-mono">
          {lines.map((l, i) => (
            <div key={i} className={`igs-cf-code-line ${!otherSet.has(l) ? "is-diff" : ""}`}>
              <span className="igs-cf-ln">{i + 1}</span>
              <span className="igs-cf-text">{l || "\u00a0"}</span>
            </div>
          ))}
        </pre>
      )}
    </section>
  );
};

export const ConflictResolverView: React.FC<ConflictResolverViewProps> = ({
  repoId,
  currentBranch,
  conflicts,
  loading,
  busy,
  onAction,
  onConfirm,
  onReload,
  onBack,
  onFinished,
}) => {
  const [resolved, setResolved] = useState<Record<string, ResolvedEntry>>({});
  const [selected, setSelected] = useState<string | null>(null);
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const [message, setMessage] = useState("");

  const pending = useMemo(() => conflicts?.conflicts ?? [], [conflicts]);
  const merging = !!conflicts?.merging || pending.length > 0;

  // Reset session memory when switching repositories.
  useEffect(() => {
    setResolved({});
    setDrafts({});
    setSelected(null);
    setMessage("");
  }, [repoId]);

  // A path the server reports as conflicting again is no longer "resolved".
  useEffect(() => {
    setResolved((prev) => {
      const next = { ...prev };
      let changed = false;
      pending.forEach((c) => {
        if (next[c.path]) {
          delete next[c.path];
          changed = true;
        }
      });
      return changed ? next : prev;
    });
  }, [pending]);

  const rows = useMemo(() => {
    const out: { file: ConflictFile; done: ResolvedEntry | null }[] = pending.map((f) => ({ file: f, done: null }));
    Object.values(resolved).forEach((r) => {
      if (!pending.some((p) => p.path === r.file.path)) out.push({ file: r.file, done: r });
    });
    return out;
  }, [pending, resolved]);

  // Valid selection, defaulting to the first unresolved file.
  const current = rows.find((r) => r.file.path === selected) || rows.find((r) => !r.done) || rows[0] || null;
  const file = current?.file || null;
  const resolvedSide = current?.done?.strategy;
  const draft = resolvedSide === "OURS" ? file?.oursContent ?? ""
    : resolvedSide === "THEIRS" ? file?.theirsContent ?? ""
    : file ? drafts[file.path] ?? file.mergedContent ?? file.oursContent ?? "" : "";
  const isJson = !!file && !current?.done && /\.json$/i.test(file.path);
  const validationError = useMemo(() => isJson ? jsonError(draft) : null, [isJson, draft]);
  const markersLeft = file ? countMarkerBlocks(draft) : 0;
  const remaining = pending.length;

  const resolve = async (strategy: ConflictStrategy) => {
    if (!file) return;
    const path = file.path;
    const content = strategy === "MANUAL" ? draft : undefined;
    const label =
      strategy === "OURS" ? `Accept ours · ${fileName(path)}` : strategy === "THEIRS" ? `Accept theirs · ${fileName(path)}` : `Save resolution · ${fileName(path)}`;
    await onAction(label, () => gitApi.resolveConflict(repoId, path, strategy, content), {
      successTitle: `${file.resourceDisplayName || fileName(path)} resolved (${STRATEGY_LABEL[strategy]})`,
      onSuccess: () => {
        setResolved((prev) => ({ ...prev, [path]: { file, strategy } }));
        const next = rows.find((r) => !r.done && r.file.path !== path);
        if (next) setSelected(next.file.path);
      },
    });
  };

  const saveManual = () => {
    if (!file || validationError) return;
    if (MARKER_RE.test(draft)) {
      onConfirm({
        title: "Conflict markers still present",
        message: (
          <>
            The resolution for <span>{fileName(file.path)}</span> still contains{" "}
            <span className="igs-mono">&lt;&lt;&lt;&lt;&lt;&lt;&lt;</span> / <span className="igs-mono">&gt;&gt;&gt;&gt;&gt;&gt;&gt;</span>{" "}
            markers. Ignition will fail to load a resource with markers in it. Save anyway?
          </>
        ),
        confirmLabel: "Save with markers",
        tone: "warning",
        onConfirm: () => {
          resolve("MANUAL");
        },
      });
      return;
    }
    resolve("MANUAL");
  };

  const doComplete = () =>
    onAction("Complete merge", (force) => gitApi.completeMerge(repoId, message.trim() || undefined, force), {
      successTitle: `Merge completed on ${currentBranch || "HEAD"}`,
      onSuccess: () => {
        setResolved({});
        setDrafts({});
        onFinished();
      },
    });

  const doAbort = () =>
    onConfirm({
      title: "Abort Merge",
      message: (
        <>
          Abort the merge and restore <span>{currentBranch || "HEAD"}</span> to its state before the merge
          started? Every resolution made so far is discarded and the live Gateway is rescanned.
        </>
      ),
      confirmLabel: "Abort Merge",
      tone: "danger",
      onConfirm: () => {
        onAction("Abort merge", (force) => gitApi.abortMerge(repoId, force), {
          successTitle: "Merge aborted",
          onSuccess: () => {
            setResolved({});
            setDrafts({});
            onFinished();
          },
        });
      },
    });

  /* ---------- empty / loading ---------- */
  if (!conflicts && loading) {
    return (
      <div className="igs-empty-pane">
        <IconRefresh size={20} className="igs-spin" />
        <span>Reading merge state…</span>
      </div>
    );
  }

  if (!merging && rows.length === 0) {
    return (
      <div className="igs-empty-pane">
        <span style={{ color: "var(--igs-success)" }}>
          <IconCheck size={22} />
        </span>
        <span>No merge in progress — nothing to resolve.</span>
        <button type="button" className="igs-btn igs-btn-sm" onClick={onBack}>
          <IconArrowLeft size={12} /> Commit tree
        </button>
      </div>
    );
  }

  return (
    <div className="igs-workspace igs-cf">
      <header className="igs-view-head">
        <div className="igs-view-head-row">
          <button type="button" className="igs-btn igs-btn-ghost igs-btn-sm" onClick={onBack} title="Back to commit tree (Alt+1)">
            <IconArrowLeft size={13} /> Commit tree
          </button>
          <span className={`igs-cf-icon ${remaining > 0 ? "is-open" : "is-done"}`}>
            {remaining > 0 ? <IconAlert size={15} /> : <IconCheck size={15} />}
          </span>
          <h2 className="igs-view-title igs-truncate">Resolve merge conflicts</h2>
          {remaining > 0 ? (
            <span className="igs-pill igs-pill-danger" style={{ height: 21 }}>
              {remaining} conflict{remaining === 1 ? "" : "s"} remaining
            </span>
          ) : (
            <span className="igs-pill igs-pill-success" style={{ height: 21 }}>
              <IconCheck size={11} /> All conflicts resolved
            </span>
          )}
          {loading && <IconRefresh size={12} className="igs-spin" />}
        </div>
        <div className="igs-view-head-row">
          <input
            className="igs-input"
            style={{ flex: 1, minWidth: 0 }}
            placeholder={`Merge commit message (optional) — default: Merge into ${currentBranch || "HEAD"}`}
            value={message}
            onChange={(e) => setMessage(e.target.value)}
            aria-label="Merge commit message"
            maxLength={300}
          />
          <button type="button" className="igs-btn igs-btn-ghost igs-btn-sm" onClick={onReload} disabled={loading} title="Re-read merge state">
            <IconRefresh size={12} /> Refresh
          </button>
          <button type="button" className="igs-btn igs-btn-danger" disabled={busy} onClick={doAbort}>
            <IconClose size={12} /> Abort Merge
          </button>
          <button
            type="button"
            className="igs-btn igs-btn-primary"
            disabled={busy || remaining > 0}
            onClick={doComplete}
            title={remaining > 0 ? "Resolve every conflicting file first" : "Create the merge commit and rescan the Gateway"}
          >
            <IconGitMerge size={13} /> Complete merge
          </button>
        </div>
      </header>

      <div className="igs-split">
        {/* ---------- conflicting files ---------- */}
        <div className="igs-review-list igs-cf-list">
          <div className="igs-review-list-head">
            <span className="igs-cmp-count is-conflict">{remaining} open</span>
            <span className="igs-cmp-count is-new">{rows.length - remaining} resolved</span>
          </div>
          <div className="igs-scroll">
            {rows.map(({ file: f, done }) => (
              <button
                type="button"
                key={f.path}
                className={`igs-cf-item ${current?.file.path === f.path ? "is-selected" : ""} ${done ? "is-done" : ""}`}
                onClick={() => setSelected(f.path)}
                title={f.path}
              >
                <span className={`igs-cf-status ${done ? "is-done" : "is-open"}`} aria-label={done ? "Resolved" : "Conflicting"}>
                  {done ? <IconCheck size={11} /> : <IconAlert size={13} />}
                </span>
                <span style={{ minWidth: 0, flex: 1 }}>
                  <span className="igs-truncate igs-res-name">{f.resourceDisplayName || fileName(f.path)}</span>
                  <span className="igs-truncate igs-res-path">{fileName(f.path)}</span>
                </span>
                <span className="igs-cf-item-meta">
                  <span className="igs-cf-cat">{displayLabel(f.resourceCategory || "File")}</span>
                  {done ? (
                    <span className="igs-cf-blocks is-done">{STRATEGY_LABEL[done.strategy]}</span>
                  ) : (
                    <span className="igs-cf-blocks">
                      {f.conflictBlockCount} block{f.conflictBlockCount === 1 ? "" : "s"}
                    </span>
                  )}
                </span>
              </button>
            ))}
          </div>
        </div>

        {/* ---------- resolution area ---------- */}
        <div className="igs-review-diff igs-cf-detail">
          {!file ? (
            <div className="igs-empty-pane">
              <span>Select a conflicting file.</span>
            </div>
          ) : (
            <>
              <div className="igs-diff-header">
                <div className="igs-diff-title">
                  <span className="igs-cf-cat">{displayLabel(file.resourceCategory || "File")}</span>
                  <span className="igs-diff-path igs-mono" title={file.path}>
                    {file.path}
                  </span>
                  {current?.done ? (
                    <span className="igs-pill igs-pill-success" style={{ height: 19 }}>
                      <IconCheck size={11} /> resolved · {STRATEGY_LABEL[current.done.strategy]}
                    </span>
                  ) : (
                    <span className="igs-pill igs-pill-danger" style={{ height: 19 }}>
                      {file.conflictBlockCount} conflict block{file.conflictBlockCount === 1 ? "" : "s"}
                    </span>
                  )}
                </div>
              </div>

              <div className="igs-cf-sides">
                <CodePane
                  title="Ours"
                  subtitle={currentBranch || "HEAD"}
                  tone="ours"
                  content={file.oursContent}
                  other={file.theirsContent}
                />
                <CodePane title="Theirs" subtitle="merge source" tone="theirs" content={file.theirsContent} other={file.oursContent} />
              </div>

              <div className="igs-cf-resolution">
                <div className="igs-cf-resolution-head">
                  <span className="igs-cf-pane-title">Resolution</span>
                  {isJson ? (
                    <span
                      className={'igs-pill ' + (validationError ? 'igs-pill-danger' : 'igs-pill-success')}
                      role="status"
                      title={validationError || "JSON syntax is valid"}
                    >
                      {validationError ? <IconAlert size={13} /> : <IconCheck size={13} />}
                      {validationError ? "Invalid JSON" : "Valid JSON"}
                    </span>
                  ) : markersLeft > 0 ? (
                    <span className="igs-pill igs-pill-warning" style={{ height: 19 }}>
                      <IconAlert size={11} /> {markersLeft} marker block{markersLeft === 1 ? "" : "s"} left
                    </span>
                  ) : (
                    <span className="igs-pill igs-pill-success" style={{ height: 19 }}>
                      <IconCheck size={11} /> no markers
                    </span>
                  )}
                  {!current?.done && drafts[file.path] !== undefined && (
                    <button
                      type="button"
                      className="igs-btn igs-btn-ghost igs-btn-xs"
                      onClick={() =>
                        setDrafts((prev) => {
                          const next = { ...prev };
                          delete next[file.path];
                          return next;
                        })
                      }
                    >
                      Reset
                    </button>
                  )}
                  <span className="igs-flex-spacer" />
                  <button type="button" className="igs-btn igs-btn-sm igs-cf-btn-ours" disabled={busy || !!current?.done} onClick={() => resolve("OURS")}>
                    Accept ours
                  </button>
                  <button type="button" className="igs-btn igs-btn-sm igs-cf-btn-theirs" disabled={busy || !!current?.done} onClick={() => resolve("THEIRS")}>
                    Accept theirs
                  </button>
                  <button type="button" className="igs-btn igs-btn-primary igs-btn-sm" disabled={busy || !!current?.done || !!validationError} title={validationError || undefined} onClick={saveManual}>
                    <IconCheck size={12} /> Save manual
                  </button>
                </div>
                {validationError && (
                  <div className="igs-cf-val-error" role="alert">
                    <IconAlert size={12} />
                    <span>{validationError}</span>
                  </div>
                )}
                <textarea
                  className="igs-textarea igs-mono igs-cf-editor"
                  aria-invalid={!!validationError}
                  spellCheck={false}
                  value={draft}
                  readOnly={!!current?.done}
                  onChange={(e) => {
                    const v = e.target.value;
                    setDrafts((prev) => ({ ...prev, [file.path]: v }));
                  }}
                  aria-label={`Resolution for ${file.path}`}
                />
              </div>
            </>
          )}
        </div>
      </div>
    </div>
  );
};
