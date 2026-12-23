package io.rungsmith.ignition.gitstudio.gateway.rpc;

import com.inductiveautomation.ignition.common.model.ApplicationScope;
import com.inductiveautomation.ignition.common.user.AuthenticatedUser;
import com.inductiveautomation.ignition.common.user.User;
import com.inductiveautomation.ignition.gateway.clientcomm.ClientReqSession;
import com.inductiveautomation.ignition.gateway.rpc.RpcDelegate;

import io.rungsmith.ignition.gitstudio.common.Constants;
import io.rungsmith.ignition.gitstudio.common.GitJson;
import io.rungsmith.ignition.gitstudio.common.GitStudioRpc;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.gateway.service.GitStudioService;

import java.util.*;
import java.util.function.Supplier;

public final class GatewayGitStudioRpc implements GitStudioRpc {
    private final GitStudioService service;
    private final Supplier<ClientReqSession> sessionSupplier;
    private final Supplier<String> projectSupplier;

    public GatewayGitStudioRpc(GitStudioService service) {
        this(service, RpcDelegate::session, RpcDelegate::projectName);
    }

    public GatewayGitStudioRpc(
            GitStudioService service,
            Supplier<ClientReqSession> sessionSupplier,
            Supplier<String> projectSupplier) {
        this.service = Objects.requireNonNull(service, "service");
        this.sessionSupplier = Objects.requireNonNull(sessionSupplier, "sessionSupplier");
        this.projectSupplier = Objects.requireNonNull(projectSupplier, "projectSupplier");
    }

    public GitStudioService service() {
        return service;
    }

    @Override
    public String dispatch(String action, String payloadJson) {
        ClientReqSession session;
        try {
            session = sessionSupplier.get();
        } catch (Exception ex) {
            session = null;
        }
        if (session == null || !session.isValid() || !session.isDesigner()) {
            return deny(action, "anonymous", "");
        }
        String host = Objects.toString(session.getAttribute(ClientReqSession.SESSION_REMOTE_ADDR), "");
        String username = stringAttr(session, ClientReqSession.SESSION_USERNAME);
        Object userObj = session.getAttribute(ClientReqSession.SESSION_USER);
        if ((username == null || username.isBlank()) && userObj instanceof AuthenticatedUser au) {
            username = au.getUsername();
        }
        if (username == null || username.isBlank()) {
            return deny(action, "anonymous", host);
        }
        Set<String> roles = new LinkedHashSet<>();
        if (userObj instanceof User user && user.getRoles() != null) {
            for (String role : user.getRoles()) {
                if (role != null && !role.isBlank()) roles.add(role.strip());
            }
        }
        String projectName = null;
        try {
            projectName = projectSupplier.get();
        } catch (Exception ignored) {
            projectName = null;
        }
        if (projectName == null || projectName.isBlank()) {
            projectName = stringAttr(session, ClientReqSession.SESSION_PROJECT_NAME);
        }
        var caller = new GitStudioService.CallerContext(
                username.strip(), host, ApplicationScope.DESIGNER, false,
                Collections.unmodifiableSet(roles), projectName, true);
        return service.dispatch(action, payloadJson, caller);
    }

    private String deny(String action, String actor, String host) {
        service.recordSecurityAudit(
                actor, host, ApplicationScope.DESIGNER, action,
                Constants.GATEWAY_DATA_REPO_ID, "RBAC_DENIED");
        return GitJson.toJson(new ActionResponse(
                false, "Unauthenticated Designer session", "RBAC_DENIED",
                null, false, List.of(), List.of()));
    }

    private static String stringAttr(ClientReqSession session, String key) {
        Object value = session.getAttribute(key);
        return value instanceof String s ? s : value == null ? null : value.toString();
    }
}
