package io.rungsmith.ignition.gitstudio.gateway.web;

import com.inductiveautomation.ignition.common.gson.*;
import com.inductiveautomation.ignition.common.model.ApplicationScope;
import com.inductiveautomation.ignition.gateway.dataroutes.*;

import io.rungsmith.ignition.gitstudio.common.*;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.gateway.service.GitStudioService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GitStudioRoutes {
    private static final Logger LOG = LoggerFactory.getLogger(GitStudioRoutes.class);

    public static void mount(RouteGroup routes, GitStudioService service) {
        for (String action : GitStudioService.READ_ACTIONS) route(routes, service, action, true);
        for (String action : GitStudioService.WRITE_ACTIONS) route(routes, service, action, false);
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
                                var caller = new GitStudioService.CallerContext(req.getActor(),
                                        req.getRequest().getRemoteAddr(), ApplicationScope.GATEWAY,
                                        req.getRequest().getHeader("X-Ignition-API-Token") != null);
                                Object result = service.execute(action, args, caller);
                                if (result instanceof ActionResponse r && !r.ok())
                                    res.setStatus(switch (r.code()) {
                                        case "RBAC_DENIED" -> 403;
                                        case "ERROR" -> 500;
                                        default -> 400;
                                    });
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
