package io.rungsmith.ignition.gitstudio.designer.client;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentClaimResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentManifestResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.BranchInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ConflictListResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.CommitDetailResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DiffResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.KnownHostEntry;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.MergePreviewResult;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.OverviewResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.PrLinkInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.RemoteInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.SemanticDiffResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.SshKeyInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.StashEntry;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.StatusResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ValidationIssue;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ValidationReport;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewImageData;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeResourceInfo;

import java.util.List;

/**
 * Typed client abstraction over the Ignition Git Studio Gateway RPC interface.
 * Allows clean mocking for headless Swing UI snapshot tests and unit tests.
 */
public interface GitStudioClient {
    OverviewResponse overview();

    StatusResponse status(String repoId, boolean hideMetadataOnly);

    GraphResponse graph(String repoId, int limit, String branch, String search);

    CommitDetailResponse commitDetail(String repoId, String sha);

    List<BranchInfo> branches(String repoId);

    List<WorktreeInfo> worktrees(String repoId);

    List<WorktreeResourceInfo> worktreeResources(String repoId, String worktreePath);

    DiffResponse diff(String repoId, String path, boolean staged, String commitSha, String worktreePath);

    List<StashEntry> stashes(String repoId);

    List<RemoteInfo> remotes(String repoId);

    ActionResponse initRepo(String repoId, boolean createGitignore, boolean initialCommit);

    /** Initializes a repository choosing the initial branch name (defaults to the 3-arg variant when unsupported). */
    default ActionResponse initRepo(String repoId, String defaultBranch, boolean createGitignore, boolean initialCommit) {
        return initRepo(repoId, createGitignore, initialCommit);
    }

    ActionResponse stage(String repoId, List<String> paths, boolean all, boolean forceSensitive);

    ActionResponse unstage(String repoId, List<String> paths, boolean all);

    ActionResponse discard(String repoId, List<String> paths, boolean forceActiveDesigners);

    ActionResponse commit(String repoId, String message, boolean amend, String authorName, String authorEmail);

    ActionResponse createBranch(String repoId, String name, String startPoint, boolean checkout, boolean forceActiveDesigners);

    ActionResponse checkoutBranch(String repoId, String name, boolean forceActiveDesigners);

    ActionResponse deleteBranch(String repoId, String name, boolean force);

    ActionResponse mergeBranch(String repoId, String sourceBranch, boolean noFf, boolean forceActiveDesigners);

    ActionResponse cherryPick(String repoId, String sha, boolean forceActiveDesigners);

    ActionResponse revertCommit(String repoId, String sha, boolean forceActiveDesigners);

    ActionResponse createTag(String repoId, String name, String targetSha, String message);

    ActionResponse addWorktree(String repoId, String name, String branch, String baseRef, boolean createBranch);

    ActionResponse removeWorktree(String repoId, String path, boolean force);

    ActionResponse lockWorktree(String repoId, String path, String reason);

    ActionResponse unlockWorktree(String repoId, String path);

    ActionResponse pruneWorktrees(String repoId);

    ActionResponse importWorktreeResource(String repoId, String worktreePath, String resourceRelativePath, boolean forceActiveDesigners);

    ActionResponse pushStash(String repoId, String message, boolean includeUntracked);

    /** Stash push with explicit Designer-session override (stashing rewrites live Gateway files). */
    default ActionResponse pushStash(String repoId, String message, boolean includeUntracked, boolean forceActiveDesigners) {
        return pushStash(repoId, message, includeUntracked);
    }

    ActionResponse popStash(String repoId, int index, boolean forceActiveDesigners);

    ActionResponse dropStash(String repoId, int index);

    ActionResponse addRemote(String repoId, String name, String url, String username, String token);

    /** Adds a remote that authenticates with a stored SSH key ({@code remote.add} with {@code sshKeyId}). */
    default ActionResponse addRemote(String repoId, String name, String url, String username, String token,
                                     String sshKeyId) {
        return addRemote(repoId, name, url, username, token);
    }

    ActionResponse removeRemote(String repoId, String name);

    ActionResponse fetch(String repoId, String remote);

    ActionResponse pull(String repoId, String remote, String branch, boolean forceActiveDesigners);

    ActionResponse push(String repoId, String remote, String branch, boolean setUpstream, boolean forceWithLease);

    ActionResponse rescan(String repoId);

    // ------------------------------------------------------------------ agent worktrees (v0.2)

    /** Gateway agent API manifest ({@code agent.manifest}). */
    default AgentManifestResponse agentManifest() {
        throw new GitStudioException("Agent worktrees are not supported by this client");
    }

    /** Agent-claimed worktrees with their meta, ahead count and changed resources ({@code agent.worktrees}). */
    default List<AgentWorktreeInfo> agentWorktrees(String repoId) {
        return List.of();
    }

    /** Claims a fresh agent worktree ({@code agent.claim}). */
    default AgentClaimResponse claimAgentWorktree(String repoId, String agentName, String task, String name,
                                                  String branch, String baseRef) {
        return new AgentClaimResponse(false, "Agent worktrees are not supported by this client", "ERROR", null);
    }

    /** Sets WORKING / READY / MERGED / ABANDONED on an agent worktree ({@code agent.status}). */
    default ActionResponse setAgentWorktreeStatus(String repoId, String worktreePath, String status, String note) {
        return unsupported();
    }

    /** Commits inside an agent worktree, optionally marking it READY ({@code agent.commit}). */
    default ActionResponse commitAgentWorktree(String repoId, String worktreePath, String message, String authorName,
                                               String authorEmail, boolean markReady, boolean forceSensitive) {
        return unsupported();
    }

