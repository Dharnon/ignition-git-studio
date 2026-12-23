package io.rungsmith.ignition.gitstudio.gateway;

import com.inductiveautomation.ignition.common.licensing.LicenseState;
import com.inductiveautomation.ignition.common.rpc.proto.ProtoRpcSerializer;
import com.inductiveautomation.ignition.gateway.dataroutes.*;
import com.inductiveautomation.ignition.gateway.model.*;
import com.inductiveautomation.ignition.gateway.rpc.GatewayRpcImplementation;
import com.inductiveautomation.ignition.gateway.web.systemjs.SystemJsModule;

import io.rungsmith.ignition.gitstudio.common.Constants;
import io.rungsmith.ignition.gitstudio.gateway.engine.HybridGitEngine;
import io.rungsmith.ignition.gitstudio.gateway.rpc.GatewayGitStudioRpc;
import io.rungsmith.ignition.gitstudio.gateway.security.CredentialStore;
import io.rungsmith.ignition.gitstudio.gateway.service.*;
import io.rungsmith.ignition.gitstudio.gateway.web.GitStudioRoutes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;

public final class GitStudioGatewayHook extends AbstractGatewayModuleHook {
    private static final Logger LOG = LoggerFactory.getLogger(GitStudioGatewayHook.class);
    public static final String MINIMUM_SAFE_IGNITION_VERSION = "8.3.11";

    private GatewayContext context;
    private GitStudioService service;
    private GatewayGitStudioRpc rpc;

    @Override
    public void setup(GatewayContext context) {
        this.context = context;
        var system = context.getSystemManager();
        service =
                new GitStudioService(
                        system.getDataDir().toPath(),
                        new HybridGitEngine(),
                        new CredentialStore(
                                context, system.getModuleConfigLocalDir(Constants.MODULE_ID)),
                        new IgnitionSafetyGuard(context));
        rpc = new GatewayGitStudioRpc(service);
    }

    @Override
    public Optional<String> getMountPathAlias() {
        return Optional.of(Constants.MOUNT_ALIAS);
    }

    @Override
    public Optional<String> getMountedResourceFolder() {
        return Optional.of("mounted");
    }

    @Override
    public boolean isFreeModule() {
        return true;
    }

    @Override
    public boolean isMakerEditionCompatible() {
        return true;
    }

    @Override
    public Optional<GatewayRpcImplementation> getRpcImplementation() {
        return Optional.ofNullable(rpc)
                .map(r -> GatewayRpcImplementation.of(ProtoRpcSerializer.DEFAULT_INSTANCE, r));
    }

    @Override
    public void mountRouteHandlers(RouteGroup routes) {
        GitStudioRoutes.mount(routes, service);
    }

    @Override
    public void startup(LicenseState state) {
        String runtimeVersion = resolveRuntimeIgnitionVersion(context);
        if (runtimeVersion != null && isBelowMinimumVersion(runtimeVersion, MINIMUM_SAFE_IGNITION_VERSION)) {
            LOG.warn(
                    "Running Ignition {} which is below {} — vulnerable to CVE-2026-114938 (Java4Shell). "
                            + "Upgrade Ignition Gateway to {} or newer.",
                    runtimeVersion, MINIMUM_SAFE_IGNITION_VERSION, MINIMUM_SAFE_IGNITION_VERSION);
        }
        var web = context.getWebResourceManager();
        var module = new SystemJsModule(Constants.MODULE_ID, Constants.WEB_UI_BUNDLE_PATH);
        web.getSystemJsModuleRegistry().add(module);
        web.getNavigationModel()
                .getPlatform()
                .addCategory(
                        "gitStudio",
                        category ->
                                category.label("Git Studio")
                                        .position(950)
                                        .mount(
                                                "/platform/git-studio",
                                                Constants.WEB_UI_COMPONENT_NAME,
                                                module)
                                        .requiredPermission(PermissionType.READ));
    }

    @Override
    public void shutdown() {
        rpc = null;
        service = null;
        context = null;
    }

    public static String resolveRuntimeIgnitionVersion(GatewayContext ctx) {
        try {
            Package apiPkg = GatewayContext.class.getPackage();
            if (apiPkg != null) {
                String v = apiPkg.getImplementationVersion();
                if (v != null && !v.isBlank()) return v.strip();
            }
            if (ctx != null) {
                Package implPkg = ctx.getClass().getPackage();
                if (implPkg != null) {
                    String v = implPkg.getImplementationVersion();
                    if (v != null && !v.isBlank()) return v.strip();
                }
                if (ctx.getSystemManager() != null && ctx.getSystemManager().getLibDir() != null) {
                    return readVersionFromInstallInfo(ctx.getSystemManager().getLibDir().toPath());
                }
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    public static String readVersionFromInstallInfo(Path libDir) {
        if (libDir == null) return null;
        Path file = libDir.resolve("install-info.txt");
        if (!Files.isRegularFile(file)) return null;
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            props.load(in);
            String v = props.getProperty("gateway.version");
            return (v != null && !v.isBlank()) ? v.strip() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static boolean isBelowMinimumVersion(String current, String minimum) {
        int[] cur = parseVersion(current);
        int[] min = parseVersion(minimum);
        for (int i = 0; i < 3; i++) {
            if (cur[i] != min[i]) return cur[i] < min[i];
        }
        return false;
    }

    private static int[] parseVersion(String version) {
        int[] parts = {0, 0, 0};
        if (version == null || version.isBlank()) return parts;
        String[] tokens = version.strip().split("[.\\-+_]");
        for (int i = 0; i < Math.min(3, tokens.length); i++) {
            try {
                parts[i] = Integer.parseInt(tokens[i]);
            } catch (NumberFormatException ignored) {
                parts[i] = 0;
            }
        }
        return parts;
    }
}
