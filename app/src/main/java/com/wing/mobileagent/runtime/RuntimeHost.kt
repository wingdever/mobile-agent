package com.wing.mobileagent.runtime

import android.content.Context
import com.wing.mobileagent.audio.AudioPlayer
import com.wing.mobileagent.audio.AudioRecorder
import com.wing.mobileagent.config.AppPaths
import com.wing.mobileagent.core.AgentCore
import com.wing.mobileagent.data.AppDatabase
import com.wing.mobileagent.data.NoteStore
import com.wing.mobileagent.data.RecordStore
import com.wing.mobileagent.data.VoiceExporter
import com.wing.mobileagent.data.VoiceStore
import com.wing.mobileagent.model.AsrClient
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.policy.ApprovalBus
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.rpc.RpcRequest
import com.wing.mobileagent.rpc.RpcRouter
import com.wing.mobileagent.storage.DeviceStorage
import com.wing.mobileagent.storage.StorageAccess
import com.wing.mobileagent.tools.NoteTools
import com.wing.mobileagent.tools.RecordTools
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
    val workspace = Workspace(context, paths.workspacesRoot)
    val externalStorage = StorageAccess(context)
    val deviceStorage = DeviceStorage(context)
    val providers = ProviderRegistry(paths.llmProvidersFile, paths.asrProvidersFile, paths.t9nProvidersFile)
    val tools = ToolRegistry(workspace, permissions)
    val dao = AppDatabase.get(context).dao()
    val noteStore = NoteStore(dao)
    val noteTools = NoteTools(noteStore, permissions)
    val recordStore = RecordStore(dao)
    val recordTools = RecordTools(recordStore, permissions)
    val voiceStore = VoiceStore(dao, paths.voicesDir)
    val asrClient = AsrClient()
    val voiceExporter = VoiceExporter(voiceStore, context.cacheDir)
    val audioRecorder = AudioRecorder()
    val audioPlayer = AudioPlayer()
    val router = RpcRouter(
        AgentCore(
            dao = dao,
            providers = providers,
            llm = LlmClient(),
            tools = tools,
            noteTools = noteTools,
            recordTools = recordTools,
            deviceStorage = deviceStorage,
        ),
        providers,
        workspace,
        externalStorage,
        deviceStorage,
        noteStore,
        recordStore,
        voiceStore,
        asrClient,
        context.filesDir,
        approvals,
        permissions,
    )

    suspend fun handle(request: RpcRequest, emit: (RpcEvent) -> Unit): JsonObject =
        router.handle(request, emit)

    fun importFile(name: String, bytes: ByteArray) = workspace.import(name, bytes)
}
