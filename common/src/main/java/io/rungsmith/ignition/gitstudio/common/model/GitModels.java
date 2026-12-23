package io.rungsmith.ignition.gitstudio.common.model;

import java.util.List;

/**
 * Cohesive DTOs serialized as JSON across Gateway REST, Designer RPC, Gateway React WebUI, and Designer Swing UI.
 */
public final class GitModels {
    private GitModels() {
    }

    public record WorktreeFileEntry(String path, long sizeBytes, String category, boolean binary) {}

    public record WorktreeFileContent(
        String worktreePath, String path, String content, boolean exists, boolean binary, long sizeBytes
    ) {}

    public record EngineCapabilities(
        String engineType,      // "NATIVE_CLI" or "JGIT_EMBEDDED"
        String gitVersion,
        boolean worktreesSupported,
        boolean nativeCliAvailable,
        String notes
    ) {}

    public record RepoSummary(
        String id,              // "gateway-data" or "project:<name>"
        String label,
        String kind,            // "GATEWAY_DATA" or "PROJECT"
        String path,
        boolean initialized,
        String branch,
        String headSha,
        boolean detachedHead,
        int stagedCount,
        int unstagedCount,
        int untrackedCount,
        int ahead,
        int behind,
        int worktreeCount,
        boolean hasGitignore,
        boolean hasSensitiveTracked
    ) {}

    public record DesignerSessionInfo(
        String sessionId,
        String username,
        String projectName,
        String remoteAddress
    ) {}

    public record OverviewResponse(
        String gatewayName,
        String ignitionVersion,
        String activeDeploymentMode,
        boolean protectedMode,
        EngineCapabilities engine,
        List<RepoSummary> repos,
        List<DesignerSessionInfo> activeDesigners,
        String worktreesBaseDir
    ) {}

    public record FileChange(
        String path,
        String oldPath,
        String status,          // "ADDED", "MODIFIED", "DELETED", "RENAMED", "UNTRACKED", "CONFLICT"
        boolean staged,
        boolean metadataOnly,
        boolean sensitive,
        String sensitiveReason,
        String resourceKey,
        String resourceCategory,
        String resourceDisplayName,
        String scope            // "PROJECT", "CONFIG_CORE", "CONFIG_MODE", "CONFIG_LOCAL", "OTHER"
    ) {}

    public record ResourceGroup(
        String key,
        String category,
        String displayName,
        String scope,
        int totalFiles,
        int payloadFiles,
        boolean metadataOnly,
        boolean hasSensitive,
        boolean hasStaged,
        boolean hasUnstaged,
        List<FileChange> files
    ) {}

    public record StatusResponse(
        String repoId,
        boolean initialized,
        String branch,
        String headSha,
        boolean detachedHead,
        String upstream,
        int ahead,
        int behind,
        boolean merging,
        boolean hasConflicts,
        boolean hasGitignore,
        boolean protectedMode,
        int hiddenMetadataCount,
        List<String> sensitiveWarnings,
        List<FileChange> files,
        List<ResourceGroup> groups,
        int activeDesignerCount
    ) {}

    public record RefBadge(
        String name,
        String type,            // "HEAD", "LOCAL_BRANCH", "REMOTE_BRANCH", "TAG", "WORKTREE"
        String worktreePath,
        boolean locked
    ) {}

    public record CommitInfo(
        String sha,
        String shortSha,
        List<String> parentShas,
        String authorName,
        String authorEmail,
        long authorEpochSeconds,
        String subject,
        String body,
        List<RefBadge> refs
    ) {}

    public record GraphEdge(
        int fromLane,
        int toLane,
        int colorIndex,
        boolean merge,
        String type             // "PASS", "BRANCH", "MERGE"
    ) {}

    public record GraphRow(
        CommitInfo commit,
        int lane,
        int colorIndex,
        int laneCount,
        boolean head,
        boolean mergeCommit,
        List<GraphEdge> edgesAbove,
        List<GraphEdge> edgesBelow
    ) {}

    public record GraphResponse(
        String repoId,
        String headSha,
        String currentBranch,
        int maxLanes,
        int totalCommits,
        List<GraphRow> rows
    ) {}

    public record BranchInfo(
        String name,
        String fullName,
        String sha,
        String shortSha,
        boolean remote,
        boolean current,
        String upstream,
        int ahead,
        int behind,
        String lastCommitSubject,
        long lastCommitEpochSeconds,
        String checkedOutWorktreePath
    ) {}

    public record WorktreeInfo(
        String name,
        String path,
        String branch,
        String headSha,
        String shortSha,
        boolean main,
        boolean detached,
        boolean locked,
        String lockReason,
        boolean prunable,
        int dirtyCount
    ) {}

    public record WorktreeResourceInfo(
        String key,
        String category,
        String displayName,
        String scope,
        String relativePath,
        int fileCount,
        String liveComparison   // "SAME", "MODIFIED", "ONLY_IN_WORKTREE", "ONLY_IN_LIVE"
    ) {}

    public record DiffLine(
        String kind,            // "CONTEXT", "ADD", "DELETE", "HUNK", "HEADER"
        Integer oldLineNumber,
        Integer newLineNumber,
        String text,
        String inlineSpansJson  // optional JSON array of {start,end} highlights for word diff
    ) {}

    public record DiffResponse(
        String repoId,
        String path,
        String oldLabel,
        String newLabel,
        String language,        // "json", "python", "sql", "xml", "css", "text"
        boolean binary,
        boolean truncated,
        int additions,
        int deletions,
        String oldContent,
        String newContent,
        List<DiffLine> lines
    ) {}

    public record CommitDetailResponse(
        String repoId,
        CommitInfo commit,
        List<FileChange> files,
        List<ResourceGroup> groups,
        int additions,
        int deletions
    ) {}

