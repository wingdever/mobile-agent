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
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.AgentCore
import com.wing.mobileagent.core.AgentRouter
import com.wing.mobileagent.data.AppDatabase
import com.wing.mobileagent.data.IdeasStore
import com.wing.mobileagent.data.RecordStore
import com.wing.mobileagent.data.TodoStore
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
import com.wing.mobileagent.tools.IdeasTools
import com.wing.mobileagent.tools.RecordTools
import com.wing.mobileagent.tools.TodoTools
import com.wing.mobileagent.tools.ToolCatalog
import com.wing.mobileagent.config.PhoneAccess
import com.wing.mobileagent.devicelink.AndroidPhoneDevice
import com.wing.mobileagent.devicelink.PhoneCommands
import com.wing.mobileagent.tools.ToolDefinitions
import com.wing.mobileagent.tools.ToolRegistry
import com.wing.mobileagent.tools.UiTools
import com.wing.mobileagent.tools.AppTools
import com.wing.mobileagent.tools.WebTools
import com.wing.mobileagent.tools.MemoryTools
import com.wing.mobileagent.tools.SshTools
import com.wing.mobileagent.config.SshSettings
import com.wing.mobileagent.ssh.SshClient
import com.wing.mobileagent.memory.MemoryStore
import com.wing.mobileagent.data.SessionTrash
import kotlinx.coroutines.launch
import com.wing.mobileagent.workspace.Workspace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import com.wing.mobileagent.core.string
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

