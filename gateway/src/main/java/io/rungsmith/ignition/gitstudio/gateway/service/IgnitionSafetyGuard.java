package io.rungsmith.ignition.gitstudio.gateway.service;

import com.inductiveautomation.ignition.common.model.ApplicationScope;
import com.inductiveautomation.ignition.gateway.clientcomm.ClientReqSession;
import com.inductiveautomation.ignition.gateway.model.GatewayContext;

import io.rungsmith.ignition.gitstudio.common.Constants;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.DesignerSessionInfo;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.*;

public final class IgnitionSafetyGuard {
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
        this.context = context;
        this.sessions = sessions;
        this.protect = protect;
        this.scan = scan;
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
