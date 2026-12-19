package com.wing.mobileagent.rpc.commands

import com.wing.mobileagent.agents.AgentStudio
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.core.string
import com.wing.mobileagent.rpc.RpcRegistry
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** Agent profiles: agent.* (agent-specs docs/v1/config/agents.md). */
fun RpcRegistry.defineAgentCommands(profiles: ProfileRegistry, studio: AgentStudio) {
    // agent's agent.list returns {main, agents}; here main is first in agents.
    define("agent.list") { _, _ ->
        buildJsonObject {
            put("agents", json.encodeToJsonElement(profiles.list().filterNot { it.hidden }.map { profile ->
                buildJsonObject {
                    put("id", profile.id)
                    put("name", profile.name)
                    put("description", profile.description)
                    put("tools", json.encodeToJsonElement(profile.tools))
                }
            }))
        }
    }
    define("agent.get", setOf("id")) { params, _ -> studio.get(params.string("id").orEmpty()) }
    define("agent.upsert", setOf("payload")) { params, _ -> studio.save(payload(params)) }
    define("agent.delete", setOf("id")) { params, _ -> studio.delete(params.string("id").orEmpty()) }
    define("agent.tools") { _, _ -> studio.toolList() }
    define("agent.draft", setOf("request")) { params, _ -> studio.draft(params.string("request").orEmpty()) }
}