class RuntimeHost(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val deviceLinkSettings = com.wing.mobileagent.config.DeviceLinkSettings(context)
    val approvals = ApprovalBus()
    val paths = AppPaths(context)
    val permissions = PermissionGate(paths.permissionsFile, approvals)
    val workspace = Workspace(context, paths.workspacesRoot)
    val externalStorage = StorageAccess(context)
    val deviceStorage = DeviceStorage(context)
    val providers = ProviderRegistry(
        paths.llmProvidersFile, paths.asrProvidersFile, paths.t9nProvidersFile, paths.webProvidersFile,
    )
    val tools = ToolRegistry(workspace, permissions)
    private val db = AppDatabase.get(context)
    val ideasStore = IdeasStore(db.ideasDao())
    val ideasTools = IdeasTools(ideasStore, permissions)
    val recordStore = RecordStore(db.recordDao())
    val recordTools = RecordTools(recordStore, permissions)
    val todoStore = TodoStore(db.todoDao())
    val todoTools = TodoTools(todoStore, permissions)
    val voiceStore = VoiceStore(db.voiceDao(), paths.voicesDir)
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
    val trash = SessionTrash(db.chatDao())
    val agentsDir = java.io.File(context.filesDir, "agents")
    // AgentStudio needs the catalog's tool list and the app tools need the
    // studio: the lazy provider breaks the cycle.
    private lateinit var studioRef: AgentStudio
    val appTools = AppTools(
        db.chatDao(), trash, ideasStore, recordStore, voiceStore, settings, profiles, { studioRef },
        context.filesDir, context.getDatabasePath("agent.db"), permissions,
        guide = {
            val file = tr("docs/app-guide.zh.md", "docs/app-guide.md")
            context.assets.open(file).use { it.readBytes().toString(Charsets.UTF_8) }
        },
    )
    val memory = MemoryStore(paths.memoryFile)
    /** What a desktop agent may use of the phone over device-link; each capability off until turned on. */
    val phoneAccess = PhoneAccess(context)
    val phone = PhoneCommands(AndroidPhoneDevice(context), phoneAccess::isOn)
    /** The one SSH host (Settings › SSH), for the ssh_* tools and the settings page. */
    val ssh = SshClient(SshSettings(context))
    /** Paired computers and the connection to them (Settings › Connect › Remote). */
    val remoteHosts = com.wing.mobileagent.remote.RemoteHosts(java.io.File(context.filesDir, "remote/hosts.json"))
    val remote = com.wing.mobileagent.remote.RemoteClient(remoteHosts)
    /** Remote codebuddy-service console (Settings › CodeBuddy); HTTPS with pinned cert and sealed token. */
    val codebuddySettings = com.wing.mobileagent.config.CodebuddySettings(context)
    val codebuddy = com.wing.mobileagent.remote.CodebuddyClient(codebuddySettings)
    /** The user's identity on this phone (Settings › Identity); on the bridge only, never RPC. */
    val identity = com.wing.mobileagent.trust.IdentityStore(context)
    val contacts = com.wing.mobileagent.trust.ContactStore(db.contactDao(), { identity.id })
    val trust = com.wing.mobileagent.trust.TrustStore(db.attestationDao(), { identity.id }, { identity.sign(it) })
    val exchange = com.wing.mobileagent.trust.Exchange(contacts, trust)
    /** My relay's address (Settings › Relay). */
    val relayPrefs: android.content.SharedPreferences = context.getSharedPreferences("relay", android.content.Context.MODE_PRIVATE)
    val relay = com.wing.mobileagent.trust.RelayLink(
        db.relayDao(), contacts, exchange, com.wing.mobileagent.trust.RelayClient(),
        { identity.card }, { identity.sign(it) }, { identity.encKey() }, { relayPrefs.getString("url", null) },
    )
    /** My public profile on the relay and the ones I read (ledger/plans/relay.md §6.1); on when relayPrefs "public" is set. */
    val publicProfile = com.wing.mobileagent.trust.PublicProfile(
        db.publicDao(), exchange, com.wing.mobileagent.trust.RelayClient(),
        { identity.card }, { identity.sign(it) }, { relayPrefs.getString("url", null) },
    )
    /** Public groups (§6.2); joining goes through the private relay link. */
    val groups = com.wing.mobileagent.trust.Groups(
        db.publicDao(), com.wing.mobileagent.trust.RelayClient(),
        { identity.card }, { identity.sign(it) }, { relayPrefs.getString("url", null) },
        { id, type, payload -> relay.send(id, type, payload) },
    ).also { g ->
        relay.handlers[com.wing.mobileagent.trust.Groups.JOIN] = { c, p, _ -> g.onJoin(c, p) }
        relay.handlers[com.wing.mobileagent.trust.Groups.KEY] = { c, p, _ -> g.onKey(c, p) }
    }
    /** Direct chats with connected contacts (§6.3), over the private relay queues. */
    val directChat = com.wing.mobileagent.trust.DirectChat(db.directDao(), relay).also { chat ->
        relay.handlers[com.wing.mobileagent.trust.DirectChat.TYPE] = { c, p, inner -> chat.onChat(c, p, inner) }
    }
    /** Which optional features are on (Settings › Features); defaults follow what is already in use. */
    val features = com.wing.mobileagent.config.Features(context) { name ->
        when (name) {
            com.wing.mobileagent.config.Features.REMOTE -> remoteHosts.state().hosts.isNotEmpty()
            com.wing.mobileagent.config.Features.PEOPLE -> identity.exists
            com.wing.mobileagent.config.Features.SSH -> com.wing.mobileagent.config.SshSettings(context).configured
            com.wing.mobileagent.config.Features.ADB -> deviceLinkSettings.enabled
            com.wing.mobileagent.config.Features.SERVING -> com.wing.mobileagent.config.ServingSettings(context).enabled
            else -> true // files
        }
    }

    /** Talk notifications while the app is closed (§7.3). */
    val notifySettings = com.wing.mobileagent.notify.NotifySettings(context)
    val talkNotifier = com.wing.mobileagent.notify.TalkNotifier(context, notifySettings, directChat, groups, contacts) { identity.id }
    /** Whether the app is in front: real time then, notifications otherwise. */
    @Volatile var foreground = false
    /** The page's handler for a conversation that changed in real time (set by the bridge). */
    @Volatile var talkListener: ((String) -> Unit)? = null
    /** A conversation to open, from a tapped notification, until the page takes it. */
    @Volatile var pendingTalk: String? = null
    /** Real time while the app is in front (§5 watch): one WebSocket per relay. */
    val relayWatch = com.wing.mobileagent.trust.RelayWatch(relay, groups, scope).also { w ->
        w.onChange = { key -> talkListener?.invoke(key) }
    }

    /**
     * The periodic background check: fetch without sending or signing (works
     * with the screen locked), then notify. Nothing while the app is in front.
     */
    suspend fun talkBackgroundCheck() {
        if (foreground || !features.on(com.wing.mobileagent.config.Features.PEOPLE)) return
        if (!identity.exists || relayPrefs.getString("url", null) == null) return
        if (!notifySettings.enabled) return
        relay.receive()
        groups.refreshAll(mutableListOf())
        talkNotifier.postNew()
    }
    val toolCatalog = ToolCatalog(
        ToolDefinitions.fromAssets(context.assets),
        tools, ideasTools, recordTools, UiTools(permissions), appTools, WebTools(providers, permissions),
        MemoryTools(memory, permissions),
        SshTools(ssh, permissions),
        com.wing.mobileagent.tools.ContactTools(contacts, trust, permissions),
        todoTools,
    )
    val studio = AgentStudio(agentsDir, AssetProfileStore(context.assets), profiles, toolCatalog::describe, providers, llm)
        .also { studioRef = it }
    val agentCore = AgentCore(
        dao = db.chatDao(),
        providers = providers,
        llm = llm,
        tools = toolCatalog,
        profiles = profiles,
        deviceStorage = deviceStorage,
        router = AgentRouter(providers, llm, profiles),
        memory = memory,
        memoryOn = { settings.flag("memory", "enabled") },
    )
    init {
        toolCatalog.delegate = { target, request, emit -> agentCore.forward(target, request, emit) }
    }
    val router = RpcRouter(
        agentCore,
        providers,
        workspace,
        externalStorage,
        deviceStorage,
        ideasStore,
        recordStore,
        todoStore,
        voiceStore,
        asrClient,
        context.filesDir,
        approvals,
        permissions,
        profiles,
        studio,
        settings,
        trash,
        memory,
    )

    init {
        // Conversations past their 回收站 period go for good.
        scope.launch { runCatching { trash.purgeExpired() } }
    }

    // Running chat.send calls by callId, so chat.stop can cancel one.
    private val running = ConcurrentHashMap<String, Job>()
    private val stopRequested = ConcurrentHashMap.newKeySet<String>()

    suspend fun handle(request: RpcRequest, emit: (RpcEvent) -> Unit): JsonElement {
        if (request.fn == "chat.stop") return stop(request.params.string("callId"))
        val callId = request.callId
        if (request.fn != "chat.send" || callId == null) return router.handle(request, emit)
        running[callId] = coroutineContext.job
        try {
            return router.handle(request, emit)
        } catch (e: CancellationException) {
            // Stopped before the turn began (while routing): nothing was said yet.
            if (callId !in stopRequested) throw e
            return buildJsonObject {
                put("role", "assistant")
                put("content", "")
                put("stopped", true)
            }
        } finally {
            running.remove(callId)
            stopRequested.remove(callId)
        }
    }

    /**
     * Cancels a running chat.send: the model request is aborted and the turn
     * ends as stopped, keeping what was streamed (TurnRunner.run). The send
     * itself still returns normally, with `stopped: true`.
     */
    private fun stop(callId: String?): JsonObject {
        require(!callId.isNullOrBlank()) { tr("callId 不能为空", "callId is required") }
        val job = running[callId]
        if (job != null) {
            stopRequested.add(callId)
            job.cancel()
        }
        return buildJsonObject { put("stopped", job != null) }
    }

    fun importFile(name: String, bytes: ByteArray) = workspace.import(name, bytes)
}
