package io.rungsmith.ignition.gitstudio.gateway.engine;

import static io.rungsmith.ignition.gitstudio.gateway.engine.EngineSupport.*;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class HybridGitEngine implements GitEngine {
    private final GitEngine delegate;

    public HybridGitEngine() {
        String version = NativeGitCliEngine.probe();
        delegate = version == null ? new JGitEmbeddedEngine() : new NativeGitCliEngine(version);
    }

    @Override
    public EngineCapabilities getCapabilities() {
        return delegate.getCapabilities();
    }

    @Override
    public boolean isRepository(Path repoDir) {
        return delegate.isRepository(repoDir);
    }

    @Override
    public void initRepo(Path repoDir, String initialBranch) throws Exception {
        delegate.initRepo(repoDir, initialBranch);
    }

    @Override
    public StatusResponse getStatus(
            Path repoDir,
            String repoId,
            boolean hideMetadata,
            boolean protectedMode,
            int activeDesignerCount)
            throws Exception {
        return delegate.getStatus(
                repoDir, repoId, hideMetadata, protectedMode, activeDesignerCount);
    }

    @Override
    public GraphResponse getGraph(
            Path repoDir, String repoId, int limit, String branchFilter, String search)
            throws Exception {
        return delegate.getGraph(repoDir, repoId, limit, branchFilter, search);
    }

    @Override
    public CommitDetailResponse getCommitDetail(Path repoDir, String repoId, String sha)
            throws Exception {
        return delegate.getCommitDetail(repoDir, repoId, sha);
    }

    @Override
    public List<BranchInfo> getBranches(Path repoDir) throws Exception {
        return delegate.getBranches(repoDir);
    }

    @Override
    public void createBranch(Path repoDir, String name, String startPoint, boolean checkout)
            throws Exception {
        delegate.createBranch(repoDir, name, startPoint, checkout);
    }

    @Override
    public void checkoutBranch(Path repoDir, String target) throws Exception {
        delegate.checkoutBranch(repoDir, target);
    }

    @Override
    public void deleteBranch(Path repoDir, String name, boolean force) throws Exception {
        delegate.deleteBranch(repoDir, name, force);
    }

    @Override
    public String mergeBranch(Path repoDir, String sourceBranch) throws Exception {
        return delegate.mergeBranch(repoDir, sourceBranch);
    }

    @Override
    public void abortMerge(Path repoDir) throws Exception {
        delegate.abortMerge(repoDir);
    }

    @Override
    public void resetHard(Path repoDir, String sha) throws Exception {
        delegate.resetHard(repoDir, sha);
    }

    @Override
    public void stage(Path repoDir, List<String> paths) throws Exception {
        delegate.stage(repoDir, paths);
    }

    @Override
    public void unstage(Path repoDir, List<String> paths) throws Exception {
        delegate.unstage(repoDir, paths);
    }

    @Override
    public void discard(Path repoDir, List<String> paths) throws Exception {
        delegate.discard(repoDir, paths);
    }

    @Override
    public String commit(
            Path repoDir, String message, boolean amend, String authorName, String authorEmail)
            throws Exception {
        return delegate.commit(repoDir, message, amend, authorName, authorEmail);
    }

    @Override
    public String cherryPick(Path repoDir, String sha) throws Exception {
        return delegate.cherryPick(repoDir, sha);
    }

    @Override
    public String revertCommit(Path repoDir, String sha) throws Exception {
        return delegate.revertCommit(repoDir, sha);
    }

    @Override
    public void createTag(Path repoDir, String name, String target, String message)
            throws Exception {
        delegate.createTag(repoDir, name, target, message);
    }

    @Override
    public DiffResponse getDiff(
            Path repoDir,
            String repoId,
            String path,
            boolean staged,
            String commitSha,
            Path worktreePath)
            throws Exception {
        return delegate.getDiff(repoDir, repoId, path, staged, commitSha, worktreePath);
    }

    @Override
    public String commitInWorktree(Path repo, Path tree, String message, String name, String email)
            throws Exception {
        return delegate.commitInWorktree(repo, tree, message, name, email);
    }

    @Override
    public List<String> listWorktreeDirtyPaths(Path repo, Path tree) throws Exception {
        return delegate.listWorktreeDirtyPaths(repo, tree);
    }

    @Override
    public void restoreFileFromCommit(Path repo, String sha, String path) throws Exception {
        delegate.restoreFileFromCommit(repo, sha, path);
    }

    @Override
    public List<WorktreeInfo> listWorktrees(Path repoDir) throws Exception {
        return delegate.listWorktrees(repoDir);
    }

    @Override
    public WorktreeInfo addWorktree(
            Path repoDir,
            Path worktreesBase,
            String name,
            String branch,
            String startPoint,
            boolean createBranch)
            throws Exception {
        return delegate.addWorktree(repoDir, worktreesBase, name, branch, startPoint, createBranch);
    }

    @Override
    public void removeWorktree(Path repoDir, Path worktreePath, boolean force) throws Exception {
        delegate.removeWorktree(repoDir, worktreePath, force);
    }

    @Override
    public void lockWorktree(Path repoDir, Path worktreePath, String reason) throws Exception {
        delegate.lockWorktree(repoDir, worktreePath, reason);
    }

    @Override
    public void unlockWorktree(Path repoDir, Path worktreePath) throws Exception {
        delegate.unlockWorktree(repoDir, worktreePath);
    }

    @Override
    public int pruneWorktrees(Path repoDir) throws Exception {
        return delegate.pruneWorktrees(repoDir);
    }

    @Override
    public List<WorktreeResourceInfo> listWorktreeResources(Path repoDir, Path worktreePath)
            throws Exception {
        return delegate.listWorktreeResources(repoDir, worktreePath);
    }

    @Override
    public DiffResponse diffWorktreeResource(
            Path repoDir, String repoId, Path worktreePath, String relativePath) throws Exception {
        return delegate.diffWorktreeResource(repoDir, repoId, worktreePath, relativePath);
    }

    @Override
    public List<StashEntry> listStashes(Path repoDir) throws Exception {
        return delegate.listStashes(repoDir);
    }

    @Override
    public void pushStash(Path repoDir, String message, boolean includeUntracked) throws Exception {
        delegate.pushStash(repoDir, message, includeUntracked);
    }

    @Override
    public void popStash(Path repoDir, int index) throws Exception {
        delegate.popStash(repoDir, index);
    }

    @Override
    public void dropStash(Path repoDir, int index) throws Exception {
        delegate.dropStash(repoDir, index);
    }

    @Override
    public List<RemoteInfo> listRemotes(Path repoDir) throws Exception {
        return delegate.listRemotes(repoDir);
    }

    @Override
    public void addRemote(Path repoDir, String name, String url) throws Exception {
        delegate.addRemote(repoDir, name, url);
    }

    @Override
    public void removeRemote(Path repoDir, String name) throws Exception {
        delegate.removeRemote(repoDir, name);
    }

    @Override
    public String fetch(Path repoDir, String remote, RemoteAuth auth) throws Exception {
        return delegate.fetch(repoDir, remote, auth);
    }

    @Override
    public String pull(Path repoDir, String remote, String branch, RemoteAuth auth)
            throws Exception {
        return delegate.pull(repoDir, remote, branch, auth);
    }

    @Override
    public String push(
            Path repoDir,
            String remote,
            String branch,
            boolean setUpstream,
            boolean force,
            RemoteAuth auth)
            throws Exception {
        return delegate.push(repoDir, remote, branch, setUpstream, force, auth);
    }
}
