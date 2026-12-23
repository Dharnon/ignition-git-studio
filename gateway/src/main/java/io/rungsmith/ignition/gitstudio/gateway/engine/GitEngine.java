package io.rungsmith.ignition.gitstudio.gateway.engine;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.BranchInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ConflictListResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.CommitDetailResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DiffResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.EngineCapabilities;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.RemoteInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.StashEntry;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.StatusResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeResourceInfo;

import java.nio.file.Path;
import java.util.List;

/**
 * Abstraction over native Git CLI and embedded JGit 7.1 implementations.
 */
public interface GitEngine {

    record RemoteAuth(String username, String token, String sshPrivateKeyPem, String sshPassphrase,
                      Path knownHostsPath) {
        public RemoteAuth(String username, String token) {
            this(username, token, null, null, null);
        }

        public boolean hasSshKey() {
            return sshPrivateKeyPem != null && !sshPrivateKeyPem.isBlank();
        }

        @Override
        public String toString() {
            return "RemoteAuth[redacted]";
        }

        public boolean hasCredentials() {
            return token != null && !token.isBlank();
        }
    }

    EngineCapabilities getCapabilities();

    boolean isRepository(Path repoDir);

    void initRepo(Path repoDir, String initialBranch) throws Exception;

    StatusResponse getStatus(
        Path repoDir,
        String repoId,
        boolean hideMetadata,
        boolean protectedMode,
        int activeDesignerCount
    ) throws Exception;

    GraphResponse getGraph(
        Path repoDir,
        String repoId,
        int limit,
        String branchFilter,
        String search
    ) throws Exception;

    CommitDetailResponse getCommitDetail(Path repoDir, String repoId, String sha) throws Exception;

    List<BranchInfo> getBranches(Path repoDir) throws Exception;

    void createBranch(Path repoDir, String name, String startPoint, boolean checkout) throws Exception;

    void checkoutBranch(Path repoDir, String target) throws Exception;

    void deleteBranch(Path repoDir, String name, boolean force) throws Exception;

    String mergeBranch(Path repoDir, String sourceBranch) throws Exception;

    default ConflictListResponse listConflicts(Path repoDir, String repoId) throws Exception {
        return MergeConflicts.list(repoDir, repoId);
    }

    default int resolveConflict(Path repoDir, String path, String strategy, String manualContent)
            throws Exception {
        return MergeConflicts.resolve(this, repoDir, path, strategy, manualContent);
    }

    default String completeMerge(Path repoDir, String message, String authorName, String authorEmail)
            throws Exception {
        MergeConflicts.requireMerge(repoDir);
        if (!MergeConflicts.paths(repoDir).isEmpty())
            throw new IllegalStateException("Unresolved merge conflicts");
        return commit(repoDir, EngineSupport.or(message, "Complete merge"), false, authorName, authorEmail);
    }

    void abortMerge(Path repoDir) throws Exception;

    void resetHard(Path repoDir, String sha) throws Exception;

    default void createBackupRef(Path repoDir, String refName, String sha) throws Exception {
        PureJavaWorktreeManager.createBackupRef(repoDir, refName, sha);
    }

    void stage(Path repoDir, List<String> paths) throws Exception;

    void unstage(Path repoDir, List<String> paths) throws Exception;

    void discard(Path repoDir, List<String> paths) throws Exception;

    String commit(Path repoDir, String message, boolean amend, String authorName, String authorEmail) throws Exception;

    String cherryPick(Path repoDir, String sha) throws Exception;

    String revertCommit(Path repoDir, String sha) throws Exception;

    void createTag(Path repoDir, String name, String target, String message) throws Exception;

    DiffResponse getDiff(
        Path repoDir,
        String repoId,
        String path,
        boolean staged,
        String commitSha,
        Path worktreePath
    ) throws Exception;

    String commitInWorktree(Path repoDir, Path worktreePath, String message,
            String authorName, String authorEmail) throws Exception;

    List<String> listWorktreeDirtyPaths(Path repoDir, Path worktreePath) throws Exception;

    void restoreFileFromCommit(Path repoDir, String sha, String relativePath) throws Exception;

    List<WorktreeInfo> listWorktrees(Path repoDir) throws Exception;

    WorktreeInfo addWorktree(
        Path repoDir,
        Path worktreesBase,
        String name,
        String branch,
        String startPoint,
        boolean createBranch
    ) throws Exception;

    void removeWorktree(Path repoDir, Path worktreePath, boolean force) throws Exception;

    void lockWorktree(Path repoDir, Path worktreePath, String reason) throws Exception;

    void unlockWorktree(Path repoDir, Path worktreePath) throws Exception;

    int pruneWorktrees(Path repoDir) throws Exception;

    List<WorktreeResourceInfo> listWorktreeResources(Path repoDir, Path worktreePath) throws Exception;

    DiffResponse diffWorktreeResource(Path repoDir, String repoId, Path worktreePath, String relativePath) throws Exception;

    List<StashEntry> listStashes(Path repoDir) throws Exception;

    void pushStash(Path repoDir, String message, boolean includeUntracked) throws Exception;

    void popStash(Path repoDir, int index) throws Exception;

    void dropStash(Path repoDir, int index) throws Exception;

    List<RemoteInfo> listRemotes(Path repoDir) throws Exception;

    void addRemote(Path repoDir, String name, String url) throws Exception;

    void removeRemote(Path repoDir, String name) throws Exception;

    String fetch(Path repoDir, String remote, RemoteAuth auth) throws Exception;

    String pull(Path repoDir, String remote, String branch, RemoteAuth auth) throws Exception;

    String push(Path repoDir, String remote, String branch, boolean setUpstream, boolean force, RemoteAuth auth) throws Exception;
}
