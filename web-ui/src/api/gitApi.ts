import {
  ActionResponse,
  AgentClaimResponse,
  AgentManifestResponse,
  AgentWorktreeInfo,
  AgentWorktreeStatus,
  BranchInfo,
  CommitDetailResponse,
  ConflictListResponse,
  ConflictStrategy,
  DiffResponse,
  GraphResponse,
  KnownHostEntry,
  MergePreviewResult,
  OverviewResponse,
  RemoteInfo,
  StashEntry,
  PromoteMode,
  PrLinkInfo,
  SemanticDiffResponse,
  SshKeyInfo,
  StatusResponse,
  ValidationReport,
  VisualPreviewResponse,
  WorktreeInfo,
  WorktreeResourceInfo,
} from "../types/git";

const API_BASE = "/data/git-studio/api";
const SESSION_URL = "/data/app/session";

export interface MockApiHandler {
  get<T>(path: string, params?: Record<string, string | number | boolean | undefined | null>): Promise<T>;
  post<T>(path: string, body: Record<string, unknown>): Promise<T>;
}

declare global {
  interface Window {
    __IGS_MOCK_API__?: MockApiHandler;
  }
}

let cachedCsrfToken: string | null = null;
let csrfInflight: Promise<string | null> | null = null;

async function fetchCsrfToken(forceRefresh = false): Promise<string | null> {
  if (!forceRefresh && cachedCsrfToken) {
    return cachedCsrfToken;
  }
  if (!forceRefresh && csrfInflight) {
    return csrfInflight;
  }

  csrfInflight = (async () => {
    try {
      const resp = await fetch(SESSION_URL, {
        method: "GET",
        credentials: "same-origin",
        headers: {
          Accept: "application/json",
        },
      });
      if (!resp.ok) {
        return null;
      }
      const data = await resp.json();
      const token =
        (data && typeof data.csrfToken === "string" && data.csrfToken) ||
        (data && data.session && typeof data.session.csrfToken === "string" && data.session.csrfToken) ||
        null;
      cachedCsrfToken = token;
      return token;
    } catch {
      return null;
    } finally {
      csrfInflight = null;
    }
  })();

  return csrfInflight;
}

function buildUrl(
  path: string,
  params?: Record<string, string | number | boolean | undefined | null>
): string {
  const qs = new URLSearchParams();
  if (params) {
    Object.entries(params).forEach(([k, v]) => {
      if (v !== undefined && v !== null && v !== "") {
        qs.set(k, String(v));
      }
    });
  }
  const query = qs.toString();
  return `${API_BASE}${path}${query ? `?${query}` : ""}`;
}

async function parseErrorMessage(resp: Response): Promise<string> {
  try {
    const text = await resp.text();
    if (!text) return `HTTP ${resp.status} ${resp.statusText}`;
    try {
      const parsed = JSON.parse(text);
      if (parsed && typeof parsed.message === "string") {
        return parsed.message;
      }
      if (parsed && typeof parsed.error === "string") {
        return parsed.error;
      }
    } catch {
      // fall through
    }
    return text.slice(0, 300);
  } catch {
    return `HTTP ${resp.status} ${resp.statusText}`;
  }
}

async function apiGet<T>(
  path: string,
  params?: Record<string, string | number | boolean | undefined | null>
): Promise<T> {
  if (typeof window !== "undefined" && window.__IGS_MOCK_API__) {
    return window.__IGS_MOCK_API__.get<T>(path, params);
  }

  const resp = await fetch(buildUrl(path, params), {
    method: "GET",
    credentials: "same-origin",
    headers: {
      Accept: "application/json",
    },
  });

  if (!resp.ok) {
    throw new Error(await parseErrorMessage(resp));
  }
  return (await resp.json()) as T;
}

