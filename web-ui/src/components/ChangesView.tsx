import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { gitApi } from "../api/gitApi";
import { DiffResponse, FileChange, StatusResponse } from "../types/git";
import { scopeLabel } from "../utils/format";
import { DiffViewer } from "./DiffViewer";
import {
  IconAlert,
  IconArrowLeft,
  IconCheck,
  IconChevronDown,
  IconChevronRight,
  IconFolder,
  IconMinus,
  IconPlus,
  IconRefresh,
  IconShield,
  IconStash,
  IconUndo,
  IconUsers,
} from "./Icons";
import {
  ActionRunner,
  ConfirmRequest,
  FileGroup,
  StatusChar,
  errMsg,
  fileDir,
  fileName,
  groupFilesByResource,
} from "./shared";

const GROUP_MODE_KEY = "igs-changes-grouping";

function readGrouping(): boolean {
  try {
    return window.localStorage.getItem(GROUP_MODE_KEY) !== "flat";
  } catch {
    return true;
  }
}

interface ChangesViewProps {
  repoId: string;
  status: StatusResponse | null;
  statusLoading: boolean;
  hideMetadata: boolean;
  onToggleHideMetadata: (v: boolean) => void;
  refreshToken: number;
  busy: boolean;
  onAction: ActionRunner;
  onConfirm: (req: ConfirmRequest) => void;
  onBack: () => void;
}

type SectionKind = "staged" | "unstaged";

interface Selection {
  path: string;
  staged: boolean;
}

