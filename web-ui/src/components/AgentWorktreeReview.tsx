import React, { useCallback, useEffect, useMemo, useState } from "react";
import { gitApi } from "../api/gitApi";
import {
  AgentWorktreeInfo,
  AgentWorktreeStatus,
  DiffResponse,
  MergePreviewResult,
  PrLinkInfo,
  ValidationReport,
  VisualPreviewCapture,
  WorktreeResourceInfo,
} from "../types/git";
import { copyToClipboard, formatRelativeTime, scopeLabel, shortSha } from "../utils/format";
import { DiffViewer } from "./DiffViewer";
import {
  IconAlert,
  IconArrowLeft,
  IconCheck,
  IconClose,
  IconCopy,
  IconExternal,
  IconGitBranch,
  IconGitMerge,
  IconImport,
  IconLock,
  IconPullRequest,
  IconRefresh,
  IconTrash,
  IconUnlock,
  IconWorktree,
} from "./Icons";
import {
  AGENT_STATUSES,
  displayLabel,
  ActionRunner,
  AgentBadge,
  ConfirmRequest,
  ModalRequest,
  ToastFn,
  agentNameOf,
  agentTaskOf,
  errMsg,
} from "./shared";

const COMPARISON: Record<string, { label: string; cls: string; hint: string }> = {
  MODIFIED: { label: "Modified", cls: "is-modified", hint: "Differs from the live Gateway resource" },
  ONLY_IN_WORKTREE: { label: "New", cls: "is-new", hint: "Exists only in this worktree" },
  ONLY_IN_LIVE: { label: "Only live", cls: "is-live", hint: "Exists only on the live Gateway" },
  SAME: { label: "Same", cls: "is-same", hint: "Identical to the live Gateway resource" },
};

const comparisonOf = (s: string) => COMPARISON[s] || { label: s, cls: "is-same", hint: s };

interface AgentWorktreeReviewProps {
  repoId: string;
  info: AgentWorktreeInfo;
  currentBranch: string;
  refreshToken: number;
  busy: boolean;
  onAction: ActionRunner;
  onConfirm: (req: ConfirmRequest) => void;
  onOpenModal: (req: ModalRequest) => void;
  onToast: ToastFn;
  onBack: () => void;
  /** Called when the worktree is gone (removed / cleaned up after promote). */
  onRemoved: () => void;
}