async function apiPost<T = ActionResponse>(
  path: string,
  body: Record<string, unknown>
): Promise<T> {
  if (typeof window !== "undefined" && window.__IGS_MOCK_API__) {
    return window.__IGS_MOCK_API__.post<T>(path, body);
  }

  const doPost = async (token: string | null): Promise<Response> => {
    const headers: Record<string, string> = {
      "Content-Type": "application/json",
      Accept: "application/json",
    };
    if (token) {
      headers["X-CSRF-Token"] = token;
    }
    return fetch(`${API_BASE}${path}`, {
      method: "POST",
      credentials: "same-origin",
      headers,
      body: JSON.stringify(body),
    });
  };

  let token = await fetchCsrfToken(false);
  let resp = await doPost(token);

  if (resp.status === 403) {
    // Explicit policy / ownership / self-approval denials cannot be fixed by retrying with a fresh CSRF token.
    const denial = await resp.clone().json().catch(() => null);
    const code = denial && typeof denial.code === "string" ? denial.code : "";
    if (
      code === "RBAC_DENIED" ||
      code === "WORKTREE_OWNERSHIP_DENIED" ||
      code === "SELF_APPROVAL_DENIED"
    ) {
      return denial as T;
    }
    token = await fetchCsrfToken(true);
    resp = await doPost(token);
  }

  if (!resp.ok) {
    // Allow structured ActionResponse on 400, 403, 409, 413 and 500 (e.g. PROMOTE_ROLLED_BACK).
    try {
      const data = await resp.json();
      if (data && typeof data.ok === "boolean" && typeof data.code === "string") {
        return data as T;
      }
      const msg = (data && (data.message || data.error)) || `HTTP ${resp.status}`;
      throw new Error(String(msg));
    } catch (e) {
      if (e instanceof Error && !(e instanceof SyntaxError) && e.message) {
        throw e;
      }
      throw new Error(`Request failed (HTTP ${resp.status})`);
    }
  }

  return (await resp.json()) as T;
}