    public record RemoteInfo(
        String name,
        String fetchUrl,
        String pushUrl,
        boolean hasStoredCredential,
        String username
    ) {}

    public record StashEntry(
        int index,
        String ref,
        String sha,
        String message,
        long epochSeconds
    ) {}

    public record ActionResponse(
        boolean ok,
        String message,
        String code,            // "OK", "WARNING_DESIGNERS_CONNECTED", "WARNING_SENSITIVE", "PROTECTED_MODE", "ERROR"
        String detail,
        boolean rescanned,
        List<DesignerSessionInfo> activeDesigners,
        List<String> blockedPaths
    ) {}

    public record AgentWorktreeMeta(
        String agentName,       // e.g. "claude", "codex", "gemini", "human"
        String task,            // short task summary shown in sidebar
        String status,          // "WORKING", "READY", "MERGED", "ABANDONED"
        long createdEpochSeconds,
        long updatedEpochSeconds,
        String baseBranch,
        String note,
        String ownerPrincipal,
        String worktreeId,
        String baseSha,
        Long leaseExpiresEpochSeconds,
        String approvedSha,
        String approvedBy,
        Long approvedEpochSeconds,
        String approvedBaseSha,
        List<String> reservedResources
    ) {
        public AgentWorktreeMeta(
            String agentName, String task, String status,
            long createdEpochSeconds, long updatedEpochSeconds,
            String baseBranch, String note
        ) {
            this(agentName, task, status, createdEpochSeconds, updatedEpochSeconds, baseBranch, note,
                null, null, null, null, null, null, null, null, List.of());
        }
    }

    public record ValidationIssue(
        String path,
        String rule,
        int line,
        int column,
        String message
    ) {}

    public record ValidationReport(
        boolean valid,
        List<ValidationIssue> issues
    ) {}

    public record SecretFinding(
        String path,
        String rule,
        int line,
        String redactedMatch
    ) {}

    public record MergePreviewResult(
        boolean clean,
        String mergeBaseSha,
        String liveHeadSha,
        String worktreeHeadSha,
        List<String> conflictPaths,
        List<String> siblingOverlaps
    ) {}

    public record WorktreeFilePage(
        List<WorktreeFileEntry> files,
        int offset,
        int limit,
        int total,
        boolean truncated
    ) {}

    public record KnownHostEntry(
        String host,
        String keyType,
        String fingerprint
    ) {}

    public record AgentWorktreeInfo(
        WorktreeInfo worktree,
        AgentWorktreeMeta meta,
        int aheadOfBase,
        List<WorktreeResourceInfo> changedResources,
        boolean hasConflictsWithLive,
        MergePreviewResult mergePreview
    ) {
        public AgentWorktreeInfo(
            WorktreeInfo worktree,
            AgentWorktreeMeta meta,
            int aheadOfBase,
            List<WorktreeResourceInfo> changedResources,
            boolean hasConflictsWithLive
        ) {
            this(worktree, meta, aheadOfBase, changedResources, hasConflictsWithLive, null);
        }
    }

    public record AgentClaimResponse(
        boolean ok,
        String message,
        String code,
        AgentWorktreeInfo worktree
    ) {}

    public record AgentManifestResponse(
        String moduleVersion,
        String apiBasePath,
        String authHeader,
        String worktreesBaseDir,
        List<String> repoIds,
        List<String> endpoints,
        String quickStartGuide
    ) {}

    public record ConflictFile(
        String path,
        String resourceCategory,
        String resourceDisplayName,
        String baseContent,
        String oursContent,
        String theirsContent,
        String mergedContent,
        int conflictBlockCount
    ) {}

    public record ConflictListResponse(
        String repoId,
        boolean merging,
        List<ConflictFile> conflicts
    ) {}

    public record SshKeyInfo(
        String id,
        String label,
        String algorithm,
        String fingerprint,
        String publicKey,
        boolean hasPassphrase,
        long createdEpochSeconds
    ) {}

    public record SemanticChange(
        String kind,            // "ADDED", "REMOVED", "MODIFIED", "BINDING"
        String target,          // e.g. "root / Critical" or "config / poolSize"
        String property,        // e.g. "props.defaultSize.height"
        String oldValue,
        String newValue,
        String summary          // concise human-readable line
    ) {}

    public record SemanticDiffResponse(
        String path,
        String resourceType,    // "Perspective View", "Ignition Config", "JSON", etc.
        boolean supported,
        String headline,
        List<SemanticChange> changes
    ) {}

    public record PrLinkInfo(
        boolean supported,
        String provider,        // "github", "gitlab", "bitbucket", "azure", "gitea", "unknown"
        String remoteName,
        String branch,
        String baseBranch,
        String compareUrl,
        String notes
    ) {}

    public record VisualPreviewMetrics(
        int width,
        int height,
        int consoleErrors,
        int qualityWarnings,
        int horizontalOverflowPx,
        double pixelDiffPercent,
        long renderTimeMs
    ) {}

    public record VisualPreviewCapture(
        String id,
        String viewPath,
        String resourcePath,
        String viewport,
        String headSha,
        String baseSha,
        boolean stale,
        String renderer,
        long capturedEpochSeconds,
        String capturedBy,
        boolean hasBeforePng,
        boolean hasAfterPng,
        boolean hasDiffPng,
        VisualPreviewMetrics beforeMetrics,
        VisualPreviewMetrics afterMetrics,
        List<String> consoleErrorSamples,
        String note
    ) {}

    public record VisualPreviewResponse(
        String repoId,
        String worktreePath,
        String currentHeadSha,
        List<VisualPreviewCapture> captures
    ) {}

    public record VisualPreviewImageData(
        String id,
        String kind,
        String contentType,
        String base64
    ) {}
}
