package com.wing.mobileagent.rpc

import com.wing.mobileagent.agents.AgentStudio
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.config.AppSettings
import com.wing.mobileagent.core.AgentCore
import com.wing.mobileagent.data.IdeasStore
import com.wing.mobileagent.data.RecordStore
import com.wing.mobileagent.data.SessionTrash
import com.wing.mobileagent.data.TodoStore
import com.wing.mobileagent.data.VoiceStore
import com.wing.mobileagent.memory.MemoryStore
import com.wing.mobileagent.model.AsrClient
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.policy.ApprovalBus
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.commands.defineAgentCommands
import com.wing.mobileagent.rpc.commands.defineChatCommands
import com.wing.mobileagent.rpc.commands.defineConfigCommands
import com.wing.mobileagent.rpc.commands.defineMemoryCommands
import com.wing.mobileagent.rpc.commands.defineIdeasCommands
import com.wing.mobileagent.rpc.commands.defineRecordCommands
import com.wing.mobileagent.rpc.commands.defineStorageCommands
import com.wing.mobileagent.rpc.commands.defineTodoCommands
import com.wing.mobileagent.rpc.commands.defineVoiceCommands
import com.wing.mobileagent.storage.DeviceStorage
import com.wing.mobileagent.storage.StorageAccess
import com.wing.mobileagent.workspace.Workspace
import java.io.File
import kotlinx.serialization.json.JsonElement

/**
 * The RPC command surface: one [RpcRegistry] filled by each area's
 * `define*Commands` in `rpc/commands/`, as agent's `core/rpc/handlers/`.
 * The contract is agent-specs `docs/v1/rpc/`; this side's list is
 * `fixtures/v1/impl/mobile-agent.json`.
 */
class RpcRouter(
    private val core: AgentCore,
    private val providers: ProviderRegistry,
    private val workspace: Workspace,
    private val externalStorage: StorageAccess,
    private val deviceStorage: DeviceStorage,
    private val ideasStore: IdeasStore,
    private val recordStore: RecordStore,
    private val todoStore: TodoStore,
    private val voiceStore: VoiceStore,
    private val asrClient: AsrClient,
    private val filesDir: File,
    private val approvals: ApprovalBus,
    private val permissions: PermissionGate,
    private val profiles: ProfileRegistry,
    private val studio: AgentStudio,
    private val settings: AppSettings,
    private val trash: SessionTrash,
    private val memory: MemoryStore,
) {
    private val rpc = RpcRegistry().apply {
        defineChatCommands(core, trash)
        defineAgentCommands(profiles, studio)
        defineConfigCommands(core, settings, providers, approvals)
        defineStorageCommands(workspace, permissions, externalStorage, deviceStorage, filesDir)
        defineMemoryCommands(memory)
        defineIdeasCommands(ideasStore)
        defineRecordCommands(recordStore)
        defineTodoCommands(todoStore)
        defineVoiceCommands(voiceStore, asrClient, providers)
    }

    /** The registered command names. */
    val commands: Set<String> get() = rpc.names

    suspend fun handle(request: RpcRequest, emit: (RpcEvent) -> Unit): JsonElement = rpc.handle(request, emit)
}
