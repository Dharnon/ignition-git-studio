package io.rungsmith.ignition.gitstudio.gateway.service;

import io.rungsmith.ignition.gitstudio.common.Constants;
import io.rungsmith.ignition.gitstudio.gateway.service.GitStudioService.CallerContext;

import java.util.*;

/**
 * Deny-by-default central authorization matrix for Ignition Git Studio v0.5.1.
 */
public final class AccessPolicy {
    public enum PrincipalRole {
        AGENT,
        REVIEWER,
        RELEASER,
        ADMIN
    }

    public record Decision(boolean allowed, String reason, Set<PrincipalRole> roles) {
        public boolean agentOnly() {
            return roles.contains(PrincipalRole.AGENT)
                    && !roles.contains(PrincipalRole.REVIEWER)
                    && !roles.contains(PrincipalRole.RELEASER)
                    && !roles.contains(PrincipalRole.ADMIN);
        }
    }

    private static final Set<PrincipalRole> ALL_ROLES =
            Set.of(PrincipalRole.AGENT, PrincipalRole.REVIEWER, PrincipalRole.RELEASER, PrincipalRole.ADMIN);
    private static final Set<PrincipalRole> READ_HUMAN_ROLES =
            Set.of(PrincipalRole.REVIEWER, PrincipalRole.RELEASER, PrincipalRole.ADMIN);
    private static final Set<PrincipalRole> REVIEWER_OR_ADMIN =
            Set.of(PrincipalRole.REVIEWER, PrincipalRole.ADMIN);
    private static final Set<PrincipalRole> RELEASER_OR_ADMIN =
            Set.of(PrincipalRole.RELEASER, PrincipalRole.ADMIN);
    private static final Set<PrincipalRole> ADMIN_ONLY =
            Set.of(PrincipalRole.ADMIN);

    private static final Map<String, Set<PrincipalRole>> ACTION_MATRIX;

