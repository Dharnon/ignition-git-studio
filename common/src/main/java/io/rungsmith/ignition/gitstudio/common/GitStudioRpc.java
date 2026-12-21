package io.rungsmith.ignition.gitstudio.common;

import com.inductiveautomation.ignition.common.rpc.RpcInterface;
import com.inductiveautomation.ignition.common.rpc.RpcSerializer;
import com.inductiveautomation.ignition.common.rpc.proto.ProtoRpcSerializer;

@RpcInterface(packageId = Constants.RPC_PACKAGE_ID)
public interface GitStudioRpc {
    RpcSerializer SERIALIZER = ProtoRpcSerializer.DEFAULT_INSTANCE;

    /**
     * Unified JSON action dispatcher shared by Designer RPC and Gateway REST routes.
     *
     * @param action      action identifier (e.g., "overview", "status", "graph", "commit", "worktree.add")
     * @param payloadJson JSON-encoded request parameters or body
     * @return JSON-encoded response DTO
     */
    String dispatch(String action, String payloadJson);
}
