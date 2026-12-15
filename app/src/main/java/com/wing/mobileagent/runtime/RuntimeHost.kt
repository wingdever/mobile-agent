package com.wing.mobileagent.runtime

import android.content.Context
import com.wing.mobileagent.config.AppPaths
import com.wing.mobileagent.core.AgentCore
import com.wing.mobileagent.data.AppDatabase
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.policy.ApprovalBus
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.rpc.RpcRequest
import com.wing.mobileagent.rpc.RpcRouter
import com.wing.mobileagent.storage.DeviceStorage
import com.wing.mobileagent.storage.StorageAccess
import com.wing.mobileagent.tools.ToolRegistry
import com.wing.mobileagent.workspace.Workspace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.JsonObject

class RuntimeHost(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val approvals = ApprovalBus()
    val paths = AppPaths(context)
    val permissions = PermissionGate(paths.permissionsFile, approvals)
    val workspace = Workspace(context, paths.workspaceRoot)
    val externalStorage = StorageAccess(context)
    val deviceStorage = DeviceStorage(context)
    val providers = ProviderRegistry(paths.providersFile)
    val tools = ToolRegistry(workspace, permissions)
    val router = RpcRouter(
        AgentCore(
            dao = AppDatabase.get(context).dao(),
            providers = providers,
            llm = LlmClient(),
            tools = tools,
            deviceStorage = deviceStorage,
        ),
        providers,
        workspace,
        externalStorage,
        deviceStorage,
        context.filesDir,
        approvals,
        permissions,
    )

    suspend fun handle(request: RpcRequest, emit: (RpcEvent) -> Unit): JsonObject =
        router.handle(request, emit)

    fun importFile(name: String, bytes: ByteArray) = workspace.import(name, bytes)
}