    static {
        Map<String, Set<PrincipalRole>> m = new LinkedHashMap<>();

        // Agent-accessible actions (scoped by ownership, repo allowlist, and resource allowlist when agentOnly)
        m.put("agent.manifest", ALL_ROLES);
        m.put("overview", ALL_ROLES);
        m.put("agent.worktrees", ALL_ROLES);
        m.put("agent.claim", ALL_ROLES);
        m.put("agent.listFiles", ALL_ROLES);
        m.put("agent.readFile", ALL_ROLES);
        m.put("agent.writeFile", ALL_ROLES);
        m.put("agent.deleteFile", ALL_ROLES);
        m.put("agent.validate", ALL_ROLES);
        m.put("agent.commit", ALL_ROLES);
        m.put("agent.status", ALL_ROLES);
        m.put("agent.renewLease", ALL_ROLES);
        m.put("agent.mergePreview", ALL_ROLES);
        m.put("agent.listPreviews", ALL_ROLES);
        m.put("agent.previewImage", ALL_ROLES);
        m.put("agent.uploadPreview", ALL_ROLES);
        m.put("agent.deletePreview", ALL_ROLES);
        m.put("diff", ALL_ROLES);
        m.put("diff.semantic", ALL_ROLES);

        // Read-only repository inspection (human reviewers/releasers/admins only)
        m.put("status", READ_HUMAN_ROLES);
        m.put("graph", READ_HUMAN_ROLES);
        m.put("commit.detail", READ_HUMAN_ROLES);
        m.put("branches", READ_HUMAN_ROLES);
        m.put("worktrees", READ_HUMAN_ROLES);
        m.put("worktree.resources", READ_HUMAN_ROLES);
        m.put("stashes", READ_HUMAN_ROLES);
        m.put("remotes", READ_HUMAN_ROLES);
        m.put("conflicts.list", READ_HUMAN_ROLES);
        m.put("pr.link", READ_HUMAN_ROLES);

        // Review approval
        m.put("agent.approve", REVIEWER_OR_ADMIN);

        // Release and live repository mutations
        m.put("agent.promote", RELEASER_OR_ADMIN);
        m.put("branch.create", RELEASER_OR_ADMIN);
        m.put("branch.checkout", RELEASER_OR_ADMIN);
        m.put("branch.delete", RELEASER_OR_ADMIN);
        m.put("branch.merge", RELEASER_OR_ADMIN);
        m.put("commit", RELEASER_OR_ADMIN);
        m.put("stage", RELEASER_OR_ADMIN);
        m.put("unstage", RELEASER_OR_ADMIN);
        m.put("discard", RELEASER_OR_ADMIN);
        m.put("commit.cherryPick", RELEASER_OR_ADMIN);
        m.put("commit.revert", RELEASER_OR_ADMIN);
        m.put("commit.restoreFile", RELEASER_OR_ADMIN);
        m.put("tag.create", RELEASER_OR_ADMIN);
        m.put("conflicts.resolve", RELEASER_OR_ADMIN);
        m.put("conflicts.complete", RELEASER_OR_ADMIN);
        m.put("conflicts.abort", RELEASER_OR_ADMIN);
        m.put("stash.push", RELEASER_OR_ADMIN);
        m.put("stash.pop", RELEASER_OR_ADMIN);
        m.put("stash.drop", RELEASER_OR_ADMIN);
        m.put("remote.fetch", RELEASER_OR_ADMIN);
        m.put("remote.pull", RELEASER_OR_ADMIN);
        m.put("remote.push", RELEASER_OR_ADMIN);
        m.put("rescan", RELEASER_OR_ADMIN);

        // Administration, repository initialization, SSH keys, known_hosts, and low-level worktree ops
        m.put("repo.init", ADMIN_ONLY);
        m.put("worktree.add", ADMIN_ONLY);
        m.put("worktree.remove", ADMIN_ONLY);
        m.put("worktree.lock", ADMIN_ONLY);
        m.put("worktree.unlock", ADMIN_ONLY);
        m.put("worktree.prune", ADMIN_ONLY);
        m.put("worktree.importResource", ADMIN_ONLY);
        m.put("remote.add", ADMIN_ONLY);
        m.put("remote.remove", ADMIN_ONLY);
        m.put("ssh.list", ADMIN_ONLY);
        m.put("ssh.generate", ADMIN_ONLY);
        m.put("ssh.import", ADMIN_ONLY);
        m.put("ssh.delete", ADMIN_ONLY);
        m.put("ssh.knownHosts.list", ADMIN_ONLY);
        m.put("ssh.knownHosts.add", ADMIN_ONLY);
        m.put("ssh.knownHosts.remove", ADMIN_ONLY);

        ACTION_MATRIX = Collections.unmodifiableMap(m);
    }

    private AccessPolicy() {}

    public static Set<String> mappedActions() {
        return ACTION_MATRIX.keySet();
    }

    public static Set<PrincipalRole> requiredRoles(String action) {
        return ACTION_MATRIX.get(action);
    }

    private static Set<String> csvProp(String key) {
        String raw = System.getProperty(key, "");
        if (raw.isBlank()) return Set.of();
        Set<String> out = new LinkedHashSet<>();
        for (String item : raw.split(",")) {
            String trimmed = item.strip();
            if (!trimmed.isEmpty()) out.add(trimmed.toLowerCase(Locale.ROOT));
        }
        return out;
    }

