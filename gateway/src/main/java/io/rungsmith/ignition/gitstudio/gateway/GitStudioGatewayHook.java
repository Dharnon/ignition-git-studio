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

import java.util.Optional;

public final class GitStudioGatewayHook extends AbstractGatewayModuleHook {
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
}
