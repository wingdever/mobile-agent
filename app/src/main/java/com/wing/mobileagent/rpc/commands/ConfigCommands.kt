package com.wing.mobileagent.rpc.commands

import com.wing.mobileagent.config.AppSettings
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.AgentCore
import com.wing.mobileagent.core.string
import com.wing.mobileagent.model.AsrProviderConfig
import com.wing.mobileagent.model.ProviderConfig
import com.wing.mobileagent.model.ProviderPresets
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.model.T9nProviderConfig
import com.wing.mobileagent.model.WebProviderConfig
import com.wing.mobileagent.policy.ApprovalBus
import com.wing.mobileagent.rpc.RpcErrorCode
import com.wing.mobileagent.rpc.RpcException
import com.wing.mobileagent.rpc.RpcRegistry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** Settings, providers, model capabilities and approvals: config.*, models.*, control.*. */
fun RpcRegistry.defineConfigCommands(
    core: AgentCore,
    settings: AppSettings,
    providers: ProviderRegistry,
    approvals: ApprovalBus,
) {
    define("config.get") { _, _ -> settings.get() }
    define("config.set", setOf("payload")) { params, _ ->
        settings.set(params["payload"] as? JsonObject ?: throw IllegalArgumentException(tr("payload 须为对象", "payload must be an object")))
    }

    define("config.providers.get", setOf("type")) { params, _ ->
        val type = params.string("type") ?: "llm"
        buildJsonObject {
            put("type", type)
            val list = when (type) {
                "llm" -> json.encodeToJsonElement(providers.listLlm())
                "asr" -> json.encodeToJsonElement(providers.listAsr())
                "t9n" -> json.encodeToJsonElement(providers.listT9n())
                "web" -> json.encodeToJsonElement(providers.listWeb())
                else -> throw IllegalArgumentException(tr("未知 provider 类型: $type", "Unknown provider type: $type"))
            }
            put("providers", list)
        }
    }
    define("config.providers.upsert", setOf("type", "payload"), check = {
        val type = it.string("type") ?: "llm"
        require(type in PROVIDER_TYPES) { tr("未知 provider 类型: $type", "Unknown provider type: $type") }
        require(it["payload"] is JsonArray) { tr("payload 必须是数组", "payload must be an array") }
    }) { params, _ ->
        val type = params.string("type") ?: "llm"
        val payload = params["payload"] ?: JsonArray(emptyList())
        when (type) {
            "llm" -> providers.saveLlm(
                runCatching { json.decodeFromJsonElement<List<ProviderConfig>>(payload) }
                    .getOrElse { throw IllegalArgumentException(tr("payload 必须是 provider 数组", "payload must be an array of providers")) },
            )
            "asr" -> providers.saveAsr(
                runCatching { json.decodeFromJsonElement<List<AsrProviderConfig>>(payload) }
                    .getOrElse { throw IllegalArgumentException(tr("payload 必须是 ASR provider 数组", "payload must be an array of ASR providers")) },
            )
            "t9n" -> providers.saveT9n(
                runCatching { json.decodeFromJsonElement<List<T9nProviderConfig>>(payload) }
                    .getOrElse { throw IllegalArgumentException(tr("payload 必须是 T9N provider 数组", "payload must be an array of T9N providers")) },
            )
            "web" -> providers.saveWeb(
                runCatching { json.decodeFromJsonElement<List<WebProviderConfig>>(payload) }
                    .getOrElse { throw IllegalArgumentException(tr("payload 必须是 WEB provider 数组", "payload must be an array of WEB providers")) },
            )
            else -> throw IllegalArgumentException(tr("未知 provider 类型: $type", "Unknown provider type: $type"))
        }
        ok()
    }
    define("config.providers.presets", setOf("type"), check = {
        val type = it.string("type") ?: throw IllegalArgumentException(tr("type 不能为空", "type is required"))
        require(type in PROVIDER_TYPES) { tr("未知 provider 类型: $type", "Unknown provider type: $type") }
    }) { params, _ ->
        val type = params.string("type")!!
        val list = ProviderPresets.forType(type).map { preset ->
            buildJsonObject {
                put("type", preset.type)
                put("name", preset.name)
                put("displayName", preset.displayName)
                put("base_url", preset.base_url)
                put("model", preset.model)
                preset.language?.let { put("language", it) }
            }
        }
        buildJsonObject { put("presets", json.encodeToJsonElement(list)) }
    }

    define("models.capabilities", setOf("provider", "model"), check = { requireParam(it, "model") }) { params, _ ->
        core.modelCapabilities(params.string("provider"), params.string("model")!!)
    }

    // What this runtime offers, as agent's control plane lists it: a client
    // asks before using a command or parameter only one side has.
    define("control.catalog", setOf("domain", "withParams")) { params, _ ->
        catalog(params.string("domain"), params.string("withParams") == "true")
    }
    define("control.describe", setOf("name"), check = { requireParam(it, "name") }) { params, _ ->
        val name = params.string("name")!!
        descriptor(name, withParams = true) ?: throw RpcException(RpcErrorCode.UNKNOWN_COMMAND, tr("未知命令: $name", "Unknown command: $name"))
    }

    define("control.confirm", setOf("confirmationId", "approved"), check = { requireParam(it, "confirmationId") }) { params, _ ->
        val id = params.string("confirmationId").orEmpty()
        val approved = params.string("approved")?.toBooleanStrictOrNull() ?: true
        buildJsonObject { put("ok", approvals.confirm(id, approved)) }
    }
}
