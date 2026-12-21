package io.rungsmith.ignition.gitstudio.gateway.web;

import com.inductiveautomation.ignition.common.gson.*;
import com.inductiveautomation.ignition.gateway.dataroutes.*;

import io.rungsmith.ignition.gitstudio.common.*;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.gateway.service.GitStudioService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GitStudioRoutes {
    private static final Logger LOG = LoggerFactory.getLogger(GitStudioRoutes.class);

    public static void mount(RouteGroup routes, GitStudioService service) {
        for (String action : GitStudioService.AGENT_ROUTES.keySet())
            route(routes, service, action, action.equals("agent.manifest") || action.equals("agent.worktrees"));
        route(routes, service, "commit.restoreFile", false);
        for (String action :
                "overview status graph commit.detail branches worktrees worktree.resources diff stashes remotes conflicts.list ssh.list diff.semantic pr.link"
                        .split(" ")) route(routes, service, action, true);
        for (String action :
                "repo.init stage unstage discard commit branch.create branch.checkout branch.delete branch.merge commit.cherryPick commit.revert tag.create worktree.add worktree.remove worktree.lock worktree.unlock worktree.prune worktree.importResource stash.push stash.pop stash.drop remote.add remote.remove remote.fetch remote.pull remote.push rescan conflicts.resolve conflicts.complete conflicts.abort ssh.generate ssh.import ssh.delete"
                        .split(" ")) route(routes, service, action, false);
    }

    private static void route(
            RouteGroup routes, GitStudioService service, String action, boolean read) {
        String path =
                switch (action) {
                    case "conflicts.list" -> "conflicts";
                    case "ssh.list" -> "ssh/keys";
                    case "commit.restoreFile" -> "commit/restore-file";
                    case "commit.detail" -> "commit/:sha";
                    case "worktree.resources" -> "worktrees/resources";
                    default ->
                            action.replace('.', '/')
                                    .replace("cherryPick", "cherry-pick")
                                    .replace("importResource", "import-resource");
                };
        routes.newRoute(GitStudioService.AGENT_ROUTES.getOrDefault(action, "/api/" + path))
                .method(read ? HttpMethod.GET : HttpMethod.POST)
                .requirePermission(read ? PermissionType.READ : PermissionType.WRITE)
                .type(RouteGroup.TYPE_JSON)
                .nocache()
                .renderer(GitJson::toJson)
                .handler(
                        (req, res) -> {
                            try {
                                JsonObject args = new JsonObject();
                                if (read) {
                                    for (var entry : req.getRequest().getParameterMap().entrySet())
                                        args.addProperty(entry.getKey(), entry.getValue()[0]);
                                    if (action.equals("commit.detail"))
                                        args.addProperty("sha", req.getParameter("sha"));
                                } else {
                                    JsonObject parsed =
                                            GitJson.fromJson(req.readBody(), JsonObject.class);
                                    args = parsed != null ? parsed : new JsonObject();
                                }
                                Object result = service.execute(action, args);
                                if (result instanceof ActionResponse r && !r.ok())
                                    res.setStatus(r.code().equals("ERROR") ? 500 : 400);
                                return result;
                            } catch (IllegalArgumentException | JsonParseException ex) {
                                res.setStatus(400);
                                return GitStudioService.error(GitStudioService.safeMessage(ex));
                            } catch (Exception ex) {
                                LOG.warn("Git Studio operation failed for {} ({})", path, ex.getClass().getSimpleName());
                                res.setStatus(500);
                                return GitStudioService.error(GitStudioService.safeMessage(ex));
                            }
                        })
                .mount();
    }
}
