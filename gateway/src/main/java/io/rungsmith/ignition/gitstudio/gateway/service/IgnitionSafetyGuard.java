package io.rungsmith.ignition.gitstudio.gateway.service;

import com.inductiveautomation.ignition.common.audit.AuditRecord;
import com.inductiveautomation.ignition.common.util.AuditStatus;
import com.inductiveautomation.ignition.gateway.audit.AuditRecordBuilder;
import com.inductiveautomation.ignition.common.model.ApplicationScope;
import com.inductiveautomation.ignition.gateway.clientcomm.ClientReqSession;
import com.inductiveautomation.ignition.gateway.model.GatewayContext;

import io.rungsmith.ignition.gitstudio.common.Constants;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DesignerSessionInfo;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.*;

public final class IgnitionSafetyGuard {
    private static final Set<String> POLICY_ACTIONS = Set.of(
            "agent.promote", "branch.merge", "branch.checkout", "branch.create",
            "conflicts.complete", "conflicts.abort", "commit.restoreFile", "discard", "remote.pull");
    private final Consumer<AuditRecord> audit;
    private final GatewayContext context;
    private final Supplier<List<DesignerSessionInfo>> sessions;
    private final BooleanSupplier protect;
    private final Consumer<String> scan;

    public IgnitionSafetyGuard(GatewayContext context) {
        this(context, null, null, null);
    }

    public IgnitionSafetyGuard(
            GatewayContext context,
            Supplier<List<DesignerSessionInfo>> sessions,
            BooleanSupplier protect,
            Consumer<String> scan) {
        this(context, sessions, protect, scan, null);
    }

    public IgnitionSafetyGuard(
            GatewayContext context,
            Supplier<List<DesignerSessionInfo>> sessions,
            BooleanSupplier protect,
            Consumer<String> scan,
            Consumer<AuditRecord> audit) {
        this.audit = audit;
        this.context = context;
        this.sessions = sessions;
        this.protect = protect;
        this.scan = scan;
    }

    public String checkLiveMutationPolicy(String actor, boolean apiTokenAuth, String action) {
        if (!POLICY_ACTIONS.contains(action)) return null;
        if ("agent.promote".equals(action) && apiTokenAuth
                && Boolean.getBoolean("gitstudio.blockApiTokenPromote"))
            return "Promotion requires a human session";
        var actors = Arrays.stream(System.getProperty("gitstudio.promoteActors", "").split(","))
                .map(String::strip).filter(name -> !name.isEmpty()).toList();
        if (!actors.isEmpty() && actors.stream().noneMatch(name -> name.equalsIgnoreCase(actor)))
            return "Actor is not authorized to change the live repository";
        return null;
    }

    public void recordAudit(String actor, String actorHost, int scope, String action, String repoId,
            String summary, boolean ok, boolean securityFailure) {
        if (audit == null && context == null) return;
        try {
            var status = securityFailure ? AuditStatus.BAD_SECURITY_CHECKS_FAILED
                    : ok ? AuditStatus.GOOD : AuditStatus.BAD;
            var record = new AuditRecordBuilder()
                    .setActor(actor).setActorHost(actorHost).setOriginatingContext(scope)
                    .setOriginatingSystem(gatewayName()).setTimestamp(new Date())
                    .setAction(action).setActionTarget(repoId).setActionValue(summary)
                    .setStatusCode(status.getRawValue()).build();
            if (audit != null) {
                audit.accept(record);
                return;
            }
            var manager = context.getAuditManager();
            var profile = repoId.startsWith(Constants.PROJECT_REPO_PREFIX)
                    ? manager.getProfileForProject(repoId.substring(Constants.PROJECT_REPO_PREFIX.length()))
                    : null;
            if (profile == null) profile = manager.getGatewayAuditProfile();
            if (profile != null) profile.audit(record);
        } catch (Exception ex) {
            org.slf4j.LoggerFactory.getLogger(IgnitionSafetyGuard.class)
                    .warn("Could not audit Git Studio operation ({})", ex.getClass().getSimpleName());
        }
    }

    public String gatewayName() {
        return context == null ? "Gateway" : context.getSystemPropertiesManager().getSystemName();
    }

    public String version() {
        return Objects.requireNonNullElse(
                GatewayContext.class.getPackage().getImplementationVersion(), "8.3.6");
    }

    public String activeMode() {
        return context == null ? "" : context.getConfigurationManager().getActiveMode().orElse("");
    }

    public boolean protectedMode() {
        if (Boolean.getBoolean("gitstudio.protectedMode")
                || protect != null && protect.getAsBoolean()) return true;
        String mode = activeMode();
        return !mode.isBlank()
                && Arrays.stream(
                                System.getProperty("gitstudio.protectedModes", "prod,production")
                                        .split(","))
                        .map(String::trim)
                        .anyMatch(mode::equalsIgnoreCase);
    }

    public List<DesignerSessionInfo> activeDesigners() {
        if (sessions != null) return sessions.get();
        if (context == null) return List.of();
        return context.getGatewaySessionManager().findSessions(ApplicationScope.DESIGNER).stream()
                .map(
                        s ->
                                new DesignerSessionInfo(
                                        s.getPublicId(),
                                        Objects.toString(
                                                s.getAttribute(ClientReqSession.SESSION_USERNAME),
                                                ""),
                                        Objects.toString(
                                                s.getAttribute(
                                                        ClientReqSession.SESSION_PROJECT_NAME),
                                                ""),
                                        Objects.toString(
                                                s.getAttribute(
                                                        ClientReqSession.SESSION_REMOTE_ADDR),
                                                "")))
                .toList();
    }

    public void rescan(String repoId) throws Exception {
        if (scan != null) {
            scan.accept(repoId);
            return;
        }
        if (context == null) return;
        context.getProjectManager().requestScan().get(15, TimeUnit.SECONDS);
        if (Constants.GATEWAY_DATA_REPO_ID.equals(repoId))
            context.getConfigurationManager().requestScan().get(15, TimeUnit.SECONDS);
        notifyDesigners();
    }

    public void notifyDesigners() {
        if (context == null) return;
        try {
            context.getGatewaySessionManager().sendNotification(
                    ApplicationScope.DESIGNER, Constants.MODULE_ID, Constants.PUSH_EVENT_REPO_CHANGED);
        } catch (Exception ex) {
            // A disconnected session must not turn a successful commit into a retry.
            org.slf4j.LoggerFactory.getLogger(IgnitionSafetyGuard.class)
                    .warn("Could not notify Designers ({})", ex.getClass().getSimpleName());
        }
    }
}
