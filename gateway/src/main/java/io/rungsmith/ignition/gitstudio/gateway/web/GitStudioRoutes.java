package io.rungsmith.ignition.gitstudio.gateway.web;

import com.inductiveautomation.ignition.common.auth.security.level.SecurityLevelConfig;
import com.inductiveautomation.ignition.common.gson.*;
import com.inductiveautomation.ignition.common.model.ApplicationScope;
import com.inductiveautomation.ignition.gateway.dataroutes.*;
import com.inductiveautomation.ignition.gateway.web.session.WebUiSession;

import io.rungsmith.ignition.gitstudio.common.*;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.gateway.service.GitStudioService;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class GitStudioRoutes {
    private static final Logger LOG = LoggerFactory.getLogger(GitStudioRoutes.class);
    private static final int PREVIEW_BODY_LIMIT = 4 * 1024 * 1024;
    private static final int LARGE_BODY_LIMIT = 768 * 1024;
    private static final int DEFAULT_BODY_LIMIT = 64 * 1024;
    private static final Set<String> LARGE_BODY_ACTIONS =
            Set.of("agent.writeFile", "conflicts.resolve", "ssh.import");
    private static final String PREVIEW_IMAGE_ROUTE = "/api/agent/worktree/preview-image";

    public static void mount(RouteGroup routes, GitStudioService service) {
        for (String action : GitStudioService.READ_ACTIONS) route(routes, service, action, true);
        for (String action : GitStudioService.WRITE_ACTIONS) route(routes, service, action, false);
        mountPreviewImageRoute(routes, service);
    }

    static int statusForCode(String code) {
        if (code == null) return 400;
        return switch (code) {
            case "RBAC_DENIED", "WORKTREE_OWNERSHIP_DENIED", "SELF_APPROVAL_DENIED" -> 403;
            case "NOT_FOUND" -> 404;
            case "STALE_REVISION", "LEASE_EXPIRED", "MERGE_CONFLICT", "RESOURCE_RESERVED" -> 409;
            case "PAYLOAD_TOO_LARGE" -> 413;
            case "PROMOTE_ROLLED_BACK", "ERROR" -> 500;
            default -> 400;
        };
    }

    static int bodyLimitFor(String action) {
        if ("agent.uploadPreview".equals(action)) return PREVIEW_BODY_LIMIT;
        return LARGE_BODY_ACTIONS.contains(action) ? LARGE_BODY_LIMIT : DEFAULT_BODY_LIMIT;
    }

    private static String routePath(String action) {
        return switch (action) {
            case "conflicts.list" -> "conflicts";
            case "ssh.list" -> "ssh/keys";
            case "ssh.knownHosts.list" -> "ssh/known-hosts";
            case "ssh.knownHosts.add" -> "ssh/known-hosts/add";
            case "ssh.knownHosts.remove" -> "ssh/known-hosts/remove";
            case "commit.restoreFile" -> "commit/restore-file";
            case "commit.detail" -> "commit/:sha";
            case "worktree.resources" -> "worktrees/resources";
            default -> action.replace('.', '/')
                    .replace("cherryPick", "cherry-pick")
                    .replace("importResource", "import-resource");
        };
    }

    private static Set<String> extractWebSessionRoles(Optional<? extends WebUiSession> webSession) {
        if (webSession == null || webSession.isEmpty()) return Set.of();
        try {
            var userCtx = webSession.get().getUserContext();
            if (userCtx == null || userCtx.getSecurityLevels() == null) return Set.of();
            Set<String> roles = new LinkedHashSet<>();
            for (SecurityLevelConfig level : userCtx.getSecurityLevels()) {
                for (String[] segments : level.toPaths()) {
                    if (segments == null || segments.length == 0) continue;
                    roles.add(String.join("/", segments));
                    roles.add(segments[segments.length - 1]);
                }
            }
            return Collections.unmodifiableSet(roles);
        } catch (Throwable ignored) {
            return Set.of();
        }
    }

    private static GitStudioService.CallerContext resolveCaller(
            RequestContext req, GitStudioService service, String action) {
        String actor = req.getActor();
        String remoteAddr = Objects.toString(req.getRequest().getRemoteAddr(), "");
        if (actor == null || actor.isBlank()) {
            service.recordSecurityAudit(
                    "anonymous", remoteAddr, ApplicationScope.GATEWAY,
                    action, Constants.GATEWAY_DATA_REPO_ID, "RBAC_DENIED");
            return null;
        }
        Optional<? extends WebUiSession> webSession = Optional.empty();
        try {
            webSession = WebUiSession.find(req);
        } catch (Throwable ignored) {
            webSession = Optional.empty();
        }
        boolean apiTokenAuth =
                req.getRequest().getHeader("X-Ignition-API-Token") != null
                        || (webSession.isEmpty()
                                && req.getRequest().getHeader("Authorization") != null);
        Set<String> roles = extractWebSessionRoles(webSession);
        return new GitStudioService.CallerContext(
                actor.strip(), remoteAddr, ApplicationScope.GATEWAY,
                apiTokenAuth, roles, null, true);
    }

    private static void writeJsonError(HttpServletResponse res, int status, ActionResponse body)
            throws IOException {
        byte[] bytes = GitJson.toJson(body).getBytes(StandardCharsets.UTF_8);
        res.setStatus(status);
        res.setContentType(RouteGroup.TYPE_JSON);
        res.setHeader("Cache-Control", "no-store");
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setContentLength(bytes.length);
        res.getOutputStream().write(bytes);
        res.flushBuffer();
    }

    private static void mountPreviewImageRoute(RouteGroup routes, GitStudioService service) {
        routes.newRoute(PREVIEW_IMAGE_ROUTE)
                .method(HttpMethod.GET)
                .requirePermission(PermissionType.READ)
                .type(RouteGroup.TYPE_IMG_PNG)
                .nocache()
                .handler(
                        (req, res) -> {
                            try {
                                var caller = resolveCaller(req, service, "agent.previewImage");
                                if (caller == null) {
                                    writeJsonError(res, 403, new ActionResponse(
                                            false, "Unauthenticated request", "RBAC_DENIED",
                                            null, false, List.of(), List.of()));
                                    return null;
                                }
                                String repoId = req.getRequest().getParameter("repoId");
                                String worktreePath = req.getRequest().getParameter("worktreePath");
                                String captureId = req.getRequest().getParameter("id");
                                if (captureId == null || captureId.isBlank()) {
                                    captureId = req.getRequest().getParameter("captureId");
                                }
                                String kind = req.getRequest().getParameter("kind");
                                byte[] png = service.readPreviewImageBytes(
                                        repoId, worktreePath, captureId, kind, caller);
                                if (png == null) {
                                    writeJsonError(res, 404, new ActionResponse(
                                            false, "Preview image not found", "NOT_FOUND",
                                            captureId, false, List.of(), List.of()));
                                    return null;
                                }
                                res.setStatus(HttpServletResponse.SC_OK);
                                res.setContentType(RouteGroup.TYPE_IMG_PNG);
                                res.setHeader("Cache-Control", "no-store");
                                res.setHeader("X-Content-Type-Options", "nosniff");
                                res.setContentLength(png.length);
                                res.getOutputStream().write(png);
                                res.flushBuffer();
                                return null;
                            } catch (GitStudioService.PreviewAccessDeniedException ex) {
                                writeJsonError(res, 403, new ActionResponse(
                                        false, GitStudioService.safeMessage(ex), ex.code(),
                                        null, false, List.of(), List.of()));
                                return null;
                            } catch (IllegalArgumentException ex) {
                                writeJsonError(res, 400, GitStudioService.error(GitStudioService.safeMessage(ex)));
                                return null;
                            } catch (Exception ex) {
                                LOG.warn("Git Studio operation failed for {} ({})",
                                        PREVIEW_IMAGE_ROUTE, ex.getClass().getSimpleName());
                                writeJsonError(res, 500, GitStudioService.error(GitStudioService.safeMessage(ex)));
                                return null;
                            }
                        })
                .mount();
    }

    private static void route(
            RouteGroup routes, GitStudioService service, String action, boolean read) {
        String path = routePath(action);
        routes.newRoute(GitStudioService.AGENT_ROUTES.getOrDefault(action, "/api/" + path))
                .method(read ? HttpMethod.GET : HttpMethod.POST)
                .requirePermission(read ? PermissionType.READ : PermissionType.WRITE)
                .type(RouteGroup.TYPE_JSON)
                .nocache()
                .renderer(GitJson::toJson)
                .handler(
                        (req, res) -> {
                            try {
                                var caller = resolveCaller(req, service, action);
                                if (caller == null) {
                                    res.setStatus(403);
                                    return new ActionResponse(
                                            false, "Unauthenticated request", "RBAC_DENIED",
                                            null, false, List.of(), List.of());
                                }

                                JsonObject args = new JsonObject();
                                if (read) {
                                    for (var entry : req.getRequest().getParameterMap().entrySet()) {
                                        if (entry.getValue() != null && entry.getValue().length > 0) {
                                            args.addProperty(entry.getKey(), entry.getValue()[0]);
                                        }
                                    }
                                    if (action.equals("commit.detail")) {
                                        args.addProperty("sha", req.getParameter("sha"));
                                    }
                                } else {
                                    int maxBytes = bodyLimitFor(action);
                                    byte[] bodyBytes;
                                    try (var in = req.getRequest().getInputStream()) {
                                        bodyBytes = in.readNBytes(maxBytes + 1);
                                    }
                                    if (bodyBytes.length > maxBytes) {
                                        res.setStatus(413);
                                        return new ActionResponse(
                                                false,
                                                "Request body exceeds " + maxBytes + " bytes",
                                                "PAYLOAD_TOO_LARGE",
                                                null,
                                                false,
                                                List.of(),
                                                List.of());
                                    }
                                    String rawBody = new String(bodyBytes, StandardCharsets.UTF_8);
                                    if (!rawBody.isBlank()) {
                                        JsonObject parsed = GitJson.fromJson(rawBody, JsonObject.class);
                                        args = parsed != null ? parsed : new JsonObject();
                                    }
                                }

                                Object result = service.execute(action, args, caller);
                                if (result instanceof ActionResponse r && !r.ok()) {
                                    res.setStatus(statusForCode(r.code()));
                                }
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
