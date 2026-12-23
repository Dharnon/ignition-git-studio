package io.rungsmith.ignition.gitstudio.designer.client;

import com.inductiveautomation.ignition.client.gateway_interface.GatewayConnection;
import com.inductiveautomation.ignition.common.gson.JsonElement;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.gson.reflect.TypeToken;
import io.rungsmith.ignition.gitstudio.common.Constants;
import io.rungsmith.ignition.gitstudio.common.GitJson;
import io.rungsmith.ignition.gitstudio.common.GitStudioRpc;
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
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ValidationReport;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewImageData;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.VisualPreviewResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeResourceInfo;

import java.lang.reflect.Type;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * {@link GitStudioClient} backed by the Gateway {@link GitStudioRpc#dispatch(String, String)} RPC.
 * Every call serializes its parameters with {@link GitJson} and uses the exact Gateway action names.
 * Blocking: always invoke through {@link AsyncRunner}, never on the Swing EDT.
 */
public final class RpcGitStudioClient implements GitStudioClient {

    private static final Type BRANCH_LIST = new TypeToken<List<BranchInfo>>() {}.getType();
    private static final Type WORKTREE_LIST = new TypeToken<List<WorktreeInfo>>() {}.getType();
    private static final Type WORKTREE_RESOURCE_LIST = new TypeToken<List<WorktreeResourceInfo>>() {}.getType();
    private static final Type STASH_LIST = new TypeToken<List<StashEntry>>() {}.getType();
    private static final Type AGENT_WORKTREE_LIST = new TypeToken<List<AgentWorktreeInfo>>() {}.getType();
    private static final Type REMOTE_LIST = new TypeToken<List<RemoteInfo>>() {}.getType();
    private static final Type SSH_KEY_LIST = new TypeToken<List<SshKeyInfo>>() {}.getType();
    private static final Type KNOWN_HOST_LIST = new TypeToken<List<KnownHostEntry>>() {}.getType();

    private final Supplier<GitStudioRpc> rpcSupplier;
    private volatile GitStudioRpc rpc;

    /** Production constructor: resolves the module RPC proxy from the active Gateway connection. */
    public RpcGitStudioClient() {
        // Ignition 8.3.6 exposes getRpcInterface as a static factory on GatewayConnection (the type
        // returned by GatewayConnectionManager.getInstance()).
        this(() -> GatewayConnection.getRpcInterface(
            GitStudioRpc.SERIALIZER, Constants.MODULE_ID, GitStudioRpc.class));
    }

    /** Test/DI constructor. */
    public RpcGitStudioClient(Supplier<GitStudioRpc> rpcSupplier) {
        this.rpcSupplier = rpcSupplier;
    }

    private GitStudioRpc rpc() {
        GitStudioRpc local = rpc;
        if (local == null) {
            synchronized (this) {
                local = rpc;
                if (local == null) {
                    local = rpcSupplier.get();
                    rpc = local;
                }
            }
        }
        return local;
    }

    // ------------------------------------------------------------------ plumbing

    private static Map<String, Object> args(String repoId, Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (repoId != null) {
            if (repoId.isBlank()) {
                throw new IllegalArgumentException("repoId must not be blank");
            }
            map.put("repoId", repoId);
        }
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            Object value = keyValues[i + 1];
            if (value != null) {
                map.put(String.valueOf(keyValues[i]), value);
            }
        }
        return map;
    }

    private static String requireRepoId(String repoId) {
        if (repoId == null || repoId.isBlank()) {
            throw new IllegalArgumentException("repoId is required");
        }
        return repoId;
    }

    private String call(String action, Map<String, Object> payload) {
        try {
            return rpc().dispatch(action, GitJson.toJson(payload == null ? Map.of() : payload));
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new GitStudioException("Gateway RPC failed: " + ex.getMessage(), "ERROR", ex);
        }
    }

    private static JsonElement parse(String json) {
        if (json == null || json.isBlank()) {
            throw new GitStudioException("Empty response from Gateway");
        }
        try {
            return GitJson.gson().fromJson(json, JsonElement.class);
        } catch (RuntimeException ex) {
            throw new GitStudioException("Malformed response from Gateway", "ERROR", ex);
        }
    }

    /** Throws when the Gateway answered a read request with an ActionResponse-shaped failure. */
    private static void failIfError(JsonElement element) {
        if (element != null && element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            if (obj.has("ok") && obj.has("code") && !obj.get("ok").isJsonNull() && !obj.get("ok").getAsBoolean()) {
                String message = obj.has("message") && !obj.get("message").isJsonNull()
                    ? obj.get("message").getAsString() : "Gateway reported an error";
                String code = obj.get("code").isJsonNull() ? "ERROR" : obj.get("code").getAsString();
                throw new GitStudioException(message, code, null);
            }
        }
    }

    private <T> T read(String action, Map<String, Object> payload, Class<T> type) {
        JsonElement element = parse(call(action, payload));
        failIfError(element);
        T value = GitJson.gson().fromJson(element, type);
        if (value == null) {
            throw new GitStudioException("Empty " + action + " response");
        }
        return value;
    }

    private <T> List<T> readList(String action, Map<String, Object> payload, Type listType) {
        JsonElement element = parse(call(action, payload));
        failIfError(element);
        if (!element.isJsonArray()) {
            throw new GitStudioException("Unexpected " + action + " response shape");
        }
        List<T> value = GitJson.gson().fromJson(element, listType);
        return value == null ? List.of() : value;
    }

    private ActionResponse act(String action, Map<String, Object> payload) {
        String json;
        try {
            json = call(action, payload);
        } catch (GitStudioException ex) {
            return new ActionResponse(false, ex.getMessage(), "ERROR", null, false, List.of(), List.of());
        }
        try {
            ActionResponse response = GitJson.fromJson(json, ActionResponse.class);
            if (response == null) {
                return new ActionResponse(false, "Empty response from Gateway", "ERROR", null, false, List.of(), List.of());
            }
            return response;
        } catch (RuntimeException ex) {
            return new ActionResponse(false, "Malformed response from Gateway", "ERROR", null, false, List.of(), List.of());
        }
    }

    // ------------------------------------------------------------------ reads

    @Override
    public OverviewResponse overview() {
        return read("overview", args(null), OverviewResponse.class);
    }

    @Override
    public StatusResponse status(String repoId, boolean hideMetadataOnly) {
        return read("status", args(repoId, "hideMetadataOnly", hideMetadataOnly), StatusResponse.class);
    }

    @Override
    public GraphResponse graph(String repoId, int limit, String branch, String search) {
        return read("graph", args(repoId, "limit", limit, "branch", blankToNull(branch), "search", blankToNull(search)),
            GraphResponse.class);
    }

    @Override
    public CommitDetailResponse commitDetail(String repoId, String sha) {
        return read("commit.detail", args(repoId, "sha", sha), CommitDetailResponse.class);
    }

    @Override
    public List<BranchInfo> branches(String repoId) {
        return readList("branches", args(repoId), BRANCH_LIST);
    }

    @Override
    public List<WorktreeInfo> worktrees(String repoId) {
        return readList("worktrees", args(repoId), WORKTREE_LIST);
    }

    @Override
    public List<WorktreeResourceInfo> worktreeResources(String repoId, String worktreePath) {
        return readList("worktree.resources", args(repoId, "worktreePath", worktreePath), WORKTREE_RESOURCE_LIST);
    }

    @Override
    public DiffResponse diff(String repoId, String path, boolean staged, String commitSha, String worktreePath) {
        return read("diff", args(repoId, "path", path, "staged", staged, "sha", blankToNull(commitSha),
            "worktreePath", blankToNull(worktreePath)), DiffResponse.class);
    }

    @Override
    public List<StashEntry> stashes(String repoId) {
        return readList("stashes", args(repoId), STASH_LIST);
    }

    @Override
    public List<RemoteInfo> remotes(String repoId) {
        return readList("remotes", args(repoId), REMOTE_LIST);
    }

    // ------------------------------------------------------------------ writes

    @Override
    public ActionResponse initRepo(String repoId, boolean createGitignore, boolean initialCommit) {
        return initRepo(repoId, null, createGitignore, initialCommit);
    }

    @Override
    public ActionResponse initRepo(String repoId, String defaultBranch, boolean createGitignore, boolean initialCommit) {
        return act("repo.init", args(repoId, "defaultBranch", blankToNull(defaultBranch),
            "createGitignore", createGitignore, "initialCommit", initialCommit));
    }

    @Override
    public ActionResponse stage(String repoId, List<String> paths, boolean all, boolean forceSensitive) {
        return act("stage", args(repoId, "paths", paths, "all", all, "forceSensitive", forceSensitive));
    }

    @Override
    public ActionResponse unstage(String repoId, List<String> paths, boolean all) {
        return act("unstage", args(repoId, "paths", paths, "all", all));
    }

    @Override
    public ActionResponse discard(String repoId, List<String> paths, boolean forceActiveDesigners) {
        return act("discard", args(repoId, "paths", paths, "forceActiveDesigners", forceActiveDesigners));
    }

    @Override
    public ActionResponse commit(String repoId, String message, boolean amend, String authorName, String authorEmail) {
        return act("commit", args(repoId, "message", message, "amend", amend,
            "authorName", blankToNull(authorName), "authorEmail", blankToNull(authorEmail)));
    }

    @Override
    public ActionResponse createBranch(String repoId, String name, String startPoint, boolean checkout, boolean forceActiveDesigners) {
        return act("branch.create", args(repoId, "name", name, "startPoint", blankToNull(startPoint),
            "checkout", checkout, "forceActiveDesigners", forceActiveDesigners));
    }

    @Override
    public ActionResponse checkoutBranch(String repoId, String name, boolean forceActiveDesigners) {
        return act("branch.checkout", args(repoId, "name", name, "forceActiveDesigners", forceActiveDesigners));
    }

    @Override
    public ActionResponse deleteBranch(String repoId, String name, boolean force) {
        return act("branch.delete", args(repoId, "name", name, "force", force));
    }

    @Override
    public ActionResponse mergeBranch(String repoId, String sourceBranch, boolean noFf, boolean forceActiveDesigners) {
        return act("branch.merge", args(repoId, "sourceBranch", sourceBranch, "noFf", noFf,
            "forceActiveDesigners", forceActiveDesigners));
    }

    @Override
    public ActionResponse cherryPick(String repoId, String sha, boolean forceActiveDesigners) {
        return act("commit.cherryPick", args(repoId, "sha", sha, "forceActiveDesigners", forceActiveDesigners));
    }

    @Override
    public ActionResponse revertCommit(String repoId, String sha, boolean forceActiveDesigners) {
        return act("commit.revert", args(repoId, "sha", sha, "forceActiveDesigners", forceActiveDesigners));
    }

    @Override
    public ActionResponse createTag(String repoId, String name, String targetSha, String message) {
        return act("tag.create", args(repoId, "name", name, "sha", blankToNull(targetSha), "message", blankToNull(message)));
    }

    @Override
    public ActionResponse addWorktree(String repoId, String name, String branch, String baseRef, boolean createBranch) {
        return act("worktree.add", args(repoId, "name", name, "branch", blankToNull(branch),
            "baseRef", blankToNull(baseRef), "createBranch", createBranch));
    }

    @Override
    public ActionResponse removeWorktree(String repoId, String path, boolean force) {
        return act("worktree.remove", args(repoId, "worktreePath", path, "force", force));
    }

    @Override
    public ActionResponse lockWorktree(String repoId, String path, String reason) {
        return act("worktree.lock", args(repoId, "worktreePath", path, "reason", blankToNull(reason)));
    }

    @Override
    public ActionResponse unlockWorktree(String repoId, String path) {
        return act("worktree.unlock", args(repoId, "worktreePath", path));
    }

    @Override
    public ActionResponse pruneWorktrees(String repoId) {
        return act("worktree.prune", args(repoId));
    }

    @Override
    public ActionResponse importWorktreeResource(String repoId, String worktreePath, String resourceRelativePath, boolean forceActiveDesigners) {
        return act("worktree.importResource", args(repoId, "worktreePath", worktreePath,
            "relativePath", resourceRelativePath, "forceActiveDesigners", forceActiveDesigners));
    }

    @Override
    public ActionResponse pushStash(String repoId, String message, boolean includeUntracked) {
        return pushStash(repoId, message, includeUntracked, false);
    }

    @Override
    public ActionResponse pushStash(String repoId, String message, boolean includeUntracked, boolean forceActiveDesigners) {
        return act("stash.push", args(repoId, "message", blankToNull(message), "includeUntracked", includeUntracked,
            "forceActiveDesigners", forceActiveDesigners));
    }

    @Override
    public ActionResponse popStash(String repoId, int index, boolean forceActiveDesigners) {
        return act("stash.pop", args(repoId, "index", index, "forceActiveDesigners", forceActiveDesigners));
    }

    @Override
    public ActionResponse dropStash(String repoId, int index) {
        return act("stash.drop", args(repoId, "index", index));
    }

    @Override
    public ActionResponse addRemote(String repoId, String name, String url, String username, String token) {
        return addRemote(repoId, name, url, username, token, null);
    }

    @Override
    public ActionResponse addRemote(String repoId, String name, String url, String username, String token,
                                    String sshKeyId) {
        return act("remote.add", args(repoId, "remote", name, "url", url,
            "username", blankToNull(username), "token", blankToNull(token), "sshKeyId", blankToNull(sshKeyId)));
    }

    @Override
    public ActionResponse removeRemote(String repoId, String name) {
        return act("remote.remove", args(repoId, "remote", name));
    }

    @Override
    public ActionResponse fetch(String repoId, String remote) {
        return act("remote.fetch", args(repoId, "remote", remote));
    }

    @Override
    public ActionResponse pull(String repoId, String remote, String branch, boolean forceActiveDesigners) {
        return act("remote.pull", args(repoId, "remote", remote, "branch", blankToNull(branch),
            "forceActiveDesigners", forceActiveDesigners));
    }

    @Override
    public ActionResponse push(String repoId, String remote, String branch, boolean setUpstream, boolean forceWithLease) {
        return act("remote.push", args(repoId, "remote", remote, "branch", blankToNull(branch),
            "setUpstream", setUpstream, "forceWithLease", forceWithLease));
    }

    @Override
    public ActionResponse rescan(String repoId) {
        return act("rescan", args(repoId));
    }

    // ------------------------------------------------------------------ agent worktrees (v0.2)

    @Override
    public AgentManifestResponse agentManifest() {
        return read("agent.manifest", args(null), AgentManifestResponse.class);
    }

    @Override
    public List<AgentWorktreeInfo> agentWorktrees(String repoId) {
        return readList("agent.worktrees", args(repoId), AGENT_WORKTREE_LIST);
    }

    @Override
    public AgentClaimResponse claimAgentWorktree(String repoId, String agentName, String task, String name,
                                                 String branch, String baseRef) {
        String json;
        try {
            json = call("agent.claim", args(repoId, "agentName", agentName, "task", task,
                "name", blankToNull(name), "branch", blankToNull(branch), "baseRef", blankToNull(baseRef)));
        } catch (GitStudioException ex) {
            return new AgentClaimResponse(false, ex.getMessage(), "ERROR", null);
        }
        try {
            AgentClaimResponse response = GitJson.fromJson(json, AgentClaimResponse.class);
            return response != null ? response
                : new AgentClaimResponse(false, "Empty response from Gateway", "ERROR", null);
        } catch (RuntimeException ex) {
            return new AgentClaimResponse(false, "Malformed response from Gateway", "ERROR", null);
        }
    }

    @Override
    public ActionResponse setAgentWorktreeStatus(String repoId, String worktreePath, String status, String note) {
        return act("agent.status", args(repoId, "worktreePath", worktreePath, "status", status,
            "note", blankToNull(note)));
    }

    @Override
    public ActionResponse commitAgentWorktree(String repoId, String worktreePath, String message, String authorName,
                                              String authorEmail, boolean markReady, boolean forceSensitive) {
        return act("agent.commit", args(repoId, "worktreePath", worktreePath, "message", message,
            "authorName", blankToNull(authorName), "authorEmail", blankToNull(authorEmail),
            "markReady", markReady, "forceSensitive", forceSensitive));
    }

    @Override
    public ValidationReport validateWorktree(String repoId, String worktreePath) {
        return read("agent.validate", args(requireRepoId(repoId), "worktreePath", worktreePath), ValidationReport.class);
    }

    @Override
    public MergePreviewResult mergePreview(String repoId, String worktreePath) {
        return read("agent.mergePreview", args(requireRepoId(repoId), "worktreePath", worktreePath), MergePreviewResult.class);
    }

    @Override
    public ActionResponse renewAgentLease(String repoId, String worktreePath) {
        return act("agent.renewLease", args(requireRepoId(repoId), "worktreePath", worktreePath));
    }

    @Override
    public ActionResponse approveAgentWorktree(String repoId, String worktreePath, String expectedSha) {
        return act("agent.approve", args(requireRepoId(repoId), "worktreePath", worktreePath,
            "expectedSha", blankToNull(expectedSha)));
    }

    @Override
    public ActionResponse promoteAgentWorktree(String repoId, String worktreePath, String mode, boolean cleanup,
                                               boolean force) {
        return promoteAgentWorktree(repoId, worktreePath, mode, null, cleanup, force);
    }

    @Override
    public ActionResponse promoteAgentWorktree(String repoId, String worktreePath, String mode, String expectedSha,
                                               boolean cleanup, boolean force) {
        return act("agent.promote", args(requireRepoId(repoId), "worktreePath", worktreePath, "mode", mode,
            "expectedSha", blankToNull(expectedSha), "cleanup", cleanup, "force", force));
    }

    @Override
    public ActionResponse restoreCommitFile(String repoId, String sha, String path, boolean force) {
        return act("commit.restoreFile", args(repoId, "sha", sha, "path", path, "force", force));
    }

    // ------------------------------------------------------------------ v0.3: conflicts, SSH keys, semantic diff, PR links

    @Override
    public ConflictListResponse conflicts(String repoId) {
        return read("conflicts.list", args(repoId), ConflictListResponse.class);
    }

    @Override
    public ActionResponse resolveConflict(String repoId, String path, String strategy, String content) {
        return act("conflicts.resolve", args(repoId, "path", path, "strategy", strategy, "content", content));
    }

    @Override
    public ActionResponse completeMerge(String repoId, String message, boolean force) {
        return act("conflicts.complete", args(repoId, "message", blankToNull(message), "force", force));
    }

    @Override
    public ActionResponse abortMerge(String repoId, boolean force) {
        return act("conflicts.abort", args(repoId, "force", force));
    }

    @Override
    public List<SshKeyInfo> sshKeys() {
        return readList("ssh.list", args(null), SSH_KEY_LIST);
    }

    @Override
    public SshKeyInfo generateSshKey(String label, String passphrase) {
        return read("ssh.generate", args(null, "label", label, "passphrase", blankToNull(passphrase)), SshKeyInfo.class);
    }

    @Override
    public SshKeyInfo importSshKey(String label, String privateKey, String passphrase) {
        return read("ssh.import", args(null, "label", label, "privateKey", privateKey,
            "passphrase", blankToNull(passphrase)), SshKeyInfo.class);
    }

    @Override
    public ActionResponse deleteSshKey(String id) {
        return act("ssh.delete", args(null, "id", id));
    }

    @Override
    public List<KnownHostEntry> listKnownHosts() {
        return readList("ssh.knownHosts.list", args(null), KNOWN_HOST_LIST);
    }

    @Override
    public ActionResponse addKnownHost(String host, String keyType, String keyBase64) {
        return act("ssh.knownHosts.add", args(null, "host", host, "keyType", keyType, "keyBase64", keyBase64));
    }

    @Override
    public ActionResponse removeKnownHost(String host) {
        return act("ssh.knownHosts.remove", args(null, "host", host));
    }

    @Override
    public SemanticDiffResponse semanticDiff(String repoId, String path, boolean staged, String commitSha,
                                             String worktreePath) {
        return read("diff.semantic", args(repoId, "path", path, "staged", staged, "commitSha", blankToNull(commitSha),
            "worktreePath", blankToNull(worktreePath)), SemanticDiffResponse.class);
    }

    @Override
    public PrLinkInfo prLink(String repoId, String branch, String baseBranch, String remote) {
        return read("pr.link", args(repoId, "branch", blankToNull(branch), "baseBranch", blankToNull(baseBranch),
            "remote", blankToNull(remote)), PrLinkInfo.class);
    }

    // ------------------------------------------------------------------ v0.5: visual Perspective previews

    @Override
    public VisualPreviewResponse listVisualPreviews(String repoId, String worktreePath, String resourcePath) {
        return read("agent.listPreviews", args(requireRepoId(repoId), "worktreePath", worktreePath,
            "resourcePath", blankToNull(resourcePath)), VisualPreviewResponse.class);
    }

    @Override
    public VisualPreviewImageData getVisualPreviewImage(String repoId, String worktreePath, String captureId, String kind) {
        return read("agent.previewImage", args(requireRepoId(repoId), "worktreePath", worktreePath,
            "id", captureId, "kind", kind), VisualPreviewImageData.class);
    }

    @Override
    public ActionResponse deleteVisualPreview(String repoId, String worktreePath, String captureId, String expectedHeadSha) {
        return act("agent.deletePreview", args(requireRepoId(repoId), "worktreePath", worktreePath,
            "id", blankToNull(captureId), "expectedHeadSha", blankToNull(expectedHeadSha)));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
