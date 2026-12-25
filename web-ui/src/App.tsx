import React, { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { gitApi } from "./api/gitApi";
import {
  ActionResponse,
  ActiveView,
  AgentWorktreeInfo,
  BranchInfo,
  ConflictListResponse,
  OverviewResponse,
  SshKeyInfo,
  StatusResponse,
  ThemeMode,
  ToastMessage,
  WorktreeInfo,
} from "./types/git";
import { shortSha } from "./utils/format";
import { applyGatewayHostLayout } from "./utils/gatewayHostLayout";
import { ClaimWorktreeModal, ConnectAgentModal } from "./components/AgentModals";
import { AgentWorktreeReview } from "./components/AgentWorktreeReview";
import { ChangesView } from "./components/ChangesView";
import { CommitGraphView } from "./components/CommitGraphView";
import { ConflictResolverView } from "./components/ConflictResolverView";
import { EmptyRepoOnboarding } from "./components/EmptyRepoOnboarding";
import {
  IconAlert,
  IconArrowLeft,
  IconCloudSync,
  IconGitBranch,
  IconLock,
  IconRefresh,
  IconTag,
  IconWorktree,
} from "./components/Icons";
import { canOverride, Modal, SafetyWarningModal } from "./components/Modal";
import { Select } from "./components/Select";
import { Sidebar } from "./components/Sidebar";
import { SyncRemotesModal } from "./components/SyncRemotesModal";
import { ToastStack } from "./components/Toast";
import { TopBar } from "./components/TopBar";
import {
  ActionOptions,
  ActionRunner,
  ConfirmRequest,
  ModalRequest,
  ToastFn,
  claimToAction,
  errMsg,
  fileName,
} from "./components/shared";

/* ==================== Persistence helpers ==================== */

const THEME_KEY = "igs-theme";
const REPO_KEY = "igs-active-repo";
const VIEW_KEY = "igs-active-view";
const SIDEBAR_KEY = "igs-sidebar-collapsed";
const HIDE_META_KEY = "igs-hide-metadata";
const APP_VERSION = "0.5.1";

function storageGet(key: string): string | null {
  try {
    return window.localStorage.getItem(key);
  } catch {
    return null;
  }
}

function storageSet(key: string, value: string): void {
  try {
    window.localStorage.setItem(key, value);
  } catch {
    // storage unavailable (sandboxed iframe / private mode)
  }
}

function initialTheme(): ThemeMode {
  const stored = storageGet(THEME_KEY);
  if (stored === "dark" || stored === "light") return stored;
  try {
    if (window.matchMedia && window.matchMedia("(prefers-color-scheme: light)").matches) return "light";
  } catch {
    // ignore
  }
  return "dark";
}

function initialView(): ActiveView {
  return storageGet(VIEW_KEY) === "changes" ? "changes" : "graph";
}

/** Agent worktrees, falling back to plain linked worktrees on gateways without the agent API. */
async function loadAgentWorktrees(repoId: string): Promise<AgentWorktreeInfo[]> {
  try {
    return await gitApi.getAgentWorktrees(repoId);
  } catch {
    const all = await gitApi.getWorktrees(repoId);
    return all
      .filter((w) => !w.main)
      .map((w) => ({ worktree: w, meta: null, aheadOfBase: 0, changedResources: [], hasConflictsWithLive: false }));
  }
}

/** Lightweight git ref-name validation (subset of git check-ref-format). */
function refNameError(name: string): string | null {
  const n = name.trim();
  if (!n) return "Name is required";
  if (/\s/.test(n)) return "Spaces are not allowed";
  if (/[~^:?*[\\]/.test(n)) return "Contains forbidden characters (~ ^ : ? * [ \\)";
  if (n.includes("..") || n.includes("//") || n.includes("@{")) return "Invalid sequence (.. // @{)";
  if (n.startsWith("/") || n.endsWith("/") || n.endsWith(".") || n.endsWith(".lock") || n.startsWith("-"))
    return "Invalid start/end character";
  return null;
}

const SAFETY_CODES = new Set([
  "WARNING_DESIGNERS_CONNECTED",
  "WARNING_SENSITIVE",
  "PROTECTED_MODE",
  "RBAC_DENIED",
  "WORKTREE_OWNERSHIP_DENIED",
  "SELF_APPROVAL_DENIED",
  "SECRET_DETECTED",
  "VALIDATION_FAILED",
  "INVALID_JSON",
  "NOT_APPROVED",
  "PROMOTE_MODE_DISABLED",
  "STALE_REVISION",
  "LEASE_EXPIRED",
  "RESOURCE_RESERVED",
  "PAYLOAD_TOO_LARGE",
  "PROMOTE_ROLLED_BACK",
]);

/* ==================== Error boundary ==================== */

interface BoundaryState {
  error: Error | null;
}

class GitStudioErrorBoundary extends React.Component<{ children: React.ReactNode }, BoundaryState> {
  state: BoundaryState = { error: null };

  static getDerivedStateFromError(error: Error): BoundaryState {
    return { error };
  }

  componentDidCatch(error: Error, info: React.ErrorInfo): void {
    // eslint-disable-next-line no-console
    console.error("[Ignition Git Studio] UI crashed", error, info.componentStack);
  }

  render(): React.ReactNode {
    if (!this.state.error) return this.props.children;
    const theme = storageGet(THEME_KEY) === "light" ? "light" : "dark";
    return (
      <div className={`igs-root igs-theme-${theme}`}>
        <div className="igs-empty-center">
          <div className="igs-error-card">
            <h2 className="igs-onboarding-title" style={{ display: "flex", alignItems: "center", gap: 8 }}>
              <span style={{ color: "var(--igs-danger)" }}>
                <IconAlert size={18} />
              </span>
              Git Studio hit an unexpected error
            </h2>
            <p className="igs-onboarding-desc">
              The Gateway and your repository are unaffected — only this page failed to render.
            </p>
            <pre className="igs-inspector-body" style={{ maxHeight: 160 }}>
              {this.state.error.message}
            </pre>
            <button type="button" className="igs-btn igs-btn-primary" onClick={() => this.setState({ error: null })}>
              <IconRefresh size={13} /> Reload Git Studio
            </button>
          </div>
        </div>
      </div>
    );
  }
}

/* ==================== Modals ==================== */

interface SubmitProps {
  busy: boolean;
  onClose: () => void;
}

const ConfirmModal: React.FC<{ req: ConfirmRequest; onClose: () => void }> = ({ req, onClose }) => {
  const [checked, setChecked] = useState(!!req.checkboxDefault);
  const btnClass =
    req.tone === "danger" ? "igs-btn-danger" : req.tone === "warning" ? "igs-btn-warning" : "igs-btn-primary";
  const confirm = () => {
    onClose();
    req.onConfirm(checked);
  };
  return (
    <Modal
      title={req.title}
      icon={req.tone === "danger" || req.tone === "warning" ? <IconAlert size={16} /> : undefined}
      onClose={onClose}
      footer={
        <>
          <button type="button" className="igs-btn" onClick={onClose}>
            Cancel
          </button>
          <button type="button" className={`igs-btn ${btnClass}`} onClick={confirm} autoFocus>
            {req.confirmLabel}
          </button>
        </>
      }
    >
      <div style={{ fontSize: 13, color: "var(--igs-text)", lineHeight: 1.55 }}>{req.message}</div>
      {req.checkboxLabel && (
        <label className="igs-checkbox-label">
          <input type="checkbox" checked={checked} onChange={(e) => setChecked(e.target.checked)} />
          {req.checkboxLabel}
        </label>
      )}
    </Modal>
  );
};

const NewBranchModal: React.FC<
  SubmitProps & {
    startPoint?: string;
    branches: BranchInfo[];
    onSubmit: (name: string, startPoint: string, checkout: boolean) => Promise<boolean>;
  }
> = ({ startPoint, branches, busy, onClose, onSubmit }) => {
  const [name, setName] = useState("");
  const [start, setStart] = useState(startPoint || "");
  const [checkout, setCheckout] = useState(true);
  const [touched, setTouched] = useState(false);
  const error = refNameError(name) || (branches.some((b) => !b.remote && b.name === name.trim()) ? "Branch already exists" : null);

  const submit = async () => {
    setTouched(true);
    if (error || busy) return;
    if (await onSubmit(name.trim(), start.trim(), checkout)) onClose();
  };

  return (
    <Modal
      title="Create branch"
      icon={<IconGitBranch size={16} />}
      onClose={onClose}
      footer={
        <>
          <button type="button" className="igs-btn" onClick={onClose} disabled={busy}>
            Cancel
          </button>
          <button type="button" className="igs-btn igs-btn-primary" onClick={submit} disabled={busy || (touched && !!error)}>
            {busy ? "Creating…" : checkout ? "Create & Checkout" : "Create branch"}
          </button>
        </>
      }
    >
      <form
        onSubmit={(e) => {
          e.preventDefault();
          submit();
        }}
        style={{ display: "flex", flexDirection: "column", gap: 12 }}
      >
        <div className="igs-field">
          <label htmlFor="igs-nb-name">Branch name</label>
          <input
            id="igs-nb-name"
            className="igs-input"
            autoFocus
            placeholder="feature/perspective-alarm-banner"
            value={name}
            onChange={(e) => setName(e.target.value)}
            onBlur={() => setTouched(true)}
          />
          {touched && error && <span className="igs-field-hint" style={{ color: "var(--igs-danger)" }}>{error}</span>}
        </div>
        <div className="igs-field">
          <label htmlFor="igs-nb-start">Start point</label>
          <input
            id="igs-nb-start"
            className="igs-input"
            list="igs-nb-branches"
            placeholder="HEAD (current commit)"
            value={start}
            onChange={(e) => setStart(e.target.value)}
          />
          <datalist id="igs-nb-branches">
            {branches.map((b) => (
              <option key={b.fullName} value={b.name} />
            ))}
          </datalist>
          <span className="igs-field-hint">Branch, tag or commit SHA. Leave empty to branch from HEAD.</span>
        </div>
        <label className="igs-checkbox-label">
          <input type="checkbox" checked={checkout} onChange={(e) => setCheckout(e.target.checked)} />
          Checkout after creating (rewrites live Gateway resources)
        </label>
        <button type="submit" style={{ display: "none" }} aria-hidden="true" />
      </form>
    </Modal>
  );
};

type WtMode = "new" | "existing" | "detached";

const NewWorktreeModal: React.FC<
  SubmitProps & {
    startPoint?: string;
    branch?: string;
    branches: BranchInfo[];
    baseDir: string;
    onSubmit: (p: { name: string; branch?: string; startPoint?: string; createBranch?: boolean }) => Promise<boolean>;
  }
> = ({ startPoint, branch, branches, baseDir, busy, onClose, onSubmit }) => {
  const localBranches = branches.filter((b) => !b.remote);
  const available = localBranches.filter((b) => !b.current && !b.checkedOutWorktreePath);
  const [mode, setMode] = useState<WtMode>(branch ? "existing" : "new");
  const [name, setName] = useState(branch ? branch.replace(/[\\/]/g, "-") : "");
  const [newBranch, setNewBranch] = useState("");
  const [branchEdited, setBranchEdited] = useState(false);
  const [existing, setExisting] = useState(branch || available[0]?.name || "");
  const [start, setStart] = useState(startPoint || "");
  const [touched, setTouched] = useState(false);

  // Default the new branch name to the worktree folder name until edited.
  useEffect(() => {
    if (!branchEdited) setNewBranch(name.trim());
  }, [name, branchEdited]);

  const nameError = !name.trim()
    ? "Folder name is required"
    : /[\\/:*?"<>|\s]/.test(name.trim())
    ? "Use a simple folder name (no slashes or spaces)"
    : null;
  const branchError =
    mode === "new"
      ? refNameError(newBranch) || (localBranches.some((b) => b.name === newBranch.trim()) ? "Branch already exists" : null)
      : mode === "existing" && !existing
      ? "Select a branch"
      : null;
  const error = nameError || branchError;

  const submit = async () => {
    setTouched(true);
    if (error || busy) return;
    const params =
      mode === "new"
        ? { name: name.trim(), branch: newBranch.trim(), startPoint: start.trim() || undefined, createBranch: true }
        : mode === "existing"
        ? { name: name.trim(), branch: existing, createBranch: false }
        : { name: name.trim(), startPoint: start.trim() || undefined, createBranch: false };
    if (await onSubmit(params)) onClose();
  };

  return (
    <Modal
      title="Create linked worktree"
      icon={<IconWorktree size={16} />}
      onClose={onClose}
      maxWidth={540}
      footer={
        <>
          <button type="button" className="igs-btn" onClick={onClose} disabled={busy}>
            Cancel
          </button>
          <button type="button" className="igs-btn" onClick={submit} disabled={busy || (touched && !!error)}>
            {busy ? "Creating…" : "Create worktree"}
          </button>
        </>
      }
    >
      <form
        onSubmit={(e) => {
          e.preventDefault();
          submit();
        }}
        style={{ display: "flex", flexDirection: "column", gap: 12 }}
      >
        <div className="igs-field">
          <label htmlFor="igs-wt-name">Worktree folder name</label>
          <input
            id="igs-wt-name"
            className="igs-input"
            autoFocus
            placeholder="alarm-redesign"
            value={name}
            onChange={(e) => setName(e.target.value)}
            onBlur={() => setTouched(true)}
          />
          <span className="igs-field-hint">
            {(baseDir || "git-worktrees").replace(/\/$/, "")}/{name.trim() || "<name>"}
          </span>
          {touched && nameError && <span className="igs-field-hint" style={{ color: "var(--igs-danger)" }}>{nameError}</span>}
        </div>

        <div className="igs-field">
          <label>Checkout</label>
          <div className="igs-segmented" role="group" aria-label="Worktree branch mode" style={{ alignSelf: "flex-start" }}>
            {(["new", "existing", "detached"] as WtMode[]).map((m) => (
              <button
                key={m}
                type="button"
                className={`igs-segmented-btn ${mode === m ? "is-active" : ""}`}
                onClick={() => setMode(m)}
                aria-pressed={mode === m}
              >
                {m === "new" ? "New branch" : m === "existing" ? "Existing branch" : "Detached commit"}
              </button>
            ))}
          </div>
        </div>

        {mode === "new" && (
          <div className="igs-field">
            <label htmlFor="igs-wt-branch">New branch name</label>
            <input
              id="igs-wt-branch"
              className="igs-input"
              placeholder="feature/alarm-redesign"
              value={newBranch}
              onChange={(e) => {
                setBranchEdited(true);
                setNewBranch(e.target.value);
              }}
            />
          </div>
        )}
        {mode === "existing" && (
          <div className="igs-field">
            <label htmlFor="igs-wt-existing">Branch</label>
            <Select
              id="igs-wt-existing"
              value={existing}
              onChange={setExisting}
              placeholder="(no local branches)"
              disabled={localBranches.length === 0}
              options={localBranches.map((b) => {
                const taken = b.current || !!b.checkedOutWorktreePath;
                return {
                  value: b.name,
                  disabled: taken,
                  label: `${b.name}${
                    b.current ? " — checked out (live)" : b.checkedOutWorktreePath ? " — in another worktree" : ""
                  }`,
                };
              })}
            />
            <span className="igs-field-hint">A branch can only be checked out in one worktree at a time.</span>
          </div>
        )}
        {(mode === "new" || mode === "detached") && (
          <div className="igs-field">
            <label htmlFor="igs-wt-start">Start point</label>
            <input
              id="igs-wt-start"
              className="igs-input"
              list="igs-wt-branches"
              placeholder="HEAD (current commit)"
              value={start}
              onChange={(e) => setStart(e.target.value)}
            />
            <datalist id="igs-wt-branches">
              {branches.map((b) => (
                <option key={b.fullName} value={b.name} />
              ))}
            </datalist>
          </div>
        )}
        {touched && branchError && <span className="igs-field-hint" style={{ color: "var(--igs-danger)" }}>{branchError}</span>}
        <div className="igs-field-hint">
          The worktree lives outside the live Gateway scan path, so its resources never load into Ignition until you
          import them explicitly from its review page in the sidebar.
        </div>
        <button type="submit" style={{ display: "none" }} aria-hidden="true" />
      </form>
    </Modal>
  );
};

const NewTagModal: React.FC<
  SubmitProps & { target: string; onSubmit: (name: string, message: string) => Promise<boolean> }
> = ({ target, busy, onClose, onSubmit }) => {
  const [name, setName] = useState("");
  const [message, setMessage] = useState("");
  const [touched, setTouched] = useState(false);
  const error = refNameError(name);
  const submit = async () => {
    setTouched(true);
    if (error || busy) return;
    if (await onSubmit(name.trim(), message.trim())) onClose();
  };
  return (
    <Modal
      title="Create tag"
      icon={<IconTag size={16} />}
      onClose={onClose}
      footer={
        <>
          <button type="button" className="igs-btn" onClick={onClose} disabled={busy}>
            Cancel
          </button>
          <button type="button" className="igs-btn igs-btn-primary" onClick={submit} disabled={busy || (touched && !!error)}>
            {busy ? "Creating…" : "Create tag"}
          </button>
        </>
      }
    >
      <div style={{ fontSize: 12, color: "var(--igs-text-muted)" }}>
        Target commit <span className="igs-mono" style={{ color: "var(--igs-text)" }}>{shortSha(target)}</span>
      </div>
      <div className="igs-field">
        <label htmlFor="igs-tag-name">Tag name</label>
        <input
          id="igs-tag-name"
          className="igs-input"
          autoFocus
          placeholder="v1.4.0"
          value={name}
          onChange={(e) => setName(e.target.value)}
          onKeyDown={(e) => e.key === "Enter" && submit()}
        />
        {touched && error && <span className="igs-field-hint" style={{ color: "var(--igs-danger)" }}>{error}</span>}
      </div>
      <div className="igs-field">
        <label htmlFor="igs-tag-msg">Message (optional — creates an annotated tag)</label>
        <textarea
          id="igs-tag-msg"
          className="igs-textarea"
          rows={3}
          placeholder="Release notes…"
          value={message}
          onChange={(e) => setMessage(e.target.value)}
        />
      </div>
    </Modal>
  );
};

const AddRemoteModal: React.FC<
  SubmitProps & {
    existingNames: string[];
    onSubmit: (p: { name: string; url: string; username?: string; token?: string; sshKeyId?: string }) => Promise<boolean>;
  }
> = ({ existingNames, busy, onClose, onSubmit }) => {
  const [name, setName] = useState(existingNames.includes("origin") ? "" : "origin");
  const [url, setUrl] = useState("");
  const [username, setUsername] = useState("");
  const [token, setToken] = useState("");
  const [sshKeys, setSshKeys] = useState<SshKeyInfo[] | null>(null);
  const [sshKeyId, setSshKeyId] = useState("");
  const [touched, setTouched] = useState(false);
  const isHttp = /^https?:\/\//i.test(url.trim());
  const isSsh = /^(git@|ssh:\/\/)/i.test(url.trim());

  useEffect(() => {
    let cancelled = false;
    gitApi
      .getSshKeys()
      .then((k) => !cancelled && setSshKeys(k))
      .catch(() => !cancelled && setSshKeys([]));
    return () => {
      cancelled = true;
    };
  }, []);

  // Pre-select the only key once an SSH URL is entered.
  useEffect(() => {
    if (isSsh && !sshKeyId && sshKeys && sshKeys.length === 1) setSshKeyId(sshKeys[0].id);
  }, [isSsh, sshKeyId, sshKeys]);

  const error = refNameError(name)
    ? "Remote name is invalid"
    : existingNames.includes(name.trim())
    ? "Remote already exists"
    : !url.trim()
    ? "URL is required"
    : null;
  const submit = async () => {
    setTouched(true);
    if (error || busy) return;
    const ok = await onSubmit({
      name: name.trim(),
      url: url.trim(),
      username: isSsh ? undefined : username.trim() || undefined,
      token: isSsh ? undefined : token || undefined,
      sshKeyId: isSsh ? sshKeyId || undefined : undefined,
    });
    if (ok) onClose();
  };
  return (
    <Modal
      title="Add remote"
      icon={<IconCloudSync size={16} />}
      onClose={onClose}
      maxWidth={520}
      footer={
        <>
          <button type="button" className="igs-btn" onClick={onClose} disabled={busy}>
            Cancel
          </button>
          <button type="button" className="igs-btn igs-btn-primary" onClick={submit} disabled={busy || (touched && !!error)}>
            {busy ? "Adding…" : "Add remote"}
          </button>
        </>
      }
    >
      <form
        onSubmit={(e) => {
          e.preventDefault();
          submit();
        }}
        style={{ display: "flex", flexDirection: "column", gap: 12 }}
        autoComplete="off"
      >
        <div className="igs-field">
          <label htmlFor="igs-rm-name">Name</label>
          <input id="igs-rm-name" className="igs-input" value={name} onChange={(e) => setName(e.target.value)} autoFocus={!name} />
        </div>
        <div className="igs-field">
          <label htmlFor="igs-rm-url">URL</label>
          <input
            id="igs-rm-url"
            className="igs-input igs-mono"
            placeholder="https://github.com/acme/ignition-gateway.git"
            value={url}
            onChange={(e) => setUrl(e.target.value)}
            autoFocus={!!name}
          />
        </div>
        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
          <div className="igs-field">
            <label htmlFor="igs-rm-user">Username (optional)</label>
            <input
              id="igs-rm-user"
              className="igs-input"
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              disabled={!isHttp && !!url}
              autoComplete="off"
            />
          </div>
          <div className="igs-field">
            <label htmlFor="igs-rm-token">Personal access token (optional)</label>
            <input
              id="igs-rm-token"
              className="igs-input"
              type="password"
              value={token}
              onChange={(e) => setToken(e.target.value)}
              disabled={!isHttp && !!url}
              autoComplete="new-password"
            />
          </div>
        </div>
        <div className={`igs-field igs-ssh-key-field ${isSsh ? "is-highlighted" : ""}`}>
          <label htmlFor="igs-rm-sshkey">SSH key {isSsh ? "" : "(for git@ / ssh:// URLs)"}</label>
          <Select
            id="igs-rm-sshkey"
            value={sshKeyId}
            onChange={setSshKeyId}
            disabled={isHttp}
            options={[
              {
                value: "",
                label: sshKeys === null ? "Loading keys…" : "Gateway service account default (~/.ssh)",
              },
              ...(sshKeys || []).map((k) => ({
                value: k.id,
                label: `${k.label} · ${k.algorithm} · ${
                  k.fingerprint.length > 24 ? `${k.fingerprint.slice(0, 24)}…` : k.fingerprint
                }`,
                title: `${k.label} · ${k.algorithm} · ${k.fingerprint}`,
              })),
            ]}
          />
          {isSsh && sshKeys && sshKeys.length === 0 && (
            <span className="igs-field-hint">No managed keys yet — generate one under SSH keys in Sync &amp; Remotes.</span>
          )}
        </div>
        <span className="igs-field-hint">
          {isHttp || !url
            ? "Tokens are encrypted with the Gateway's secret store and are never returned to the browser."
            : isSsh
            ? "SSH remotes authenticate with the selected Gateway-managed key; username/token are ignored."
            : "Local/file remotes need no credentials."}
        </span>
        {touched && error && <span className="igs-field-hint" style={{ color: "var(--igs-danger)" }}>{error}</span>}
        <button type="submit" style={{ display: "none" }} aria-hidden="true" />
      </form>
    </Modal>
  );
};

const LockWorktreeModal: React.FC<
  SubmitProps & { worktree: WorktreeInfo; onSubmit: (reason: string) => Promise<boolean> }
> = ({ worktree, busy, onClose, onSubmit }) => {
  const [reason, setReason] = useState("");
  const submit = async () => {
    if (busy) return;
    if (await onSubmit(reason.trim())) onClose();
  };
  return (
    <Modal
      title={`Lock worktree “${worktree.name}”`}
      icon={<IconLock size={16} />}
      onClose={onClose}
      footer={
        <>
          <button type="button" className="igs-btn" onClick={onClose} disabled={busy}>
            Cancel
          </button>
          <button type="button" className="igs-btn igs-btn-primary" onClick={submit} disabled={busy}>
            {busy ? "Locking…" : "Lock worktree"}
          </button>
        </>
      }
    >
      <div style={{ fontSize: 12.5, color: "var(--igs-text-muted)" }}>
        Locked worktrees are protected from <span className="igs-mono">git worktree prune</span> and accidental removal.
      </div>
      <div className="igs-field">
        <label htmlFor="igs-lock-reason">Reason (optional)</label>
        <input
          id="igs-lock-reason"
          className="igs-input"
          autoFocus
          placeholder="FAT in progress on staging gateway"
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          onKeyDown={(e) => e.key === "Enter" && submit()}
        />
      </div>
    </Modal>
  );
};

/* ==================== Main app ==================== */

interface SafetyState {
  response: ActionResponse;
  label: string;
  fn: (force: boolean) => Promise<ActionResponse>;
  opts?: ActionOptions;
  resolve: (ok: boolean) => void;
}

const GitStudioInner: React.FC = () => {
  const [theme, setTheme] = useState<ThemeMode>(initialTheme);
  const [view, setView] = useState<ActiveView>(initialView);
  const [hideMetadata, setHideMetadata] = useState<boolean>(() => storageGet(HIDE_META_KEY) !== "false");
  const [sidebarCollapsed, setSidebarCollapsed] = useState<boolean>(() => storageGet(SIDEBAR_KEY) === "true");
  const [syncOpen, setSyncOpen] = useState(false);

  const [overview, setOverview] = useState<OverviewResponse | null>(null);
  const [overviewError, setOverviewError] = useState<string | null>(null);
  const [activeRepoId, setActiveRepoId] = useState<string>(() => storageGet(REPO_KEY) || "");
  const [status, setStatus] = useState<StatusResponse | null>(null);
  const [statusLoading, setStatusLoading] = useState(false);
  const [branches, setBranches] = useState<BranchInfo[]>([]);
  const [agentWorktrees, setAgentWorktrees] = useState<AgentWorktreeInfo[]>([]);
  const [agentLoading, setAgentLoading] = useState(false);
  const [selectedWtPath, setSelectedWtPath] = useState<string | null>(null);
  const [graphBranch, setGraphBranch] = useState("");
  const [conflictList, setConflictList] = useState<ConflictListResponse | null>(null);
  const [conflictsLoading, setConflictsLoading] = useState(false);
  const [conflictsToken, setConflictsToken] = useState(0);
  const [refreshToken, setRefreshToken] = useState(0);

  const [busyAction, setBusyAction] = useState<string | null>(null);
  const [toasts, setToasts] = useState<ToastMessage[]>([]);
  const [modal, setModal] = useState<ModalRequest | null>(null);
  const [confirm, setConfirm] = useState<ConfirmRequest | null>(null);
  const [safety, setSafety] = useState<SafetyState | null>(null);
  const [safetyBusy, setSafetyBusy] = useState(false);
  const safetyRef = useRef<SafetyState | null>(null);
  safetyRef.current = safety;
  const rootRef = useRef<HTMLDivElement | null>(null);
  // Anything stacked above the Sync hub must swallow Escape before the hub does.
  const stackedRef = useRef(false);
  stackedRef.current = !!(modal || confirm || safety);

  useLayoutEffect(() => applyGatewayHostLayout(rootRef.current), [theme]);

  useEffect(() => storageSet(THEME_KEY, theme), [theme]);
  useEffect(() => {
    if (view === "graph" || view === "changes") storageSet(VIEW_KEY, view);
  }, [view]);
  useEffect(() => storageSet(HIDE_META_KEY, String(hideMetadata)), [hideMetadata]);
  useEffect(() => storageSet(SIDEBAR_KEY, String(sidebarCollapsed)), [sidebarCollapsed]);
  useEffect(() => {
    if (activeRepoId) storageSet(REPO_KEY, activeRepoId);
  }, [activeRepoId]);

  /* ---------- toasts ---------- */
  const toastTimers = useRef<Map<string, number>>(new Map());
  const dismissToast = useCallback((id: string) => {
    setToasts((prev) => prev.filter((t) => t.id !== id));
    const timer = toastTimers.current.get(id);
    if (timer) window.clearTimeout(timer);
    toastTimers.current.delete(id);
  }, []);

  const pushToast = useCallback(
    (tone: ToastMessage["tone"], title: string, detail?: string, rescanned?: boolean) => {
      const id = `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
      setToasts((prev) => [...prev.slice(-4), { id, tone, title, detail, rescanned }]);
      const ttl = tone === "error" ? 9000 : tone === "warning" ? 7000 : 4500;
      toastTimers.current.set(id, window.setTimeout(() => dismissToast(id), ttl));
    },
    [dismissToast]
  );

  useEffect(() => {
    const timers = toastTimers.current;
    return () => timers.forEach((t) => window.clearTimeout(t));
  }, []);

  const toastFn: ToastFn = useCallback((tone, title, detail) => pushToast(tone, title, detail), [pushToast]);

  /* ---------- data loading ---------- */
  const loadOverview = useCallback(async (): Promise<OverviewResponse | null> => {
    try {
      const ov = await gitApi.getOverview();
      setOverview(ov);
      setOverviewError(null);
      return ov;
    } catch (e) {
      setOverviewError(errMsg(e));
      return null;
    }
  }, []);

  useEffect(() => {
    loadOverview();
  }, [loadOverview]);

  // Resolve the active repository against the overview list
  useEffect(() => {
    if (!overview || overview.repos.length === 0) return;
    if (!overview.repos.some((r) => r.id === activeRepoId)) {
      setActiveRepoId(overview.repos[0].id);
    }
  }, [overview, activeRepoId]);

  const activeRepo = useMemo(
    () => overview?.repos.find((r) => r.id === activeRepoId) || null,
    [overview, activeRepoId]
  );
  const initialized = !!activeRepo?.initialized;

  // Status / branches / agent worktrees for the active repo
  useEffect(() => {
    if (!activeRepo || !activeRepo.initialized) {
      setStatus(null);
      setBranches([]);
      setAgentWorktrees([]);
      return;
    }
    let cancelled = false;
    const repoId = activeRepo.id;
    setStatusLoading(true);
    setAgentLoading(true);
    gitApi
      .getStatus(repoId, hideMetadata)
      .then((s) => !cancelled && setStatus(s))
      .catch((e) => !cancelled && pushToast("error", "Failed to read repository status", errMsg(e)))
      .finally(() => !cancelled && setStatusLoading(false));
    gitApi
      .getBranches(repoId)
      .then((b) => !cancelled && setBranches(b))
      .catch(() => !cancelled && setBranches([]));
    loadAgentWorktrees(repoId)
      .then((w) => !cancelled && setAgentWorktrees(w))
      .catch(() => !cancelled && setAgentWorktrees([]))
      .finally(() => !cancelled && setAgentLoading(false));
    return () => {
      cancelled = true;
    };
    // activeRepo object identity changes on every overview reload; key on id + initialized
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeRepo?.id, activeRepo?.initialized, hideMetadata, refreshToken, pushToast]);

  // Clear repo-scoped state when switching repositories
  useEffect(() => {
    setStatus(null);
    setGraphBranch("");
    setSelectedWtPath(null);
    setConflictList(null);
    setView((v) => (v === "worktree-review" || v === "conflicts" ? "graph" : v));
  }, [activeRepoId]);

  // Merge conflicts: read whenever the repo reports a merge in progress or the resolver is open.
  const needConflicts = view === "conflicts" || !!status?.merging || !!status?.hasConflicts;
  useEffect(() => {
    if (!activeRepo || !activeRepo.initialized || !needConflicts) {
      setConflictList(null);
      return;
    }
    let cancelled = false;
    setConflictsLoading(true);
    gitApi
      .getConflicts(activeRepo.id)
      .then((c) => !cancelled && setConflictList(c))
      .catch(() => !cancelled && setConflictList(null))
      .finally(() => !cancelled && setConflictsLoading(false));
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeRepo?.id, activeRepo?.initialized, needConflicts, status, conflictsToken]);

  const refreshAll = useCallback(async () => {
    await loadOverview();
    setRefreshToken((t) => t + 1);
  }, [loadOverview]);

  const manualRefresh = useCallback(async () => {
    setBusyAction("refresh");
    try {
      await refreshAll();
    } finally {
      setBusyAction(null);
    }
  }, [refreshAll]);

  /* ---------- single mutation runner with safety-retry ---------- */
  const handleSuccess = useCallback(
    (label: string, resp: ActionResponse, opts?: ActionOptions) => {
      if (opts?.quiet) {
        opts.onSuccess?.(resp);
        return;
      }
      const title = opts?.successTitle || resp.message || `${label} completed`;
      const detail = opts?.successTitle ? resp.message || resp.detail || undefined : resp.detail || undefined;
      pushToast("success", title, detail && detail !== title ? detail : undefined, resp.rescanned);
      opts?.onSuccess?.(resp);
      refreshAll();
    },
    [pushToast, refreshAll]
  );

  const handleFailure = useCallback(
    (label: string, resp: ActionResponse) => {
      if (resp.code === "INVALID_JSON") {
        pushToast("error", "Invalid JSON. Fix the file and try again.", resp.detail || resp.message);
      } else {
        pushToast("error", resp.message || `${label} failed`, resp.detail || undefined);
      }
      if (resp.rescanned) refreshAll();
    },
    [pushToast, refreshAll]
  );

  /** Merge / promote stopped on conflicts: open the visual resolver instead of an error toast. */
  const handleMergeConflict = useCallback(
    (label: string, resp: ActionResponse) => {
      const paths = resp.blockedPaths || [];
      const detail = paths.length
        ? `${paths.length} file${paths.length === 1 ? "" : "s"} need resolution: ${paths
            .slice(0, 3)
            .map(fileName)
            .join(", ")}${paths.length > 3 ? "…" : ""}`
        : resp.detail || undefined;
      pushToast("warning", resp.message || `${label} stopped on merge conflicts`, detail, resp.rescanned);
      setView("conflicts");
      refreshAll();
    },
    [pushToast, refreshAll]
  );

  const runAction: ActionRunner = useCallback(
    async (label, fn, opts) => {
      setBusyAction(label);
      let resp: ActionResponse;
      try {
        resp = await fn(false);
      } catch (e) {
        setBusyAction(null);
        pushToast("error", `${label} failed`, errMsg(e));
        return false;
      }
      setBusyAction(null);
      if (resp.ok) {
        handleSuccess(label, resp, opts);
        return true;
      }
      if (resp.code === "MERGE_CONFLICT") {
        handleMergeConflict(label, resp);
        return false;
      }
      if (SAFETY_CODES.has(resp.code)) {
        // Pause until the user cancels or forces; the caller's promise resolves afterwards.
        return new Promise<boolean>((resolve) => {
          setSafety({ response: resp, label, fn, opts, resolve });
        });
      }
      handleFailure(label, resp);
      return false;
    },
    [pushToast, handleSuccess, handleFailure, handleMergeConflict]
  );

  const cancelSafety = useCallback(() => {
    const s = safetyRef.current;
    if (!s || safetyBusy) return;
    setSafety(null);
    if (s.response.code.startsWith("WARNING_")) {
      pushToast("info", `${s.label} cancelled`, "No changes were made to the live Gateway.");
    }
    s.resolve(false);
  }, [pushToast, safetyBusy]);

  const forceSafety = useCallback(async () => {
    const s = safetyRef.current;
    if (!s || !canOverride(s.response)) return;
    let blocked: ActionResponse | null = null;
    setSafetyBusy(true);
    setBusyAction(s.label);
    try {
      const resp = await s.fn(true);
      if (resp.ok) {
        handleSuccess(s.label, resp, s.opts);
        s.resolve(true);
      } else if (resp.code === "MERGE_CONFLICT") {
        handleMergeConflict(s.label, resp);
        s.resolve(false);
      } else if (SAFETY_CODES.has(resp.code) && !canOverride(resp)) {
        blocked = resp;
      } else {
        handleFailure(s.label, resp);
        s.resolve(false);
      }
    } catch (e) {
      pushToast("error", `${s.label} failed`, errMsg(e));
      s.resolve(false);
    } finally {
      setSafetyBusy(false);
      setBusyAction(null);
      setSafety(blocked ? { ...s, response: blocked } : null);
    }
  }, [handleSuccess, handleFailure, handleMergeConflict, pushToast]);

  /* ---------- workbench actions ---------- */
  const repoId = activeRepo?.id || "";

  const doRescan = () =>
    runAction("Rescan Gateway", () => gitApi.rescanGateway(repoId), { successTitle: "Gateway rescan triggered" });

  const openWorktree = useCallback((path: string) => {
    setSelectedWtPath(path);
    setView("worktree-review");
  }, []);

  const goGraph = useCallback(() => setView("graph"), []);

  const filterBranch = useCallback((name: string) => {
    setGraphBranch(name);
    setView("graph");
  }, []);

  const switchBranch = (b: BranchInfo) =>
    runAction(`Checkout ${b.name}`, (force) => gitApi.checkoutBranch(repoId, b.name, force), {
      successTitle: `Switched live Gateway to ${b.name}`,
    });

  /** Commits staged changes; when nothing is staged, stages every change first. */
  const quickCommit = async (message: string): Promise<boolean> => {
    if (!status) return false;
    if (!status.files.some((f) => f.staged)) {
      let paths: string[];
      try {
        paths = (await gitApi.getStatus(repoId, false)).files.map((f) => f.path);
      } catch (e) {
        pushToast("error", "Could not read changes to stage", errMsg(e));
        return false;
      }
      if (paths.length === 0) return false;
      const staged = await runAction(
        `Stage ${paths.length} file${paths.length === 1 ? "" : "s"}`,
        (force) => gitApi.stage(repoId, paths, force),
        { quiet: true }
      );
      if (!staged) return false;
    }
    return runAction("Commit", (force) => gitApi.commit(repoId, message, false, force), { successTitle: "Committed" });
  };

  const openModal = useCallback((req: ModalRequest) => setModal(req), []);
  const openConfirm = useCallback((req: ConfirmRequest) => setConfirm(req), []);
  const closeModal = useCallback(() => {
    // While a safety prompt is stacked on top, Escape must only close that prompt.
    if (safetyRef.current) return;
    setModal(null);
  }, []);
  const closeSync = useCallback(() => {
    if (stackedRef.current) return;
    setSyncOpen(false);
  }, []);

  /* ---------- keyboard shortcuts ---------- */
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (!e.altKey || e.ctrlKey || e.metaKey) return;
      if (modal || confirm || safety || syncOpen) return;
      const go = (fn: () => void) => {
        e.preventDefault();
        fn();
      };
      switch (e.code) {
        case "Digit1":
          if (initialized) go(() => setView("graph"));
          break;
        case "Digit2":
          if (initialized) go(() => setView("changes"));
          break;
        case "KeyS":
          if (initialized) go(() => setSyncOpen(true));
          break;
        case "KeyE":
          if (initialized) go(() => setSidebarCollapsed((c) => !c));
          break;
        case "KeyR":
          go(() => manualRefresh());
          break;
        case "KeyT":
          go(() => setTheme((t) => (t === "dark" ? "light" : "dark")));
          break;
        case "KeyB":
          if (initialized) go(() => setModal({ kind: "newBranch" }));
          break;
        case "KeyW":
          if (initialized) go(() => setModal({ kind: "newWorktree" }));
          break;
        case "KeyC":
          if (initialized) go(() => setModal({ kind: "claimWorktree" }));
          break;
        default:
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [modal, confirm, safety, syncOpen, initialized, manualRefresh]);

  /* ---------- render ---------- */
  const busy = busyAction !== null;
  const currentBranch = status?.branch || activeRepo?.branch || "";
  const selectedInfo = agentWorktrees.find((a) => a.worktree.path === selectedWtPath) || null;

  const renderMain = () => {
    if (!activeRepo) return null;
    switch (view) {
      case "conflicts":
        return (
          <ConflictResolverView
            repoId={repoId}
            currentBranch={currentBranch}
            conflicts={conflictList}
            loading={conflictsLoading}
            busy={busy}
            onAction={runAction}
            onConfirm={openConfirm}
            onReload={() => setConflictsToken((t) => t + 1)}
            onBack={goGraph}
            onFinished={goGraph}
          />
        );
      case "changes":
        return (
          <ChangesView
            key={repoId}
            repoId={repoId}
            status={status}
            statusLoading={statusLoading}
            hideMetadata={hideMetadata}
            onToggleHideMetadata={setHideMetadata}
            refreshToken={refreshToken}
            busy={busy}
            onAction={runAction}
            onConfirm={openConfirm}
            onBack={goGraph}
          />
        );
      case "worktree-review":
        if (!selectedInfo) {
          return (
            <div className="igs-empty-pane">
              {agentLoading ? (
                <>
                  <IconRefresh size={20} className="igs-spin" />
                  <span>Loading worktree…</span>
                </>
              ) : (
                <>
                  <IconWorktree size={22} />
                  <span>This worktree no longer exists — it may have been merged, cleaned up or removed.</span>
                  <button type="button" className="igs-btn igs-btn-sm" onClick={goGraph}>
                    <IconArrowLeft size={12} /> Commit tree
                  </button>
                </>
              )}
            </div>
          );
        }
        return (
          <AgentWorktreeReview
            repoId={repoId}
            info={selectedInfo}
            currentBranch={currentBranch}
            refreshToken={refreshToken}
            busy={busy}
            onAction={runAction}
            onConfirm={openConfirm}
            onOpenModal={openModal}
            onToast={toastFn}
            onBack={goGraph}
            onRemoved={goGraph}
          />
        );
      default:
        return (
          <CommitGraphView
            repoId={repoId}
            branches={branches}
            currentBranch={currentBranch}
            branchFilter={graphBranch}
            onBranchFilterChange={setGraphBranch}
            refreshToken={refreshToken}
            busy={busy}
            onAction={runAction}
            onConfirm={openConfirm}
            onOpenModal={openModal}
            onToast={toastFn}
          />
        );
    }
  };

  const renderBody = () => {
    if (!overview) {
      if (overviewError) {
        return (
          <div className="igs-empty-center">
            <div className="igs-error-card">
              <h2 className="igs-onboarding-title" style={{ display: "flex", alignItems: "center", gap: 8 }}>
                <span style={{ color: "var(--igs-danger)" }}>
                  <IconAlert size={18} />
                </span>
                Cannot reach Git Studio API
              </h2>
              <p className="igs-onboarding-desc">
                The Gateway did not answer <span>/data/git-studio/api/overview</span>. Check that
                the module is running and that your session has Gateway admin permissions.
              </p>
              <pre className="igs-inspector-body">{overviewError}</pre>
              <button type="button" className="igs-btn igs-btn-primary" onClick={() => loadOverview()}>
                <IconRefresh size={13} /> Retry
              </button>
            </div>
          </div>
        );
      }
      return (
        <div className="igs-empty-pane">
          <IconRefresh size={22} className="igs-spin" />
          <span>Connecting to Ignition Gateway…</span>
        </div>
      );
    }
    if (overview.repos.length === 0) {
      return (
        <div className="igs-empty-pane">
          <IconGitBranch size={22} />
          <span>No repositories are configured on this Gateway.</span>
        </div>
      );
    }
    if (!activeRepo) {
      return (
        <div className="igs-empty-pane">
          <IconRefresh size={22} className="igs-spin" />
        </div>
      );
    }
    if (!activeRepo.initialized) {
      return (
        <EmptyRepoOnboarding
          repo={activeRepo}
          busy={busy}
          onInitRepo={(defaultBranch) =>
            runAction("Initialize repository", () => gitApi.initRepo(activeRepo.id, defaultBranch), {
              successTitle: `Initialized Git repository for ${activeRepo.label}`,
            })
          }
        />
      );
    }
    return (
      <div className="igs-body">
        {!sidebarCollapsed && (
          <Sidebar
            overview={overview}
            status={status}
            branches={branches}
            agentWorktrees={agentWorktrees}
            agentLoading={agentLoading}
            view={view}
            selectedWorktreePath={selectedWtPath}
            graphBranch={graphBranch}
            busy={busy}
            conflictCount={conflictList?.conflicts.length ?? 0}
            merging={!!(conflictList?.merging || status?.merging)}
            onOpenConflicts={() => setView("conflicts")}
            onOpenChanges={() => setView("changes")}
            onOpenWorktree={openWorktree}
            onFilterBranch={filterBranch}
            onClaim={() => setModal({ kind: "claimWorktree" })}
            onConnectAgent={() => setModal({ kind: "connectAgent" })}
            onNewBranch={() => setModal({ kind: "newBranch" })}
            onSwitchBranch={switchBranch}
            onQuickCommit={quickCommit}
          />
        )}
        <main className="igs-main">{renderMain()}</main>
      </div>
    );
  };

  return (
    <div ref={rootRef} className={`igs-root igs-theme-${theme}`} data-igs-version={APP_VERSION}>
      <TopBar
        overview={overview}
        activeRepo={activeRepo}
        status={status}
        theme={theme}
        busyAction={busyAction}
        sidebarCollapsed={sidebarCollapsed}
        onToggleSidebar={() => setSidebarCollapsed((c) => !c)}
        onSelectRepo={(id) => setActiveRepoId(id)}
        onToggleTheme={() => setTheme((t) => (t === "dark" ? "light" : "dark"))}
        onOpenSync={() => setSyncOpen(true)}
        onRescan={doRescan}
        onRefresh={manualRefresh}
      />

      {renderBody()}

      {/* Modals (hidden — not unmounted — while a safety prompt is stacked on top) */}
      <div style={safety ? { display: "none" } : undefined}>
        {syncOpen && initialized && (
          <SyncRemotesModal
            repoId={repoId}
            overview={overview}
            activeRepo={activeRepo}
            status={status}
            branches={branches}
            refreshToken={refreshToken}
            busy={busy}
            onAction={runAction}
            onConfirm={openConfirm}
            onOpenModal={openModal}
            onRescan={doRescan}
            onClose={closeSync}
          />
        )}
        {modal?.kind === "newBranch" && (
          <NewBranchModal
            startPoint={modal.startPoint}
            branches={branches}
            busy={busy}
            onClose={closeModal}
            onSubmit={(name, startPoint, checkout) =>
              runAction(`Create branch ${name}`, (force) => gitApi.createBranch(repoId, name, startPoint, checkout, force), {
                successTitle: checkout ? `Switched to new branch ${name}` : `Created branch ${name}`,
              })
            }
          />
        )}
        {modal?.kind === "newWorktree" && (
          <NewWorktreeModal
            startPoint={modal.startPoint}
            branch={modal.branch}
            branches={branches}
            baseDir={overview?.worktreesBaseDir || ""}
            busy={busy}
            onClose={closeModal}
            onSubmit={(p) =>
              runAction(`Create worktree ${p.name}`, () => gitApi.addWorktree(repoId, p), {
                successTitle: `Worktree ${p.name} created`,
              })
            }
          />
        )}
        {modal?.kind === "newTag" && (
          <NewTagModal
            target={modal.target}
            busy={busy}
            onClose={closeModal}
            onSubmit={(name, message) =>
              runAction(`Create tag ${name}`, () => gitApi.createTag(repoId, name, modal.target, message), {
                successTitle: `Tag ${name} created`,
              })
            }
          />
        )}
        {modal?.kind === "addRemote" && (
          <AddRemoteModal
            existingNames={modal.existingNames || []}
            busy={busy}
            onClose={closeModal}
            onSubmit={(p) => runAction(`Add remote ${p.name}`, () => gitApi.addRemote(repoId, p), { successTitle: `Remote ${p.name} added` })}
          />
        )}
        {modal?.kind === "lockWorktree" && (
          <LockWorktreeModal
            worktree={modal.worktree}
            busy={busy}
            onClose={closeModal}
            onSubmit={(reason) =>
              runAction(`Lock ${modal.worktree.name}`, () => gitApi.lockWorktree(repoId, modal.worktree.path, reason), {
                successTitle: `Worktree ${modal.worktree.name} locked`,
              })
            }
          />
        )}
        {modal?.kind === "claimWorktree" && (
          <ClaimWorktreeModal
            branches={branches}
            currentBranch={currentBranch}
            baseRef={modal.baseRef}
            busy={busy}
            onClose={closeModal}
            onSubmit={async (p) => {
              const claimed: { path: string | null } = { path: null };
              const ok = await runAction(
                `Claim worktree for ${p.agentName}`,
                async () => {
                  const resp = await gitApi.claimAgentWorktree({ repoId, ...p });
                  claimed.path = resp.worktree ? resp.worktree.worktree.path : null;
                  return claimToAction(resp);
                },
                { successTitle: `${p.agentName} claimed “${p.task}”` }
              );
              if (ok && claimed.path) openWorktree(claimed.path);
              return ok;
            }}
          />
        )}
        {modal?.kind === "connectAgent" && <ConnectAgentModal repoId={repoId} onClose={closeModal} />}
      </div>

      {confirm && <ConfirmModal req={confirm} onClose={() => setConfirm(null)} />}

      {safety && (
        <SafetyWarningModal
          response={safety.response}
          actionLabel={safety.label}
          busy={safetyBusy}
          onCancel={cancelSafety}
          onForceProceed={canOverride(safety.response) ? forceSafety : undefined}
        />
      )}

      <ToastStack toasts={toasts} onDismiss={dismissToast} />
    </div>
  );
};

/**
 * Ignition 8.3 Gateway WebUI entry component (Constants.WEB_UI_COMPONENT_NAME = "GitStudioApp").
 * Props passed by the Gateway page host are accepted but not required.
 */
export const GitStudioApp: React.FC<Record<string, unknown>> = () => (
  <GitStudioErrorBoundary>
    <GitStudioInner />
  </GitStudioErrorBoundary>
);

export default GitStudioApp;