    /** Validates an agent worktree for JSON/syntax/secret issues ({@code agent.validate}). */
    default ValidationReport validateWorktree(String repoId, String worktreePath) {
        return new ValidationReport(false, List.of(
            new ValidationIssue(worktreePath, "UNSUPPORTED", 0, 0, "Worktree validation is not supported by this client")));
    }

    /** Previews a 3-way merge of an agent worktree into live ({@code agent.mergePreview}). */
    default MergePreviewResult mergePreview(String repoId, String worktreePath) {
        return new MergePreviewResult(false, null, null, null, List.of(), List.of());
    }

    /** Renews the lease on an agent worktree ({@code agent.renewLease}). */
    default ActionResponse renewAgentLease(String repoId, String worktreePath) {
        return unsupported();
    }

    /** Records human approval bound to {@code expectedSha} ({@code agent.approve}). */
    default ActionResponse approveAgentWorktree(String repoId, String worktreePath, String expectedSha) {
        return unsupported();
    }

    /** Promotes an agent worktree to live; {@code mode} is {@code merge}, {@code import} or {@code switch}. */
    default ActionResponse promoteAgentWorktree(String repoId, String worktreePath, String mode, boolean cleanup,
                                                boolean force) {
        return unsupported();
    }

    /** Promotes an agent worktree to live bound to an approved commit SHA ({@code agent.promote}). */
    default ActionResponse promoteAgentWorktree(String repoId, String worktreePath, String mode, String expectedSha,
                                                boolean cleanup, boolean force) {
        return promoteAgentWorktree(repoId, worktreePath, mode, cleanup, force);
    }

    /** Restores one file from a commit into the live files ({@code commit.restoreFile}). */
    default ActionResponse restoreCommitFile(String repoId, String sha, String path, boolean force) {
        return unsupported();
    }

    // ------------------------------------------------------------------ v0.3: conflicts, SSH keys, semantic diff, PR links

    /** Conflicting files of an in-progress merge ({@code conflicts.list}). */
    default ConflictListResponse conflicts(String repoId) {
        return new ConflictListResponse(repoId, false, List.of());
    }

    /** Resolves one conflicting file; {@code strategy} is {@code ours}, {@code theirs} or {@code manual} ({@code conflicts.resolve}). */
    default ActionResponse resolveConflict(String repoId, String path, String strategy, String content) {
        return unsupported();
    }

    /** Commits the merge once every conflict is resolved ({@code conflicts.complete}). */
    default ActionResponse completeMerge(String repoId, String message, boolean force) {
        return unsupported();
    }

    /** Aborts the in-progress merge ({@code conflicts.abort}). */
    default ActionResponse abortMerge(String repoId, boolean force) {
        return unsupported();
    }

    /** Stored SSH keys of the Gateway credential store ({@code ssh.list}). */
    default List<SshKeyInfo> sshKeys() {
        return List.of();
    }

    /** Generates a new Ed25519 key pair ({@code ssh.generate}). */
    default SshKeyInfo generateSshKey(String label, String passphrase) {
        throw new GitStudioException("SSH keys are not supported by this client");
    }

    /** Imports an existing private key ({@code ssh.import}). */
    default SshKeyInfo importSshKey(String label, String privateKey, String passphrase) {
        throw new GitStudioException("SSH keys are not supported by this client");
    }

    /** Deletes a stored SSH key ({@code ssh.delete}). */
    default ActionResponse deleteSshKey(String id) {
        return unsupported();
    }

    /** Lists trusted SSH known_hosts entries ({@code ssh.knownHosts.list}). */
    default List<KnownHostEntry> listKnownHosts() {
        return List.of();
    }

    /** Pins a trusted SSH host key ({@code ssh.knownHosts.add}). */
    default ActionResponse addKnownHost(String host, String keyType, String keyBase64) {
        return unsupported();
    }

    /** Removes a trusted SSH host key ({@code ssh.knownHosts.remove}). */
    default ActionResponse removeKnownHost(String host) {
        return unsupported();
    }

    /** Semantic Ignition diff (Perspective views, tags, config JSON) of one file ({@code diff.semantic}). */
    default SemanticDiffResponse semanticDiff(String repoId, String path, boolean staged, String commitSha,
                                              String worktreePath) {
        return new SemanticDiffResponse(path, "JSON", false, "Semantic diff is not supported by this client", List.of());
    }

    /** Compare / pull-request URL for a branch ({@code pr.link}). */
    default PrLinkInfo prLink(String repoId, String branch, String baseBranch, String remote) {
        return new PrLinkInfo(false, "unknown", remote, branch, baseBranch, null, "Pull-request links are not supported by this client");
    }

    // ------------------------------------------------------------------ v0.5: visual Perspective previews

    /** Lists stored Perspective visual preview captures for an agent worktree ({@code agent.listPreviews}). */
    default VisualPreviewResponse listVisualPreviews(String repoId, String worktreePath, String resourcePath) {
        return new VisualPreviewResponse(repoId, worktreePath, null, List.of());
    }

    /** Downloads a single preview PNG ({@code before}, {@code after}, or {@code diff}) as base64 ({@code agent.previewImage}). */
    default VisualPreviewImageData getVisualPreviewImage(String repoId, String worktreePath, String captureId, String kind) {
        throw new GitStudioException("Visual preview images are not supported by this client");
    }

    /** Deletes one or all stored visual preview captures ({@code agent.deletePreview}). */
    default ActionResponse deleteVisualPreview(String repoId, String worktreePath, String captureId, String expectedHeadSha) {
        return unsupported();
    }

    private static ActionResponse unsupported() {
        return new ActionResponse(false, "Not supported by this client", "ERROR", null, false, List.of(), List.of());
    }
}
