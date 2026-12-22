package io.rungsmith.ignition.gitstudio.gateway.rpc;

import com.inductiveautomation.ignition.common.model.ApplicationScope;
import io.rungsmith.ignition.gitstudio.common.GitStudioRpc;
import io.rungsmith.ignition.gitstudio.gateway.service.GitStudioService;

public record GatewayGitStudioRpc(GitStudioService service) implements GitStudioRpc {
    public String dispatch(String action, String payloadJson) {
        return service.dispatch(action, payloadJson,
                new GitStudioService.CallerContext("designer", "", ApplicationScope.DESIGNER, false));
    }
}
