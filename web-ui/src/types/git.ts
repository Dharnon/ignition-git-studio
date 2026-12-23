export type EngineType = "NATIVE_CLI" | "JGIT_EMBEDDED" | string;

export interface EngineCapabilities {
  engineType: EngineType;
  gitVersion: string;
  worktreesSupported: boolean;
  nativeCliAvailable: boolean;
  notes: string;
}

export interface RepoSummary {
  id: string;
  label: string;
  kind: "GATEWAY_DATA" | "PROJECT" | string;
  path: string;
  initialized: boolean;
  branch: string;
  headSha: string;
  detachedHead: boolean;
  stagedCount: number;
  unstagedCount: number;
  untrackedCount: number;
  ahead: number;
  behind: number;
  worktreeCount: number;
  hasGitignore: boolean;
  hasSensitiveTracked: boolean;
}

export interface DesignerSessionInfo {
  sessionId: string;
  username: string;
  projectName: string;
  remoteAddress: string;
}

export interface OverviewResponse {
  gatewayName: string;
  ignitionVersion: string;
  activeDeploymentMode: string;
  protectedMode: boolean;
  engine: EngineCapabilities;
  repos: RepoSummary[];
  activeDesigners: DesignerSessionInfo[];
  worktreesBaseDir: string;
}

export type FileStatus =
  | "ADDED"
  | "MODIFIED"
  | "DELETED"
  | "RENAMED"
  | "UNTRACKED"
  | "CONFLICT"
  | string;

export type ResourceScope =
  | "PROJECT"
  | "CONFIG_CORE"
  | "CONFIG_MODE"
  | "CONFIG_LOCAL"
  | "OTHER"
  | string;

export interface FileChange {
  path: string;
  oldPath: string | null;
  status: FileStatus;
  staged: boolean;
  metadataOnly: boolean;
  sensitive: boolean;
  sensitiveReason: string | null;
  resourceKey: string;
  resourceCategory: string;
  resourceDisplayName: string;
  scope: ResourceScope;
}

export interface ResourceGroup {
  key: string;
  category: string;
  displayName: string;
  scope: ResourceScope;
  totalFiles: number;
  payloadFiles: number;
  metadataOnly: boolean;
  hasSensitive: boolean;
  hasStaged: boolean;
  hasUnstaged: boolean;
  files: FileChange[];
}

export interface StatusResponse {
  repoId: string;
  initialized: boolean;
  branch: string;
  headSha: string;
  detachedHead: boolean;
  upstream: string | null;
  ahead: number;
  behind: number;
  merging: boolean;
  hasConflicts: boolean;
  hasGitignore: boolean;
  protectedMode: boolean;
  hiddenMetadataCount: number;
  sensitiveWarnings: string[];
  files: FileChange[];
  groups: ResourceGroup[];
  activeDesignerCount: number;
}

export type RefBadgeType =
  | "HEAD"
  | "LOCAL_BRANCH"
  | "REMOTE_BRANCH"
  | "TAG"
  | "WORKTREE"
  | string;

export interface RefBadge {
  name: string;
  type: RefBadgeType;
  worktreePath: string | null;
  locked: boolean;
}

export interface CommitInfo {
  sha: string;
  shortSha: string;
  parentShas: string[];
  authorName: string;
  authorEmail: string;
  authorEpochSeconds: number;
  subject: string;
  body: string | null;
  refs: RefBadge[];
}

export type GraphEdgeType = "PASS" | "BRANCH" | "MERGE" | string;

export interface GraphEdge {
  fromLane: number;
  toLane: number;
  colorIndex: number;
  merge: boolean;
  type: GraphEdgeType;
}

export interface GraphRow {
  commit: CommitInfo;
  lane: number;
  colorIndex: number;
  laneCount: number;
  head: boolean;
  mergeCommit: boolean;
  edgesAbove: GraphEdge[];
  edgesBelow: GraphEdge[];
}

export interface GraphResponse {
  repoId: string;
  headSha: string;
  currentBranch: string;
  maxLanes: number;
  totalCommits: number;
  rows: GraphRow[];
}

export interface BranchInfo {
  name: string;
  fullName: string;
  sha: string;
  shortSha: string;
  remote: boolean;
  current: boolean;
  upstream: string | null;
  ahead: number;
  behind: number;
  lastCommitSubject: string;
  lastCommitEpochSeconds: number;
  checkedOutWorktreePath: string | null;
}

