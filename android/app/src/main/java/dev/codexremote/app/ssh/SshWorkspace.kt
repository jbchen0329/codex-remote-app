package dev.codexremote.app.ssh

import dev.codexremote.app.protocol.*
import kotlinx.serialization.json.*
import java.time.Instant

class SshWorkspace(val client: SshClient) {
    private val resumed = mutableSetOf<String>()
    fun snapshot(): Snapshot {
        val all = mutableListOf<JsonObject>()
        var cursor: String? = null
        do {
            val page = client.call("thread/list", buildJsonObject { put("limit", 100); cursor?.let { put("cursor", it) } })
            all += page["data"]?.jsonArray.orEmpty().map { it.jsonObject }
            cursor = (page["nextCursor"] as? JsonPrimitive)?.contentOrNull
        } while (cursor != null && all.size < 2000)
        val threads = all.map { t ->
            val cwd = t.string("cwd")
            ThreadSummary(t.string("id"), t.string("name").ifBlank { t.string("preview").take(100) }, cwd, cwd,
                ThreadSource.APP_SERVER, if (t["status"]?.jsonObject?.string("type") == "active") ThreadState.RUNNING else ThreadState.IDLE,
                Instant.ofEpochSecond((t["updatedAt"] as? JsonPrimitive)?.longOrNull ?: 0).toString())
        }
        val models = client.call("model/list")["data"]?.jsonArray.orEmpty().map { e ->
            val m = e.jsonObject
            ModelOption(m.string("id"), m.string("displayName"), m["supportedReasoningEfforts"]?.jsonArray.orEmpty().map {
                ReasoningOption(it.jsonObject.string("reasoningEffort"), it.jsonObject.string("reasoningEffort"))
            })
        }
        return Snapshot(1, 0, Capabilities(true,true,true,false,false), threads.map { ProjectOption(it.projectId,it.projectName) }.distinctBy { it.id }, models, threads)
    }
    fun history(id: String): ThreadHistory {
        val r = client.call("thread/read", buildJsonObject { put("threadId", id); put("includeTurns", true) })
        // thread/read returns chronological turns; the existing parser expects newest first.
        val t = r.getValue("thread").jsonObject
        val turns = t["turns"]?.jsonArray.orEmpty()
        return ThreadHistoryParser.fromReadResponse(buildJsonObject { put("thread", JsonObject(t + ("turns" to JsonArray(turns.reversed())))) }, id)
    }
    fun send(id: String, prompt: String) {
        if (resumed.add(id)) {
            try { client.call("thread/resume", buildJsonObject { put("threadId",id); put("approvalPolicy","never") }) }
            catch (e: Exception) { resumed.remove(id); throw e }
        }
        turn(id,prompt,null)
    }
    fun start(cwd: String, prompt: String, model: String?, reasoning: String?) {
        val result = client.call("thread/start", buildJsonObject { put("cwd",cwd); put("approvalPolicy","never"); model?.let { put("model",it) } })
        val id = result.getValue("thread").jsonObject.string("id")
        resumed.add(id); turn(id,prompt,reasoning)
    }
    private fun turn(id: String,prompt: String,reasoning: String?) {
        client.call("turn/start",buildJsonObject { put("threadId",id); reasoning?.let { put("effort",it) }; put("input",buildJsonArray { add(buildJsonObject { put("type","text"); put("text",prompt) }) }) })
    }
}
private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