export const AgentWorktreeReview: React.FC<AgentWorktreeReviewProps> = ({
  repoId,
  info,
  currentBranch,
  refreshToken,
  busy,
  onAction,
  onConfirm,
  onOpenModal,
  onToast,
  onBack,
  onRemoved,
}) => {
  const wt = info.worktree;
  const meta = info.meta;
  const agent = agentNameOf(info);
  const task = agentTaskOf(info);
  const branchLabel = wt.detached ? `detached @ ${wt.shortSha}` : wt.branch;

  const [resources, setResources] = useState<WorktreeResourceInfo[] | null>(null);
  const [resLoading, setResLoading] = useState(false);
  const [showSame, setShowSame] = useState(false);
  const [selected, setSelected] = useState<string | null>(null);

  const [diff, setDiff] = useState<DiffResponse | null>(null);
  const [diffLoading, setDiffLoading] = useState(false);
  const [diffError, setDiffError] = useState<string | null>(null);

  const [visualPreviews, setVisualPreviews] = useState<VisualPreviewCapture[]>([]);
  const [visualLoading, setVisualLoading] = useState(false);
  const [previewRefreshTick, setPreviewRefreshTick] = useState(0);

  const [message, setMessage] = useState("");
  const [markReady, setMarkReady] = useState(true);

  const [pr, setPr] = useState<PrLinkInfo | null>(null);
  const [prBusy, setPrBusy] = useState(false);

  const [validation, setValidation] = useState<ValidationReport | null>(null);
  const [preview, setPreview] = useState<MergePreviewResult | null>(null);
  const [checkBusy, setCheckBusy] = useState<"validate" | "preview" | "approve" | null>(null);

  const approvedSha = meta?.approvedSha || null;
  const isApprovedAtHead = !!approvedSha && !!wt.headSha && approvedSha === wt.headSha;
  const isApprovalStale = !!approvedSha && !!wt.headSha && approvedSha !== wt.headSha;
  const legacyDisabledTip =
    "Disabled by default in v0.4.1 — approve the commit SHA and merge to live instead";

  /* ---------- resources vs live ---------- */
  useEffect(() => {
    let cancelled = false;
    setResLoading(true);
    gitApi
      .getWorktreeResources(repoId, wt.path)
      .then((r) => !cancelled && setResources(r))
      .catch(() => !cancelled && setResources(null))
      .finally(() => !cancelled && setResLoading(false));
    return () => {
      cancelled = true;
    };
  }, [repoId, wt.path, refreshToken]);

  useEffect(() => {
    setResources(null);
    setDiff(null);
    setVisualPreviews([]);
    setSelected(null);
    setShowSame(false);
    setMessage("");
    setPr(null);
    setValidation(null);
    setPreview(null);
  }, [wt.path]);

  // Full comparison when available; the claim/list payload's changed set otherwise.
  const all = resources ?? info.changedResources;
  const counts = useMemo(() => {
    const c: Record<string, number> = { MODIFIED: 0, ONLY_IN_WORKTREE: 0, ONLY_IN_LIVE: 0, SAME: 0 };
    all.forEach((r) => (c[r.liveComparison] = (c[r.liveComparison] || 0) + 1));
    return c;
  }, [all]);
  const changedTotal = counts.MODIFIED + counts.ONLY_IN_WORKTREE + counts.ONLY_IN_LIVE;

  const grouped = useMemo(() => {
    const visible = all.filter((r) => showSame || r.liveComparison !== "SAME");
    const map = new Map<string, WorktreeResourceInfo[]>();
    visible.forEach((r) => map.set(r.category, [...(map.get(r.category) || []), r]));
    return Array.from(map.entries()).sort((a, b) => a[0].localeCompare(b[0]));
  }, [all, showSame]);

  // Keep a valid selection: default to the first changed resource.
  useEffect(() => {
    if (
      selected &&
      all.some((r) => r.relativePath === selected && (showSame || r.liveComparison !== "SAME"))
    ) {
      return;
    }
    const first = all.find((r) => r.liveComparison !== "SAME");
    setSelected(first ? first.relativePath : null);
  }, [all, selected, showSame]);

  /* ---------- diff vs live ---------- */
  const loadDiff = useCallback(() => {
    if (!selected) {
      setDiff(null);
      setDiffError(null);
      return () => undefined;
    }
    let cancelled = false;
    setDiffLoading(true);
    setDiffError(null);
    gitApi
      .getDiff({ repoId, path: selected, worktreePath: wt.path })
      .then((d) => !cancelled && setDiff(d))
      .catch((e) => {
        if (!cancelled) {
          setDiff(null);
          setDiffError(errMsg(e));
        }
      })
      .finally(() => !cancelled && setDiffLoading(false));
    return () => {
      cancelled = true;
    };
  }, [repoId, wt.path, selected]);

  useEffect(() => loadDiff(), [loadDiff, refreshToken]);

  const selectedIsPerspectiveView = useMemo(() => {
    if (!selected) return false;
    return (
      selected.includes("com.inductiveautomation.perspective/views/") ||
      selected.endsWith("/view.json")
    );
  }, [selected]);

  useEffect(() => {
    if (!selected || !selectedIsPerspectiveView) {
      setVisualPreviews([]);
      setVisualLoading(false);
      return;
    }
    let cancelled = false;
    setVisualLoading(true);
    const resourcePath = selected.endsWith("/view.json") ? selected : `${selected}/view.json`;
    gitApi
      .listVisualPreviews(repoId, wt.path, resourcePath)
      .then((res) => {
        if (!cancelled) setVisualPreviews(Array.isArray(res?.captures) ? res.captures : []);
      })
      .catch(() => {
        if (!cancelled) setVisualPreviews([]);
      })
      .finally(() => {
        if (!cancelled) setVisualLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [repoId, wt.path, selected, selectedIsPerspectiveView, refreshToken, previewRefreshTick]);

  const refreshPreviews = useCallback(() => {
    setPreviewRefreshTick((n) => n + 1);
  }, []);

  const selectedRes = all.find((r) => r.relativePath === selected) || null;

  /* ---------- actions ---------- */
  const copy = (text: string, what: string) =>
    copyToClipboard(text).then((ok) => onToast(ok ? "info" : "error", ok ? `${what} copied` : "Copy failed", ok ? text : undefined));

  const setStatus = (status: AgentWorktreeStatus) => {
    if (meta?.status === status) return;
    onAction(`Mark ${status}`, () => gitApi.setAgentWorktreeStatus(repoId, wt.path, status), {
      successTitle: `${task} - ${displayLabel(status)}`,
    });
  };

  const designersNote = " If Designers are connected you will be asked to confirm first.";

  const doValidate = async () => {
    if (busy || checkBusy) return;
    setCheckBusy("validate");
    try {
      const report = await gitApi.validateWorktree(repoId, wt.path);
      setValidation(report);
      if (report.valid && report.issues.length === 0) {
        onToast("success", "Validation passed", "No syntax, JSON, or secret issues found.");
      } else {
        onToast("warning", `Validation found ${report.issues.length} issue${report.issues.length === 1 ? "" : "s"}`);
      }
    } catch (e) {
      onToast("error", "Validation failed", errMsg(e));
    } finally {
      setCheckBusy(null);
    }
  };

  const doPreview = async () => {
    if (busy || checkBusy) return;
    setCheckBusy("preview");
    try {
      const result = await gitApi.getMergePreview(repoId, wt.path);
      setPreview(result);
      if (result.clean && result.conflictPaths.length === 0 && result.siblingOverlaps.length === 0) {
        onToast("success", "Clean 3-way merge preview", "No conflicts or sibling overlaps.");
      } else {
        onToast("warning", "Merge preview reported conflicts or overlaps");
      }
    } catch (e) {
      onToast("error", "Merge preview failed", errMsg(e));
    } finally {
      setCheckBusy(null);
    }
  };

  const doApprove = async () => {
    if (busy || checkBusy || !wt.headSha) return;
    setCheckBusy("approve");
    try {
      await onAction(
        `Approve ${shortSha(wt.headSha)}`,
        () => gitApi.approveAgentWorktree(repoId, wt.path, wt.headSha),
        { successTitle: `Approved commit ${shortSha(wt.headSha)}` }
      );
    } finally {
      setCheckBusy(null);
    }
  };

  const doMerge = () => {
    if (!isApprovedAtHead || !approvedSha) return;
    onConfirm({
      title: "Apply & Merge to Live",
      message: (
        <>
          Merge approved commit <span className="igs-mono">{shortSha(approvedSha)}</span> on{" "}
          <span>{branchLabel}</span> into <span>{currentBranch || "HEAD"}</span> on the live Gateway. Ignition rescans so{" "}
          {changedTotal > 0 ? `${changedTotal} changed resource${changedTotal === 1 ? "" : "s"}` : "the changes"} load without a
          restart.{designersNote}
          {info.hasConflictsWithLive && (
            <span style={{ display: "block", marginTop: 8, color: "var(--igs-amber)" }}>
              This worktree overlaps uncommitted live changes — commit or stash them first to avoid conflicts.
            </span>
          )}
        </>
      ),
      confirmLabel: "Merge to Live",
      tone: "primary",
      checkboxLabel: "Clean up worktree after merge (branch is kept)",
      checkboxDefault: false,
      onConfirm: (cleanup) => {
        onAction(
          `Merge ${branchLabel}`,
          (force) => gitApi.promoteAgentWorktree(repoId, wt.path, "merge", cleanup, force, approvedSha),
          { successTitle: `Merged ${branchLabel} into ${currentBranch || "HEAD"}`, onSuccess: () => cleanup && onRemoved() }
        );
      },
    });
  };

  const doImportAll = () =>
    onConfirm({
      title: "Import Resources to Live",
      message: (
        <>
          Copy {changedTotal} changed Ignition resource{changedTotal === 1 ? "" : "s"} from this worktree into the live
          Gateway as <strong>uncommitted changes</strong> — nothing is merged or committed, so you can review them in
          Changes.{designersNote}
        </>
      ),
      confirmLabel: "Import Resources",
      tone: "warning",
      onConfirm: () => {
        onAction(`Import ${task}`, (force) => gitApi.promoteAgentWorktree(repoId, wt.path, "import", false, force), {
          successTitle: "Resources imported to live Gateway",
        });
      },
    });

  const doSwitch = () =>
    onConfirm({
      title: "Switch Live Gateway to Branch",
      message: (
        <>
          Check out <span>{branchLabel}</span> directly on the live Gateway. The worktree releases the
          branch first; live project and config resources are rewritten to match it.{designersNote}
        </>
      ),
      confirmLabel: "Switch to Branch",
      tone: "warning",
      checkboxLabel: "Remove the worktree folder afterwards",
      checkboxDefault: true,
      onConfirm: (cleanup) => {
        onAction(`Switch to ${branchLabel}`, (force) => gitApi.promoteAgentWorktree(repoId, wt.path, "switch", cleanup, force), {
          successTitle: `Live Gateway now on ${branchLabel}`,
          onSuccess: () => cleanup && onRemoved(),
        });
      },
    });

  const doImportOne = (res: WorktreeResourceInfo) =>
    onAction(`Import ${res.displayName}`, (force) => gitApi.importWorktreeResource(repoId, wt.path, res.relativePath, force), {
      successTitle: `Imported ${res.displayName} to live Gateway`,
    });

  const doToggleLock = () => {
    if (wt.locked) {
      onAction(`Unlock ${wt.name}`, () => gitApi.unlockWorktree(repoId, wt.path), { successTitle: `Worktree ${wt.name} unlocked` });
    } else {
      onOpenModal({ kind: "lockWorktree", worktree: wt });
    }
  };

  const doRemove = () =>
    onConfirm({
      title: "Remove worktree",
      message: (
        <>
          Remove <strong>{task}</strong> at <span>{wt.path}</span>? The branch{" "}
          <span>{branchLabel}</span> is kept.
          {wt.dirtyCount > 0 && (
            <strong style={{ color: "var(--igs-amber)" }}>
              {" "}
              {wt.dirtyCount} uncommitted change{wt.dirtyCount === 1 ? "" : "s"} will be lost.
            </strong>
          )}
        </>
      ),
      confirmLabel: "Remove worktree",
      tone: "danger",
      checkboxLabel: wt.dirtyCount > 0 || wt.locked ? "Force (discard changes / ignore lock)" : undefined,
      onConfirm: (force) => {
        onAction(`Remove ${wt.name}`, (safetyForce) => gitApi.removeWorktree(repoId, wt.path, force || safetyForce), {
          successTitle: `Worktree ${wt.name} removed`,
          onSuccess: () => onRemoved(),
        });
      },
    });

  const doCommit = () => {
    const msg = message.trim();
    if (!msg || busy) return;
    onAction(
      `Commit in ${wt.name}`,
      (force) => gitApi.commitAgentWorktree(repoId, wt.path, msg, { markReady, forceSensitive: force }),
      { successTitle: markReady ? "Committed and marked ready" : "Committed in worktree", onSuccess: () => setMessage("") }
    );
  };

  /** Pushes the worktree branch (setting upstream) and then asks the Gateway for a PR compare link. */
  const doPushAndPr = async () => {
    if (!wt.branch || busy || prBusy) return;
    const branch = wt.branch;
    setPrBusy(true);
    try {
      const pushed = await onAction(
        `Push ${branch}`,
        // The runner's safety "force" flag must never turn into a force-push.
        (force) => gitApi.pushRemote(repoId, undefined, branch, { force, forceWithLease: false, setUpstream: true }),
        { successTitle: `Pushed ${branch}` }
      );
      if (!pushed) return;
      try {
        setPr(await gitApi.getPrLink(repoId, branch, meta?.baseBranch || currentBranch || undefined));
      } catch (e) {
        onToast("warning", "Pushed, but no PR link available", errMsg(e));
      }
    } finally {
      setPrBusy(false);
    }
  };

  const status = (meta?.status || "").toUpperCase();

  /* ---------- render ---------- */
  return (
    <div className="igs-workspace igs-review">
      <header className="igs-view-head">
        <div className="igs-view-head-row">
          <button type="button" className="igs-btn igs-btn-ghost igs-btn-sm" onClick={onBack} title="Back to commit tree (Alt+1)">
            <IconArrowLeft size={13} /> Commit tree
          </button>
          <AgentBadge name={agent} size="md" />
          <h2 className="igs-view-title igs-truncate" title={task}>
            {task}
          </h2>
          {meta && (
            <div className="igs-status-seg" role="group" aria-label="Worktree status">
              {AGENT_STATUSES.map((s) => (
                <button
                  key={s}
                  type="button"
                  className={`igs-status-seg-btn is-${s.toLowerCase()} ${status === s ? "is-active" : ""}`}
                  disabled={busy}
                  onClick={() => setStatus(s)}
                  aria-pressed={status === s}
                >
                  {s === "ABANDONED" ? "Abandon" : displayLabel(s)}
                </button>
              ))}
            </div>
          )}
        </div>
        <div className="igs-view-head-row igs-view-meta">
          <button type="button" className="igs-chip" onClick={() => copy(wt.branch || wt.headSha, "Branch")} title="Copy branch">
            <IconGitBranch size={11} />
            <span className="igs-truncate">{branchLabel}</span>
          </button>
          <button type="button" className="igs-chip" onClick={() => copy(wt.path, "Path")} title={`Copy path\n${wt.path}`}>
            <IconWorktree size={11} />
            Copy path
            <IconCopy size={10} />
          </button>
          {meta?.baseBranch && (
            <span className="igs-chip-text">
              from <span>{meta.baseBranch}</span>
            </span>
          )}
          {info.aheadOfBase > 0 && <span className="igs-chip-text igs-accent-text">{info.aheadOfBase} ahead</span>}
          {wt.dirtyCount > 0 && <span className="igs-chip-text igs-amber-text">{wt.dirtyCount} uncommitted</span>}
          {wt.locked && (
            <span className="igs-chip-text" title={wt.lockReason || undefined}>
              <IconLock size={11} /> locked
            </span>
          )}
          {meta && <span className="igs-chip-text igs-dim">updated {formatRelativeTime(meta.updatedEpochSeconds)}</span>}
          {meta?.ownerPrincipal && (
            <span className="igs-chip-text igs-dim">owner {meta.ownerPrincipal}</span>
          )}
          {meta?.leaseExpiresEpochSeconds && meta.leaseExpiresEpochSeconds > 0 && (
            <span
              className={`igs-chip-text ${
                meta.leaseExpiresEpochSeconds * 1000 <= Date.now() ? "igs-amber-text" : "igs-dim"
              }`}
            >
              {meta.leaseExpiresEpochSeconds * 1000 <= Date.now()
                ? "Lease expired"
                : `lease expires ${formatRelativeTime(meta.leaseExpiresEpochSeconds)}`}
            </span>
          )}
          {isApprovedAtHead ? (
            <span
              className="igs-pill igs-pill-success"
              style={{ height: 20 }}
              title={meta?.approvedBy ? `Approved by ${meta.approvedBy}` : undefined}
            >
              <IconCheck size={11} /> Approved · <span className="igs-mono">{shortSha(approvedSha)}</span>
              {meta?.approvedBy ? ` by ${meta.approvedBy}` : ""}
            </span>
          ) : isApprovalStale ? (
            <span
              className="igs-pill igs-pill-warning"
              style={{ height: 20 }}
              title={`Approved at ${shortSha(approvedSha)}, current HEAD is ${shortSha(wt.headSha)} — re-approve before merging`}
            >
              <IconAlert size={11} /> Approval stale · {shortSha(approvedSha)}
            </span>
          ) : (
            <span className="igs-pill igs-pill-warning" style={{ height: 20 }}>
              Needs approval
            </span>
          )}
          {info.hasConflictsWithLive && (
            <span className="igs-pill igs-pill-warning" style={{ height: 20 }} title="Some resources also have uncommitted changes on the live Gateway">
              <IconAlert size={11} /> Conflicts with live
            </span>
          )}
        </div>
        {meta?.note && <div className="igs-review-note">“{meta.note}”</div>}

        {pr && (
          <div className={`igs-pr-banner ${pr.supported && pr.compareUrl ? "is-ready" : "is-muted"}`} role="status">
            <span className="igs-pr-icon">
              <IconPullRequest size={15} />
            </span>
            <div className="igs-pr-body">
              <div className="igs-pr-title">
                {pr.supported && pr.compareUrl ? "Branch pushed — open a pull request" : "Branch pushed"}
                <span className="igs-pr-provider">{displayLabel(pr.provider || "Remote")}</span>
                <span className="igs-pr-refs">
                  {pr.remoteName}: {pr.branch} into {pr.baseBranch}
                </span>
              </div>
              {pr.compareUrl ? (
                <a className="igs-pr-link" href={pr.compareUrl} target="_blank" rel="noopener noreferrer" title={pr.compareUrl}>
                  {pr.compareUrl}
                </a>
              ) : (
                <div className="igs-pr-notes">{pr.notes || "This remote's provider has no known compare URL — open the PR from your Git host."}</div>
              )}
              {pr.compareUrl && pr.notes && <div className="igs-pr-notes">{pr.notes}</div>}
            </div>
            {pr.compareUrl && (
              <span className="igs-pr-actions">
                <button type="button" className="igs-btn igs-btn-sm" onClick={() => copy(pr.compareUrl as string, "PR link")}>
                  <IconCopy size={12} /> Copy
                </button>
                <a className="igs-btn igs-btn-sm" href={pr.compareUrl} target="_blank" rel="noopener noreferrer">
                  <IconExternal size={12} /> Open PR
                </a>
              </span>
            )}
            <button type="button" className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm" onClick={() => setPr(null)} aria-label="Dismiss PR link">
              <IconClose size={12} />
            </button>
          </div>
        )}

        {validation && (
          <div
            className={`igs-pr-banner ${validation.valid && validation.issues.length === 0 ? "is-ready" : "is-muted"}`}
            role="status"
          >
            <span className="igs-pr-icon">
              {validation.valid && validation.issues.length === 0 ? <IconCheck size={14} /> : <IconAlert size={14} />}
            </span>
            <div className="igs-pr-body">
              <div className="igs-pr-title">
                {validation.valid && validation.issues.length === 0
                  ? "Validation passed"
                  : `Validation found ${validation.issues.length} issue${validation.issues.length === 1 ? "" : "s"}`}
              </div>
              {validation.issues.length > 0 && (
                <div className="igs-pr-notes">
                  {validation.issues.slice(0, 5).map((issue, idx) => (
                    <div key={`${issue.path}-${issue.line}-${idx}`}>
                      <span className="igs-mono">{issue.path}</span>
                      {issue.line > 0 ? `:${issue.line}` : ""} — {issue.message}
                    </div>
                  ))}
                  {validation.issues.length > 5 && <div>+{validation.issues.length - 5} more issues</div>}
                </div>
              )}
            </div>
            <button
              type="button"
              className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm"
              onClick={() => setValidation(null)}
              aria-label="Dismiss validation report"
            >
              <IconClose size={12} />
            </button>
          </div>
        )}

        {preview && (
          <div
            className={`igs-pr-banner ${
              preview.clean && preview.conflictPaths.length === 0 && preview.siblingOverlaps.length === 0
                ? "is-ready"
                : "is-muted"
            }`}
            role="status"
          >
            <span className="igs-pr-icon">
              {preview.clean && preview.conflictPaths.length === 0 && preview.siblingOverlaps.length === 0 ? (
                <IconCheck size={14} />
              ) : (
                <IconAlert size={14} />
              )}
            </span>
            <div className="igs-pr-body">
              <div className="igs-pr-title">
                {preview.clean && preview.conflictPaths.length === 0 && preview.siblingOverlaps.length === 0
                  ? "Clean 3-way merge preview"
                  : "Merge preview detected conflicts or overlaps"}
                {preview.mergeBaseSha && (
                  <span className="igs-pr-refs">
                    base <span className="igs-mono">{shortSha(preview.mergeBaseSha)}</span>
                  </span>
                )}
              </div>
              {(preview.conflictPaths.length > 0 || preview.siblingOverlaps.length > 0) && (
                <div className="igs-pr-notes">
                  {preview.conflictPaths.length > 0 && (
                    <div>Conflicts: {preview.conflictPaths.join(", ")}</div>
                  )}
                  {preview.siblingOverlaps.length > 0 && (
                    <div>Sibling overlaps: {preview.siblingOverlaps.join(", ")}</div>
                  )}
                </div>
              )}
            </div>
            <button
              type="button"
              className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm"
              onClick={() => setPreview(null)}
              aria-label="Dismiss merge preview"
            >
              <IconClose size={12} />
            </button>
          </div>
        )}

        <div className="igs-view-head-row igs-review-actions">
          <button
            type="button"
            className="igs-btn igs-btn-primary"
            disabled={busy || wt.detached || info.aheadOfBase === 0 || !isApprovedAtHead}
            onClick={doMerge}
            title={
              !isApprovedAtHead
                ? "Approve the current HEAD commit SHA before merging to live"
                : info.aheadOfBase === 0
                ? "No commits ahead of the base branch yet — commit in the worktree first"
                : `Merge approved commit ${shortSha(approvedSha)} into the live branch`
            }
          >
            <IconGitMerge size={13} /> Apply &amp; Merge to Live
          </button>
          <button
            type="button"
            className="igs-btn"
            disabled={busy || checkBusy !== null || !wt.headSha || isApprovedAtHead}
            onClick={doApprove}
            title={isApprovedAtHead ? "Current HEAD is already approved" : `Approve commit ${shortSha(wt.headSha)} for merge`}
          >
            {checkBusy === "approve" ? <IconRefresh size={13} className="igs-spin" /> : <IconCheck size={13} />} Approve Commit
          </button>
          <button
            type="button"
            className="igs-btn"
            disabled={busy || checkBusy !== null}
            onClick={doValidate}
            title="Run syntax, JSON, and secret validation checks on this worktree"
          >
            {checkBusy === "validate" ? <IconRefresh size={13} className="igs-spin" /> : <IconCheck size={13} />} Validate
          </button>
          <button
            type="button"
            className="igs-btn"
            disabled={busy || checkBusy !== null}
            onClick={doPreview}
            title="Preview a 3-way merge against the live branch"
          >
            {checkBusy === "preview" ? <IconRefresh size={13} className="igs-spin" /> : <IconGitMerge size={13} />} Merge Preview
          </button>
          <button
            type="button"
            className="igs-btn"
            disabled
            onClick={doImportAll}
            title={legacyDisabledTip}
          >
            <IconImport size={13} /> Import Resources
          </button>
          <button
            type="button"
            className="igs-btn"
            disabled
            onClick={doSwitch}
            title={legacyDisabledTip}
          >
            <IconGitBranch size={13} /> Switch to Branch
          </button>
          <button
            type="button"
            className="igs-btn"
            disabled={busy || prBusy || wt.detached || !wt.branch}
            onClick={doPushAndPr}
            title={wt.detached ? "Detached worktrees have no branch to push" : `Push ${wt.branch} to the remote and open a pull/merge request`}
          >
            {prBusy ? <IconRefresh size={13} className="igs-spin" /> : <IconPullRequest size={13} />} Push &amp; PR
          </button>
          <span className="igs-flex-spacer" />
          <button type="button" className="igs-btn igs-btn-ghost igs-btn-sm" disabled={busy} onClick={doToggleLock}>
            {wt.locked ? <IconUnlock size={12} /> : <IconLock size={12} />} {wt.locked ? "Unlock" : "Lock"}
          </button>
          <button type="button" className="igs-btn igs-btn-danger igs-btn-sm" disabled={busy} onClick={doRemove}>
            <IconTrash size={12} /> Remove
          </button>
        </div>

        <form
          className="igs-review-commit"
          onSubmit={(e) => {
            e.preventDefault();
            doCommit();
          }}
        >
          <input
            className="igs-input"
            placeholder={`Agent note / commit message for ${wt.branch || wt.name}…`}
            value={message}
            onChange={(e) => setMessage(e.target.value)}
            aria-label="Worktree commit message"
            maxLength={300}
          />
          <label className="igs-checkbox-label">
            <input type="checkbox" checked={markReady} onChange={(e) => setMarkReady(e.target.checked)} />
            Mark as ready
          </label>
          <button type="submit" className="igs-btn igs-btn-sm" disabled={busy || !message.trim()}>
            <IconCheck size={12} /> Commit
          </button>
        </form>
      </header>

      <div className="igs-split">
        <div className="igs-review-list">
          <div className="igs-review-list-head">
            <span className="igs-cmp-count is-modified" title="Modified vs live">{counts.MODIFIED} mod</span>
            <span className="igs-cmp-count is-new" title="Only in worktree">{counts.ONLY_IN_WORKTREE} new</span>
            <span className="igs-cmp-count is-live" title="Only on live Gateway">{counts.ONLY_IN_LIVE} live</span>
            {resLoading && <IconRefresh size={11} className="igs-spin" />}
            <label className="igs-checkbox-label" style={{ marginLeft: "auto" }} title="Also list resources identical to live">
              <input type="checkbox" checked={showSame} onChange={(e) => setShowSame(e.target.checked)} />
              Same ({counts.SAME})
            </label>
          </div>
          <div className="igs-scroll">
            {grouped.length === 0 ? (
              <div className="igs-empty-pane" style={{ padding: 20 }}>
                {resLoading ? "Comparing with live…" : "No differences vs the live Gateway."}
              </div>
            ) : (
              grouped.map(([cat, list]) => (
                <div key={cat}>
                  <div className="igs-wt-res-cat">
                    {displayLabel(cat)} <span style={{ opacity: 0.7 }}>({list.length})</span>
                  </div>
                  {list.map((r) => {
                    const m = comparisonOf(r.liveComparison);
                    return (
                      <button
                        type="button"
                        key={r.key + r.relativePath}
                        className={`igs-wt-res-item ${selected === r.relativePath ? "is-selected" : ""}`}
                        onClick={() => setSelected(r.relativePath)}
                        title={r.relativePath}
                      >
                        <span style={{ minWidth: 0, flex: 1 }}>
                          <span className="igs-truncate igs-res-name">{r.displayName}</span>
                          <span className="igs-truncate igs-res-path">{r.relativePath.split("/").slice(-3).join("/")}</span>
                        </span>
                        <span className="igs-scope-pill">{scopeLabel(r.scope)}</span>
                        <span className={`igs-cmp-pill ${m.cls}`} title={m.hint}>
                          {m.label}
                        </span>
                      </button>
                    );
                  })}
                </div>
              ))
            )}
          </div>
        </div>
        <div className="igs-review-diff">
          <DiffViewer
            diff={diff}
            loading={diffLoading}
            error={diffError}
            onRetry={() => loadDiff()}
            onLoadSemanticDiff={selected ? () => gitApi.getSemanticDiff({ repoId, path: selected, worktreePath: wt.path }) : undefined}
            visualPreviews={visualPreviews}
            visualLoading={visualLoading}
            repoId={repoId}
            worktreePath={wt.path}
            currentHeadSha={wt.headSha}
            onRefreshPreviews={refreshPreviews}
            onToast={onToast}
            emptyMessage="Select a resource to diff it against the live Gateway."
            contextLabel="Diff vs live"
            headerActions={
              selectedRes && (selectedRes.liveComparison === "MODIFIED" || selectedRes.liveComparison === "ONLY_IN_WORKTREE") ? (
                <button
                  type="button"
                  className="igs-btn igs-btn-sm"
                  disabled={busy}
                  onClick={() => doImportOne(selectedRes)}
                  title="Copy only this resource into the live Gateway"
                >
                  <IconImport size={12} /> Import
                </button>
              ) : undefined
            }
          />
        </div>
      </div>
    </div>
  );
};
