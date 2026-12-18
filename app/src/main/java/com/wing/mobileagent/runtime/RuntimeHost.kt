package com.wing.mobileagent.runtime

import android.content.Context
import com.wing.mobileagent.agents.AgentStudio
import com.wing.mobileagent.config.AppSettings
import com.wing.mobileagent.agents.AssetProfileStore
import com.wing.mobileagent.agents.DirProfileStore
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.audio.AudioPlayer
import com.wing.mobileagent.audio.AudioRecorder
import com.wing.mobileagent.config.AppPaths
import com.wing.mobileagent.core.AgentCore
import com.wing.mobileagent.core.AgentRouter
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
import com.wing.mobileagent.tools.ToolCatalog
import com.wing.mobileagent.tools.ToolRegistry
import com.wing.mobileagent.tools.UiTools
import com.wing.mobileagent.tools.AppTools
import com.wing.mobileagent.data.SessionTrash
import kotlinx.coroutines.launch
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
    val profiles = ProfileRegistry(listOf(
        DirProfileStore(java.io.File(context.filesDir, "agents")),
        AssetProfileStore(context.assets),
    ))
    val llm = LlmClient()
    val settings = AppSettings(context)
    val trash = SessionTrash(dao)
    val agentsDir = java.io.File(context.filesDir, "agents")
    // AgentStudio needs the catalog's tool list and the app tools need the
    // studio: the lazy provider breaks the cycle.
    private lateinit var studioRef: AgentStudio
    val appTools = AppTools(
        dao, trash, settings, profiles, { studioRef },
        context.filesDir, context.getDatabasePath("agent.db"), permissions,
        guide = { context.assets.open("docs/app-guide.md").use { it.readBytes().toString(Charsets.UTF_8) } },
    )
    val toolCatalog = ToolCatalog(tools, noteTools, recordTools, UiTools(permissions), appTools)
    val studio = AgentStudio(agentsDir, AssetProfileStore(context.assets), profiles, toolCatalog::describe, providers, llm)
        .also { studioRef = it }
    val router = RpcRouter(
        AgentCore(
            dao = dao,
            providers = providers,
            llm = llm,
            tools = toolCatalog,
            profiles = profiles,
            deviceStorage = deviceStorage,
            router = AgentRouter(providers, llm, profiles),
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
        profiles,
        studio,
        settings,
        trash,
    )

    init {
        // Conversations past their 回收站 period go for good.
        scope.launch { runCatching { trash.purgeExpired() } }
    }

    suspend fun handle(request: RpcRequest, emit: (RpcEvent) -> Unit): JsonObject =
        router.handle(request, emit)

    fun importFile(name: String, bytes: ByteArray) = workspace.import(name, bytes)
}