export const gitApi = {
  // GET routes
  getOverview: (): Promise<OverviewResponse> => apiGet<OverviewResponse>("/overview"),

  getStatus: (repoId: string, hideMetadata: boolean): Promise<StatusResponse> =>
    apiGet<StatusResponse>("/status", { repoId, hideMetadata }),

  getGraph: (
    repoId: string,
    options?: { limit?: number; branch?: string; search?: string }
  ): Promise<GraphResponse> =>
    apiGet<GraphResponse>("/graph", {
      repoId,
      limit: options?.limit ?? 150,
      branch: options?.branch || undefined,
      search: options?.search || undefined,
    }),

  getCommitDetail: (repoId: string, sha: string): Promise<CommitDetailResponse> =>
    apiGet<CommitDetailResponse>(`/commit/${encodeURIComponent(sha)}`, { repoId }),

  getBranches: (repoId: string): Promise<BranchInfo[]> =>
    apiGet<BranchInfo[]>("/branches", { repoId }),

  getWorktrees: (repoId: string): Promise<WorktreeInfo[]> =>
    apiGet<WorktreeInfo[]>("/worktrees", { repoId }),

  getWorktreeResources: (
    repoId: string,
    worktreePath: string
  ): Promise<WorktreeResourceInfo[]> =>
    apiGet<WorktreeResourceInfo[]>("/worktrees/resources", { repoId, worktreePath }),

  getDiff: (params: {
    repoId: string;
    path: string;
    staged?: boolean;
    commitSha?: string;
    worktreePath?: string;
  }): Promise<DiffResponse> =>
    apiGet<DiffResponse>("/diff", {
      repoId: params.repoId,
      path: params.path,
      staged: params.staged ? "true" : undefined,
      commitSha: params.commitSha || undefined,
      worktreePath: params.worktreePath || undefined,
    }),

  getStashes: (repoId: string): Promise<StashEntry[]> =>
    apiGet<StashEntry[]>("/stashes", { repoId }),

  getRemotes: (repoId: string): Promise<RemoteInfo[]> =>
    apiGet<RemoteInfo[]>("/remotes", { repoId }),

  // POST routes
  initRepo: (repoId: string, defaultBranch = "main"): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/repo/init", { repoId, defaultBranch }),

  stage: (repoId: string, paths: string[], force = false): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/stage", { repoId, paths, force }),

  unstage: (repoId: string, paths: string[]): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/unstage", { repoId, paths }),

  discard: (repoId: string, paths: string[], force = false): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/discard", { repoId, paths, force }),

  commit: (
    repoId: string,
    message: string,
    amend = false,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/commit", { repoId, message, amend, force }),

  createBranch: (
    repoId: string,
    name: string,
    startPoint?: string,
    checkout = true,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/branch/create", {
      repoId,
      name,
      startPoint: startPoint || undefined,
      checkout,
      force,
    }),

  checkoutBranch: (
    repoId: string,
    branch: string,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/branch/checkout", { repoId, branch, name: branch, force }),

  deleteBranch: (
    repoId: string,
    name: string,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/branch/delete", { repoId, name, branch: name, force }),

  mergeBranch: (
    repoId: string,
    sourceBranch: string,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/branch/merge", {
      repoId,
      sourceBranch,
      branch: sourceBranch,
      name: sourceBranch,
      force,
    }),

  cherryPick: (
    repoId: string,
    sha: string,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/commit/cherry-pick", { repoId, sha, commitSha: sha, force }),

  revertCommit: (
    repoId: string,
    sha: string,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/commit/revert", { repoId, sha, commitSha: sha, force }),

  createTag: (
    repoId: string,
    name: string,
    target: string,
    message?: string
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/tag/create", {
      repoId,
      name,
      target,
      sha: target,
      message: message || undefined,
    }),

  addWorktree: (
    repoId: string,
    params: {
      name: string;
      branch?: string;
      startPoint?: string;
      createBranch?: boolean;
    }
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/worktree/add", { repoId, ...params }),

  removeWorktree: (
    repoId: string,
    worktreePath: string,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/worktree/remove", {
      repoId,
      path: worktreePath,
      worktreePath,
      force,
    }),

  lockWorktree: (
    repoId: string,
    worktreePath: string,
    reason?: string
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/worktree/lock", {
      repoId,
      path: worktreePath,
      worktreePath,
      reason: reason || undefined,
    }),

  unlockWorktree: (repoId: string, worktreePath: string): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/worktree/unlock", {
      repoId,
      path: worktreePath,
      worktreePath,
    }),

  pruneWorktrees: (repoId: string): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/worktree/prune", { repoId }),

  importWorktreeResource: (
    repoId: string,
    worktreePath: string,
    relativePath: string,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/worktree/import-resource", {
      repoId,
      worktreePath,
      relativePath,
      force,
    }),

  stashPush: (
    repoId: string,
    message: string,
    includeUntracked = true,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/stash/push", {
      repoId,
      message,
      includeUntracked,
      force,
    }),

  stashPop: (
    repoId: string,
    ref: string,
    index: number,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/stash/pop", { repoId, ref, index, force }),

  stashDrop: (repoId: string, ref: string, index: number): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/stash/drop", { repoId, ref, index }),

  addRemote: (
    repoId: string,
    params: { name: string; url: string; username?: string; token?: string; sshKeyId?: string }
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/remote/add", {
      repoId,
      name: params.name,
      url: params.url,
      username: params.username || undefined,
      token: params.token || undefined,
      sshKeyId: params.sshKeyId || undefined,
    }),

  removeRemote: (repoId: string, name: string): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/remote/remove", { repoId, name }),

  fetchRemote: (repoId: string, remote?: string): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/remote/fetch", { repoId, remote: remote || undefined }),

  pullRemote: (
    repoId: string,
    remote?: string,
    branch?: string,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/remote/pull", {
      repoId,
      remote: remote || undefined,
      branch: branch || undefined,
      force,
    }),

  pushRemote: (
    repoId: string,
    remote?: string,
    branch?: string,
    { force = false, forceWithLease = false, setUpstream = false }: {
      force?: boolean;
      forceWithLease?: boolean;
      setUpstream?: boolean;
    } = {}
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/remote/push", {
      repoId,
      remote: remote || undefined,
      branch: branch || undefined,
      force,
      forceWithLease,
      setUpstream,
    }),

  rescanGateway: (repoId: string): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/rescan", { repoId }),

  restoreCommitFile: (
    repoId: string,
    sha: string,
    path: string,
    force = false
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/commit/restore-file", { repoId, sha, path, force }),

  /* ---------- AI agent worktrees ---------- */

  getAgentManifest: (): Promise<AgentManifestResponse> =>
    apiGet<AgentManifestResponse>("/agent/manifest"),

  getAgentWorktrees: (repoId: string): Promise<AgentWorktreeInfo[]> =>
    apiGet<AgentWorktreeInfo[]>("/agent/worktrees", { repoId }),

  claimAgentWorktree: (params: {
    repoId: string;
    agentName: string;
    task: string;
    name?: string;
    branch?: string;
    baseRef?: string;
  }): Promise<AgentClaimResponse> =>
    apiPost<AgentClaimResponse>("/agent/worktree/claim", {
      repoId: params.repoId,
      agentName: params.agentName,
      task: params.task,
      name: params.name || undefined,
      branch: params.branch || undefined,
      baseRef: params.baseRef || undefined,
    }),

  setAgentWorktreeStatus: (
    repoId: string,
    worktreePath: string,
    status: AgentWorktreeStatus,
    note?: string
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/agent/worktree/status", {
      repoId,
      worktreePath,
      status,
      note: note || undefined,
    }),

  commitAgentWorktree: (
    repoId: string,
    worktreePath: string,
    message: string,
    options?: { authorName?: string; authorEmail?: string; markReady?: boolean; forceSensitive?: boolean }
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/agent/worktree/commit", {
      repoId,
      worktreePath,
      message,
      authorName: options?.authorName || undefined,
      authorEmail: options?.authorEmail || undefined,
      markReady: options?.markReady ?? false,
      forceSensitive: options?.forceSensitive ?? false,
    }),

  validateWorktree: (repoId: string, worktreePath: string): Promise<ValidationReport> =>
    apiGet<ValidationReport>("/agent/worktree/validate", { repoId, worktreePath }),

  getMergePreview: (repoId: string, worktreePath: string): Promise<MergePreviewResult> =>
    apiGet<MergePreviewResult>("/agent/worktree/merge-preview", { repoId, worktreePath }),

  renewAgentLease: (repoId: string, worktreePath: string): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/agent/worktree/renew-lease", { repoId, worktreePath }),

  approveAgentWorktree: (
    repoId: string,
    worktreePath: string,
    expectedSha: string
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/agent/worktree/approve", { repoId, worktreePath, expectedSha }),

  promoteAgentWorktree: (
    repoId: string,
    worktreePath: string,
    mode: PromoteMode,
    cleanup = false,
    force = false,
    expectedSha?: string
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/agent/worktree/promote", {
      repoId,
      worktreePath,
      mode,
      cleanup,
      force,
      expectedSha: expectedSha || undefined,
    }),

  /* ---------- v0.3: merge conflicts ---------- */

  getConflicts: (repoId: string): Promise<ConflictListResponse> =>
    apiGet<ConflictListResponse>("/conflicts", { repoId }),

  resolveConflict: (
    repoId: string,
    path: string,
    strategy: ConflictStrategy,
    content?: string
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/conflicts/resolve", {
      repoId,
      path,
      strategy,
      content: strategy === "MANUAL" ? content ?? "" : undefined,
    }),

  completeMerge: (repoId: string, message?: string, force = false): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/conflicts/complete", { repoId, message: message || undefined, force }),

  abortMerge: (repoId: string, force = false): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/conflicts/abort", { repoId, force }),

  /* ---------- v0.3: SSH keys ---------- */

  getSshKeys: (): Promise<SshKeyInfo[]> => apiGet<SshKeyInfo[]>("/ssh/keys"),

  generateSshKey: (label: string, passphrase?: string): Promise<SshKeyInfo> =>
    apiPost<SshKeyInfo>("/ssh/generate", { label, passphrase: passphrase || undefined }),

  importSshKey: (label: string, privateKey: string, passphrase?: string): Promise<SshKeyInfo> =>
    apiPost<SshKeyInfo>("/ssh/import", { label, privateKey, passphrase: passphrase || undefined }),

  deleteSshKey: (id: string): Promise<ActionResponse> => apiPost<ActionResponse>("/ssh/delete", { id }),

  getKnownHosts: (): Promise<KnownHostEntry[]> => apiGet<KnownHostEntry[]>("/ssh/known-hosts"),

  addKnownHost: (host: string, keyType: string, keyBase64: string): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/ssh/known-hosts/add", { host, keyType, keyBase64 }),

  removeKnownHost: (host: string): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/ssh/known-hosts/remove", { host }),

  /* ---------- v0.3: semantic diff & PR links ---------- */

  getSemanticDiff: (params: {
    repoId: string;
    path: string;
    staged?: boolean;
    commitSha?: string;
    worktreePath?: string;
  }): Promise<SemanticDiffResponse> =>
    apiGet<SemanticDiffResponse>("/diff/semantic", {
      repoId: params.repoId,
      path: params.path,
      staged: params.staged ? "true" : undefined,
      commitSha: params.commitSha || undefined,
      worktreePath: params.worktreePath || undefined,
    }),

  getPrLink: (repoId: string, branch: string, baseBranch?: string | null, remote?: string): Promise<PrLinkInfo> =>
    apiGet<PrLinkInfo>("/pr/link", {
      repoId,
      branch,
      baseBranch: baseBranch || undefined,
      remote: remote || undefined,
    }),

  /* ---------- v0.5: visual Perspective previews ---------- */

  listVisualPreviews: (
    repoId: string,
    worktreePath: string,
    resourcePath?: string
  ): Promise<VisualPreviewResponse> =>
    apiGet<VisualPreviewResponse>("/agent/worktree/previews", {
      repoId,
      worktreePath,
      resourcePath: resourcePath || undefined,
    }),

  visualPreviewImageUrl: (
    repoId: string,
    worktreePath: string,
    id: string,
    kind: "before" | "after" | "diff"
  ): string =>
    buildUrl("/agent/worktree/preview-image", {
      repoId,
      worktreePath,
      id,
      kind,
    }),

  deleteVisualPreview: (
    repoId: string,
    worktreePath: string,
    id?: string,
    expectedHeadSha?: string
  ): Promise<ActionResponse> =>
    apiPost<ActionResponse>("/agent/worktree/preview/delete", {
      repoId,
      worktreePath,
      id: id || undefined,
      expectedHeadSha: expectedHeadSha || undefined,
    }),
};