export const ChangesView: React.FC<ChangesViewProps> = ({
  repoId,
  status,
  statusLoading,
  hideMetadata,
  onToggleHideMetadata,
  refreshToken,
  busy,
  onAction,
  onConfirm,
  onBack,
}) => {
  const [subject, setSubject] = useState("");
  const [body, setBody] = useState("");
  const [amend, setAmend] = useState(false);
  const [grouped, setGrouped] = useState<boolean>(readGrouping);
  const [collapsedSections, setCollapsedSections] = useState<Record<string, boolean>>({});
  const [collapsedGroups, setCollapsedGroups] = useState<Set<string>>(new Set());
  const [selection, setSelection] = useState<Selection | null>(null);

  const [diff, setDiff] = useState<DiffResponse | null>(null);
  const [diffLoading, setDiffLoading] = useState(false);
  const [diffError, setDiffError] = useState<string | null>(null);

  const subjectRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    try {
      window.localStorage.setItem(GROUP_MODE_KEY, grouped ? "resource" : "flat");
    } catch {
      // ignore
    }
  }, [grouped]);

  /* ---------- files ---------- */
  const files = useMemo(() => {
    const all = status?.files || [];
    return hideMetadata ? all.filter((f) => !f.metadataOnly) : all;
  }, [status, hideMetadata]);
  const staged = useMemo(() => files.filter((f) => f.staged), [files]);
  const unstaged = useMemo(() => files.filter((f) => !f.staged), [files]);
  const hiddenCount =
    status?.hiddenMetadataCount ?? (status ? status.files.filter((f) => f.metadataOnly).length : 0);

  // Keep the selection valid; auto-select the first change when nothing is selected.
  useEffect(() => {
    if (!status) return;
    const exists =
      selection && files.some((f) => f.path === selection.path && f.staged === selection.staged);
    if (exists) return;
    if (selection) {
      const other = files.find((f) => f.path === selection.path);
      if (other) {
        setSelection({ path: other.path, staged: other.staged });
        return;
      }
    }
    const first = unstaged[0] || staged[0];
    setSelection(first ? { path: first.path, staged: first.staged } : null);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [status, files]);

  /* ---------- diff ---------- */
  const loadDiff = useCallback(() => {
    if (!selection) {
      setDiff(null);
      setDiffError(null);
      return () => undefined;
    }
    let cancelled = false;
    setDiffLoading(true);
    setDiffError(null);
    gitApi
      .getDiff({ repoId, path: selection.path, staged: selection.staged })
      .then((d) => {
        if (!cancelled) setDiff(d);
      })
      .catch((e) => {
        if (!cancelled) {
          setDiff(null);
          setDiffError(errMsg(e));
        }
      })
      .finally(() => {
        if (!cancelled) setDiffLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [repoId, selection]);

  useEffect(() => loadDiff(), [loadDiff, refreshToken]);

  /* ---------- actions ---------- */
  const stagePaths = (paths: string[]) =>
    paths.length > 0 &&
    onAction(`Stage ${paths.length} file${paths.length === 1 ? "" : "s"}`, (force) =>
      gitApi.stage(repoId, paths, force)
    );

  const unstagePaths = (paths: string[]) =>
    paths.length > 0 &&
    onAction(`Unstage ${paths.length} file${paths.length === 1 ? "" : "s"}`, () =>
      gitApi.unstage(repoId, paths)
    );

  const discardPaths = (list: FileChange[]) => {
    if (list.length === 0) return;
    const untracked = list.filter((f) => f.status === "UNTRACKED").length;
    onConfirm({
      title: "Discard Changes",
      message: (
        <>
          Permanently discard working-tree changes to{" "}
          <strong>
            {list.length === 1 ? fileName(list[0].path) : `${list.length} files`}
          </strong>
          ?{" "}
          {untracked > 0 && (
            <>
              {untracked} untracked file{untracked === 1 ? " will" : "s will"} be deleted.{" "}
            </>
          )}
          The live Gateway resource will be restored and a rescan triggered. This cannot be undone.
        </>
      ),
      confirmLabel: "Discard",
      tone: "danger",
      onConfirm: () => {
        const paths = list.map((f) => f.path);
        onAction(`Discard ${paths.length} file${paths.length === 1 ? "" : "s"}`, (force) =>
          gitApi.discard(repoId, paths, force)
        );
      },
    });
  };

  const fullMessage = subject.trim() + (body.trim() ? `\n\n${body.trim()}` : "");
  const canCommit = !busy && (amend || (subject.trim().length > 0 && staged.length > 0));

  const doCommit = () => {
    if (!canCommit) return;
    const msg = fullMessage;
    onAction(amend ? "Amend commit" : "Commit", (force) => gitApi.commit(repoId, msg, amend, force), {
      successTitle: amend ? "Commit amended" : "Committed",
      onSuccess: () => {
        setSubject("");
        setBody("");
        setAmend(false);
      },
    });
  };

  const doStash = () => {
    const msg = subject.trim() || `WIP on ${status?.branch || "HEAD"}`;
    onAction("Stash changes", (force) => gitApi.stashPush(repoId, msg, true, force), {
      successTitle: "Changes stashed",
    });
  };

  const onMessageKey = (e: React.KeyboardEvent) => {
    if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) {
      e.preventDefault();
      doCommit();
    }
  };

  /* ---------- rendering helpers ---------- */
  const toggleGroup = (id: string) =>
    setCollapsedGroups((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });

  const toggleSection = (id: string) =>
    setCollapsedSections((prev) => ({ ...prev, [id]: !prev[id] }));

  const fileActions = (f: FileChange, kind: SectionKind) => (
    <span className="igs-row-actions" onClick={(e) => e.stopPropagation()}>
      {kind === "unstaged" ? (
        <>
          <button
            type="button"
            className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-xs"
            title="Discard changes"
            aria-label={`Discard ${f.path}`}
            disabled={busy}
            onClick={() => discardPaths([f])}
          >
            <IconUndo size={12} />
          </button>
          <button
            type="button"
            className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-xs"
            title="Stage file"
            aria-label={`Stage ${f.path}`}
            disabled={busy}
            onClick={() => stagePaths([f.path])}
          >
            <IconPlus size={12} />
          </button>
        </>
      ) : (
        <button
          type="button"
          className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-xs"
          title="Unstage file"
          aria-label={`Unstage ${f.path}`}
          disabled={busy}
          onClick={() => unstagePaths([f.path])}
        >
          <IconMinus size={12} />
        </button>
      )}
    </span>
  );

  const renderFileRow = (f: FileChange, kind: SectionKind, indent: boolean) => {
    const selected = selection?.path === f.path && selection.staged === f.staged;
    return (
      <div
        key={`${kind}:${f.path}`}
        className={`igs-file-row ${selected ? "is-selected" : ""}`}
        style={indent ? undefined : { paddingLeft: 12 }}
        onClick={() => setSelection({ path: f.path, staged: f.staged })}
        title={f.oldPath ? `${f.oldPath} → ${f.path}` : f.path}
      >
        <span className="igs-file-path igs-mono">
          {f.sensitive && (
            <span style={{ color: "var(--igs-danger)", marginRight: 4 }} title={f.sensitiveReason || "Sensitive file"}>
              <IconShield size={11} />
            </span>
          )}
          {fileName(f.path)}
          <span style={{ color: "var(--igs-text-dim)", marginLeft: 6 }}>
            {indent ? (f.metadataOnly ? "metadata" : "") : fileDir(f.path)}
          </span>
        </span>
        {fileActions(f, kind)}
        <StatusChar status={f.status} />
      </div>
    );
  };

  const renderGroup = (g: FileGroup, kind: SectionKind) => {
    const id = `${kind}:${g.key}`;
    const collapsed = collapsedGroups.has(id);
    const paths = g.files.map((f) => f.path);
    return (
      <div key={id} className="igs-group">
        <div className="igs-group-header" onClick={() => toggleGroup(id)}>
          <div className="igs-group-title">
            {collapsed ? <IconChevronRight size={12} /> : <IconChevronDown size={12} />}
            <span className="igs-cat-pill">{g.category}</span>
            <span className="igs-group-name" title={g.key}>
              {g.displayName}
            </span>
            <span className="igs-scope-pill">{scopeLabel(g.scope)}</span>
            {g.hasSensitive && (
              <span style={{ color: "var(--igs-danger)" }} title="Contains sensitive files">
                <IconShield size={12} />
              </span>
            )}
            {g.metadataOnly && <span className="igs-scope-pill">meta only</span>}
          </div>
          <div className="igs-group-actions" onClick={(e) => e.stopPropagation()}>
            <span className="igs-row-actions">
              {kind === "unstaged" ? (
                <>
                  <button
                    type="button"
                    className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-xs"
                    title="Discard resource changes"
                    disabled={busy}
                    onClick={() => discardPaths(g.files)}
                  >
                    <IconUndo size={12} />
                  </button>
                  <button
                    type="button"
                    className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-xs"
                    title="Stage resource"
                    disabled={busy}
                    onClick={() => stagePaths(paths)}
                  >
                    <IconPlus size={12} />
                  </button>
                </>
              ) : (
                <button
                  type="button"
                  className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-xs"
                  title="Unstage resource"
                  disabled={busy}
                  onClick={() => unstagePaths(paths)}
                >
                  <IconMinus size={12} />
                </button>
              )}
            </span>
            <span style={{ fontSize: 11, color: "var(--igs-text-dim)", minWidth: 14, textAlign: "right" }}>
              {g.files.length}
            </span>
          </div>
        </div>
        {!collapsed && g.files.map((f) => renderFileRow(f, kind, true))}
      </div>
    );
  };

  const renderSection = (kind: SectionKind, list: FileChange[]) => {
    const collapsed = !!collapsedSections[kind];
    const title = kind === "staged" ? "Staged Changes" : "Changes";
    return (
      <div>
        <div className="igs-section-header">
          <span
            className="igs-section-toggle"
            style={{ display: "inline-flex", alignItems: "center", gap: 5 }}
            onClick={() => toggleSection(kind)}
          >
            {collapsed ? <IconChevronRight size={12} /> : <IconChevronDown size={12} />}
            {title}
            <span className="igs-tab-count">{list.length}</span>
          </span>
          <span style={{ display: "inline-flex", gap: 4 }}>
            {kind === "unstaged" ? (
              <>
                <button
                  type="button"
                  className="igs-btn igs-btn-ghost igs-btn-xs"
                  disabled={busy || list.length === 0}
                  onClick={() => discardPaths(list)}
                  title="Discard all unstaged changes"
                >
                  <IconUndo size={11} /> Discard All
                </button>
                <button
                  type="button"
                  className="igs-btn igs-btn-xs"
                  disabled={busy || list.length === 0}
                  onClick={() => stagePaths(list.map((f) => f.path))}
                >
                  <IconPlus size={11} /> Stage All
                </button>
              </>
            ) : (
              <button
                type="button"
                className="igs-btn igs-btn-xs"
                disabled={busy || list.length === 0}
                onClick={() => unstagePaths(list.map((f) => f.path))}
              >
                <IconMinus size={11} /> Unstage All
              </button>
            )}
          </span>
        </div>
        {!collapsed &&
          (list.length === 0 ? (
            <div style={{ padding: "10px 14px", fontSize: 12, color: "var(--igs-text-dim)" }}>
              {kind === "staged" ? "Nothing staged yet." : "No unstaged changes."}
            </div>
          ) : grouped ? (
            groupFilesByResource(list).map((g) => renderGroup(g, kind))
          ) : (
            list.map((f) => renderFileRow(f, kind, false))
          ))}
      </div>
    );
  };

  /* ---------- render ---------- */
  return (
    <div className="igs-workspace">
      <div className="igs-toolbar igs-view-toolbar">
        <div className="igs-toolbar-group">
          <button type="button" className="igs-btn igs-btn-ghost igs-btn-sm" onClick={onBack} title="Back to commit tree (Alt+1)">
            <IconArrowLeft size={13} /> Commit Tree
          </button>
          <span className="igs-view-toolbar-title">
            Changes
            <span className="igs-toolbar-count">
              {files.length} file{files.length === 1 ? "" : "s"} on <span className="igs-mono">{status?.branch || "HEAD"}</span>
            </span>
          </span>
          {statusLoading && <IconRefresh size={12} className="igs-spin" />}
        </div>
        <div className="igs-toolbar-group">
          <button
            type="button"
            className={`igs-btn igs-btn-ghost igs-btn-sm igs-toggle ${grouped ? "is-on" : ""}`}
            onClick={() => setGrouped(!grouped)}
            aria-pressed={grouped}
            title="Group files by Ignition resource"
          >
            <IconFolder size={12} /> Group by Ignition Resource
          </button>
          <button
            type="button"
            className={`igs-btn igs-btn-ghost igs-btn-sm igs-toggle ${hideMetadata ? "is-on" : ""}`}
            onClick={() => onToggleHideMetadata(!hideMetadata)}
            aria-pressed={hideMetadata}
            title="Hide resource.json / thumbnail.png-only changes"
          >
            Hide metadata-only
            {hideMetadata && hiddenCount > 0 && <span className="igs-count-badge">{hiddenCount}</span>}
          </button>
          <button
            type="button"
            className="igs-btn igs-btn-sm"
            disabled={busy || files.length === 0}
            onClick={doStash}
            title="Stash all changes including untracked (manage stashes in Sync)"
          >
            <IconStash size={12} /> Stash
          </button>
        </div>
      </div>
      <div className="igs-split">
        <div className="igs-pane-changes-left">
          {/* Commit box */}
          <div className="igs-commit-box">
            <input
              ref={subjectRef}
              className="igs-input"
              placeholder={
                amend ? "Amend message (leave empty to keep)" : `Commit subject (on ${status?.branch || "HEAD"})`
              }
              value={subject}
              onChange={(e) => setSubject(e.target.value)}
              onKeyDown={onMessageKey}
              aria-label="Commit subject"
              maxLength={200}
              style={{ fontWeight: 600 }}
            />
            <textarea
              className="igs-textarea"
              rows={3}
              placeholder="Optional extended description…"
              value={body}
              onChange={(e) => setBody(e.target.value)}
              onKeyDown={onMessageKey}
              aria-label="Commit body"
            />
            <div className="igs-commit-footer">
              <label className="igs-checkbox-label">
                <input type="checkbox" checked={amend} onChange={(e) => setAmend(e.target.checked)} />
                Amend last commit
              </label>
              <span style={{ display: "inline-flex", gap: 6 }}>
                <button
                  type="button"
                  className="igs-btn igs-btn-primary igs-btn-sm"
                  disabled={!canCommit}
                  onClick={doCommit}
                  title="Commit staged changes (Ctrl+Enter)"
                >
                  <IconCheck size={12} />
                  {amend ? "Amend" : `Commit${staged.length ? ` (${staged.length})` : ""}`}
                </button>
              </span>
            </div>
            <div style={{ fontSize: 10.5, color: "var(--igs-text-dim)" }}>
              <span className="igs-kbd">Ctrl</span> + <span className="igs-kbd">Enter</span> to commit
            </div>
          </div>

          {/* Banners */}
          {status && status.sensitiveWarnings.length > 0 && (
            <div className="igs-banner igs-banner-danger">
              <span style={{ display: "flex", gap: 8 }}>
                <IconShield size={14} />
                <span>
                  <strong>Sensitive files detected.</strong>{" "}
                  {status.sensitiveWarnings.slice(0, 3).join(" · ")}
                  {status.sensitiveWarnings.length > 3 && ` (+${status.sensitiveWarnings.length - 3} more)`}
                </span>
              </span>
            </div>
          )}
          {status && (status.merging || status.hasConflicts) && (
            <div className="igs-banner igs-banner-warning">
              <span style={{ display: "flex", gap: 8 }}>
                <IconAlert size={14} />
                <span>
                  {status.hasConflicts
                    ? "Merge conflicts present — resolve conflicted files, stage them and commit."
                    : "Merge in progress — commit to conclude the merge."}
                </span>
              </span>
            </div>
          )}
          {status && !status.hasGitignore && (
            <div className="igs-banner igs-banner-warning">
              <span style={{ display: "flex", gap: 8 }}>
                <IconAlert size={14} />
                <span>
                  No <span className="igs-mono">.gitignore</span> found — secrets, <span className="igs-mono">db/</span> and logs
                  may be picked up.
                </span>
              </span>
            </div>
          )}
          {status && status.activeDesignerCount > 0 && (
            <div className="igs-banner igs-banner-warning">
              <span style={{ display: "flex", gap: 8 }}>
                <IconUsers size={14} />
                <span>
                  {status.activeDesignerCount} Designer session{status.activeDesignerCount === 1 ? " is" : "s are"} connected —
                  discards and checkouts will prompt before touching live resources.
                </span>
              </span>
            </div>
          )}

          <div className="igs-scroll">
            {!status ? (
              <div className="igs-empty-pane">
                <IconRefresh size={18} className="igs-spin" />
                <span>Reading working tree…</span>
              </div>
            ) : (
              <>
                {renderSection("staged", staged)}
                {renderSection("unstaged", unstaged)}
                {files.length === 0 && (
                  <div className="igs-empty-pane" style={{ padding: 20 }}>
                    <span style={{ color: "var(--igs-success)" }}>
                      <IconCheck size={20} />
                    </span>
                    <span>Working tree clean.</span>
                  </div>
                )}

              </>
            )}
          </div>
        </div>

        <div className="igs-pane-changes-right">
          <DiffViewer
            diff={diff}
            loading={diffLoading}
            error={diffError}
            emptyMessage={files.length === 0 ? "No changes to show." : "Select a changed file to view its diff."}
            contextLabel={selection ? (selection.staged ? "Staged (Index vs HEAD)" : "Working Tree vs Index") : undefined}
            onRetry={() => loadDiff()}
            onLoadSemanticDiff={
              selection ? () => gitApi.getSemanticDiff({ repoId, path: selection.path, staged: selection.staged }) : undefined
            }
            headerActions={
              selection ? (
                selection.staged ? (
                  <button
                    type="button"
                    className="igs-btn igs-btn-sm"
                    disabled={busy}
                    onClick={() => unstagePaths([selection.path])}
                  >
                    <IconMinus size={12} /> Unstage
                  </button>
                ) : (
                  <button
                    type="button"
                    className="igs-btn igs-btn-sm"
                    disabled={busy}
                    onClick={() => stagePaths([selection.path])}
                  >
                    <IconPlus size={12} /> Stage
                  </button>
                )
              ) : undefined
            }
          />
        </div>
      </div>
    </div>
  );
};