    private static boolean anyMatch(Set<String> allowlist, Collection<String> candidates) {
        if (allowlist.isEmpty() || candidates == null || candidates.isEmpty()) return false;
        for (String c : candidates) {
            if (c != null && allowlist.contains(c.strip().toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private static boolean isAllowlistConfigured() {
        return !csvProp("gitstudio.adminRoles").isEmpty()
                || !csvProp("gitstudio.releaserRoles").isEmpty()
                || !csvProp("gitstudio.reviewerRoles").isEmpty()
                || !csvProp("gitstudio.adminActors").isEmpty()
                || !csvProp("gitstudio.releaserActors").isEmpty()
                || !csvProp("gitstudio.reviewerActors").isEmpty()
                || !csvProp("gitstudio.agentActors").isEmpty()
                || !csvProp("gitstudio.promoteActors").isEmpty();
    }

    public static Set<PrincipalRole> resolveRoles(CallerContext caller) {
        if (caller == null || !caller.verified() || caller.actor() == null || caller.actor().isBlank()) {
            return Set.of();
        }
        String actor = caller.actor().strip().toLowerCase(Locale.ROOT);
        EnumSet<PrincipalRole> granted = EnumSet.noneOf(PrincipalRole.class);

        if (caller.apiTokenAuth()) {
            granted.add(PrincipalRole.AGENT);
            if (Boolean.getBoolean("gitstudio.allowApiTokenPrivileged")) {
                if (csvProp("gitstudio.adminActors").contains(actor)) {
                    granted.add(PrincipalRole.ADMIN);
                }
                if (csvProp("gitstudio.releaserActors").contains(actor)) {
                    granted.add(PrincipalRole.RELEASER);
                }
                if (csvProp("gitstudio.reviewerActors").contains(actor)) {
                    granted.add(PrincipalRole.REVIEWER);
                }
            }
            expandImplications(granted);
            return Collections.unmodifiableSet(granted);
        }

        // Verified human session
        if (!isAllowlistConfigured()) {
            granted.add(PrincipalRole.ADMIN);
            expandImplications(granted);
            return Collections.unmodifiableSet(granted);
        }

        Set<String> callerRoles = caller.roles() == null ? Set.of() : caller.roles();
        if (csvProp("gitstudio.adminActors").contains(actor)
                || anyMatch(csvProp("gitstudio.adminRoles"), callerRoles)) {
            granted.add(PrincipalRole.ADMIN);
        }
        if (csvProp("gitstudio.releaserActors").contains(actor)
                || csvProp("gitstudio.promoteActors").contains(actor)
                || anyMatch(csvProp("gitstudio.releaserRoles"), callerRoles)) {
            granted.add(PrincipalRole.RELEASER);
        }
        if (csvProp("gitstudio.reviewerActors").contains(actor)
                || anyMatch(csvProp("gitstudio.reviewerRoles"), callerRoles)) {
            granted.add(PrincipalRole.REVIEWER);
        }
        if (csvProp("gitstudio.agentActors").contains(actor)) {
            granted.add(PrincipalRole.AGENT);
        }

        expandImplications(granted);
        return Collections.unmodifiableSet(granted);
    }

    private static void expandImplications(EnumSet<PrincipalRole> roles) {
        if (roles.contains(PrincipalRole.ADMIN)) {
            roles.add(PrincipalRole.RELEASER);
            roles.add(PrincipalRole.REVIEWER);
        }
    }

    public static boolean isApiTokenPromoteBlocked() {
        return !"false".equalsIgnoreCase(System.getProperty("gitstudio.blockApiTokenPromote", "true").strip());
    }

    public static Decision authorize(CallerContext caller, String action) {
        if (caller == null || !caller.verified() || caller.actor() == null || caller.actor().isBlank()) {
            return new Decision(false, "Caller identity is not verified", Set.of());
        }
        Set<PrincipalRole> allowedRoles = ACTION_MATRIX.get(action);
        if (allowedRoles == null || allowedRoles.isEmpty()) {
            return new Decision(false, "Action is not permitted by authorization policy", Set.of());
        }
        if (caller.apiTokenAuth() && "agent.promote".equals(action) && isApiTokenPromoteBlocked()) {
            return new Decision(false, "Promotion requires a human session", resolveRoles(caller));
        }
        Set<PrincipalRole> callerRoles = resolveRoles(caller);
        if (callerRoles.isEmpty()) {
            return new Decision(false, "Actor has no authorized Git Studio role", callerRoles);
        }
        for (PrincipalRole role : callerRoles) {
            if (allowedRoles.contains(role)) {
                return new Decision(true, null, callerRoles);
            }
        }
        return new Decision(false, "Actor is not authorized to perform " + action, callerRoles);
    }

    public static boolean isAgentAllowedRepo(String repoId) {
        if (repoId == null || repoId.isBlank()) return false;
        if (Constants.GATEWAY_DATA_REPO_ID.equals(repoId)
                && !Boolean.getBoolean("gitstudio.allowAgentGatewayData")) {
            return false;
        }
        String raw = System.getProperty("gitstudio.agentAllowedRepos", "");
        if (!raw.isBlank()) {
            for (String item : raw.split(",")) {
                if (repoId.equals(item.strip())) return true;
            }
            return false;
        }
        return true;
    }
}