export interface WorktreeInfo {
  name: string;
  path: string;
  branch: string;
  headSha: string;
  shortSha: string;
  main: boolean;
  detached: boolean;
  locked: boolean;
  lockReason: string | null;
  prunable: boolean;
  dirtyCount: number;
}

export type LiveComparisonStatus =
  | "SAME"
  | "MODIFIED"
  | "ONLY_IN_WORKTREE"
  | "ONLY_IN_LIVE"
  | string;

export interface WorktreeResourceInfo {
  key: string;
  category: string;
  displayName: string;
  scope: ResourceScope;
  relativePath: string;
  fileCount: number;
  liveComparison: LiveComparisonStatus;
}

export type DiffLineKind = "CONTEXT" | "ADD" | "DELETE" | "HUNK" | "HEADER" | string;

export interface DiffLine {
  kind: DiffLineKind;
  oldLineNumber: number | null;
  newLineNumber: number | null;
  text: string;
  inlineSpansJson: string | null;
}

export interface InlineSpan {
  start: number;
  end: number;
}

export interface DiffResponse {
  repoId: string;
  path: string;
  oldLabel: string;
  newLabel: string;
  language: string;
  binary: boolean;
  truncated: boolean;
  additions: number;
  deletions: number;
  oldContent: string | null;
  newContent: string | null;
  lines: DiffLine[];
}

export interface CommitDetailResponse {
  repoId: string;
  commit: CommitInfo;
  files: FileChange[];
  groups: ResourceGroup[];
  additions: number;
  deletions: number;
}

export interface RemoteInfo {
  name: string;
  fetchUrl: string;
  pushUrl: string;
  hasStoredCredential: boolean;
  username: string | null;
}

export interface StashEntry {
  index: number;
  ref: string;
  sha: string;
  message: string;
  epochSeconds: number;
}

export type ActionCode =
  | "OK"
  | "WARNING_DESIGNERS_CONNECTED"
  | "WARNING_SENSITIVE"
  | "PROTECTED_MODE"
  | "RBAC_DENIED"
  | "WORKTREE_OWNERSHIP_DENIED"
  | "SELF_APPROVAL_DENIED"
  | "STALE_REVISION"
  | "LEASE_EXPIRED"
  | "RESOURCE_RESERVED"
  | "INVALID_JSON"
  | "VALIDATION_FAILED"
  | "SECRET_DETECTED"
  | "NOT_APPROVED"
  | "PROMOTE_MODE_DISABLED"
  | "PAYLOAD_TOO_LARGE"
  | "PROMOTE_ROLLED_BACK"
  | "ERROR"
  | "MERGE_CONFLICT"
  | string;

export interface ActionResponse {
  ok: boolean;
  message: string;
  code: ActionCode;
  detail: string | null;
  rescanned: boolean;
  activeDesigners: DesignerSessionInfo[] | null;
  blockedPaths: string[] | null;
}

/* ==================== AI Agent Worktrees (v0.2) ==================== */

export type AgentName = "claude" | "codex" | "gemini" | "human" | string;
export type AgentWorktreeStatus = "WORKING" | "READY" | "MERGED" | "ABANDONED";
export type PromoteMode = "merge" | "import" | "switch";

export interface AgentWorktreeMeta {
  agentName: AgentName;
  task: string;
  status: AgentWorktreeStatus | string;
  createdEpochSeconds: number;
  updatedEpochSeconds: number;
  baseBranch: string | null;
  note: string | null;
  ownerPrincipal?: string | null;
  worktreeId?: string | null;
  baseSha?: string | null;
  leaseExpiresEpochSeconds?: number | null;
  approvedSha?: string | null;
  approvedBy?: string | null;
  approvedEpochSeconds?: number | null;
  approvedBaseSha?: string | null;
  reservedResources?: string[];
}

export interface ValidationIssue {
  path: string;
  rule: string;
  line: number;
  column: number;
  message: string;
}

export interface ValidationReport {
  valid: boolean;
  issues: ValidationIssue[];
}

export interface MergePreviewResult {
  clean: boolean;
  mergeBaseSha: string | null;
  liveHeadSha: string | null;
  worktreeHeadSha: string | null;
  conflictPaths: string[];
  siblingOverlaps: string[];
}

export interface WorktreeFileEntry {
  path: string;
  sizeBytes: number;
  category: string;
  binary: boolean;
}

export interface WorktreeFilePage {
  files: WorktreeFileEntry[];
  offset: number;
  limit: number;
  total: number;
  truncated: boolean;
}

export interface KnownHostEntry {
  host: string;
  keyType: string;
  fingerprint: string;
}

export interface AgentWorktreeInfo {
  worktree: WorktreeInfo;
  /** Null for linked worktrees that were not claimed through the agent API. */
  meta: AgentWorktreeMeta | null;
  aheadOfBase: number;
  changedResources: WorktreeResourceInfo[];
  hasConflictsWithLive: boolean;
  mergePreview?: MergePreviewResult | null;
}

export interface AgentClaimResponse {
  ok: boolean;
  message: string;
  code: ActionCode;
  worktree: AgentWorktreeInfo | null;
}

export interface AgentManifestResponse {
  moduleVersion: string;
  apiBasePath: string;
  authHeader: string;
  worktreesBaseDir: string;
  repoIds: string[];
  endpoints: string[];
  quickStartGuide: string;
}

/* ==================== v0.3: conflicts · SSH keys · semantic diff · PR links ==================== */

export type ConflictStrategy = "OURS" | "THEIRS" | "MANUAL";

export interface ConflictFile {
  path: string;
  resourceCategory: string;
  resourceDisplayName: string;
  baseContent: string | null;
  oursContent: string | null;
  theirsContent: string | null;
  /** Working-tree content with conflict markers (or the resolution once resolved). */
  mergedContent: string | null;
  conflictBlockCount: number;
}

export interface ConflictListResponse {
  repoId: string;
  merging: boolean;
  conflicts: ConflictFile[];
}

export interface SshKeyInfo {
  id: string;
  label: string;
  algorithm: string;
  fingerprint: string;
  publicKey: string;
  hasPassphrase: boolean;
  createdEpochSeconds: number;
}

export type SemanticChangeKind = "ADDED" | "REMOVED" | "MODIFIED" | "BINDING" | string;

export interface SemanticChange {
  kind: SemanticChangeKind;
  /** e.g. "root / CriticalKpi" or "config / poolSize" */
  target: string;
  /** e.g. "props.defaultSize.height" */
  property: string | null;
  oldValue: string | null;
  newValue: string | null;
  summary: string;
}

export interface SemanticDiffResponse {
  path: string;
  /** "Perspective View", "Ignition Config", "JSON", … */
  resourceType: string;
  supported: boolean;
  headline: string;
  changes: SemanticChange[];
}

/* ==================== v0.5: visual Perspective previews ==================== */

export interface VisualPreviewMetrics {
  width: number;
  height: number;
  consoleErrors: number;
  qualityWarnings: number;
  horizontalOverflowPx: number;
  pixelDiffPercent: number;
  renderTimeMs: number;
}

export interface VisualPreviewCapture {
  id: string;
  viewPath: string;
  resourcePath: string;
  viewport: string;
  headSha: string;
  baseSha: string | null;
  stale: boolean;
  renderer: string;
  capturedEpochSeconds: number;
  capturedBy: string;
  hasBeforePng: boolean;
  hasAfterPng: boolean;
  hasDiffPng: boolean;
  beforeMetrics: VisualPreviewMetrics | null;
  afterMetrics: VisualPreviewMetrics | null;
  consoleErrorSamples: string[];
  note: string | null;
  /** Optional inline URLs supplied only by standalone mockGateway mode. */
  beforeImageUrl?: string;
  afterImageUrl?: string;
  diffImageUrl?: string;
}

export interface VisualPreviewResponse {
  repoId: string;
  worktreePath: string;
  currentHeadSha: string;
  captures: VisualPreviewCapture[];
}

export type PrProvider = "github" | "gitlab" | "bitbucket" | "azure" | "gitea" | "unknown" | string;

export interface PrLinkInfo {
  supported: boolean;
  provider: PrProvider;
  remoteName: string;
  branch: string;
  baseBranch: string;
  compareUrl: string | null;
  notes: string | null;
}

export type ActiveView = "graph" | "changes" | "worktree-review" | "conflicts";
export type ThemeMode = "dark" | "light";

export interface ToastMessage {
  id: string;
  tone: "success" | "warning" | "error" | "info";
  title: string;
  detail?: string;
  rescanned?: boolean;
}
