package dev.codexremote.app.ssh

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.json.*

class SshWorkspaceTest {
    private class Fake : SshClient() {
        val calls=mutableListOf<Pair<String,JsonObject>>()
        override fun call(method: String, params: JsonObject): JsonObject {
            calls += method to params
            return Json.parseToJsonElement(when(method) {
                "thread/list" -> """{"data":[{"id":"one","name":"任务","cwd":"/work","updatedAt":100,"status":{"type":"idle"}}]}"""
                "model/list" -> """{"data":[]}"""
                "thread/start" -> """{"thread":{"id":"new"}}"""
                "thread/read" -> """{"thread":{"turns":[{"id":"a","items":[{"type":"userMessage","id":"1","content":[{"text":"first"}]}]},{"id":"b","items":[{"type":"agentMessage","id":"2","text":"second"}]}]}}"""
                else -> "{}"
            }).jsonObject
        }
    }
    @Test fun historyKeepsChronologicalOrder() {
        assertEquals(listOf("first","second"),SshWorkspace(Fake()).history("one").entries.map {it.text})
    }
    @Test fun existingThreadResumesOnlyOnce() {
        val c=Fake();val w=SshWorkspace(c)
        w.send("one","hello");w.send("one","again")
        assertEquals(listOf("thread/resume","turn/start","turn/start"),c.calls.map {it.first})
        assertEquals("hello",c.calls[1].second.getValue("input").jsonArray[0].jsonObject.getValue("text").jsonPrimitive.content)
    }
    @Test fun newTaskKeepsWorkingDirectoryAndReasoning() {
        val c=Fake();SshWorkspace(c).start("/work","hello","model","high")
        assertEquals("/work",c.calls[0].second.getValue("cwd").jsonPrimitive.content)
        assertEquals("high",c.calls[1].second.getValue("effort").jsonPrimitive.content)
    }
    @Test fun snapshotBuildsProjectsFromSessionDirectories() {
        val s=SshWorkspace(Fake()).snapshot()
        assertEquals("/work",s.projects.single().id)
        assertEquals("任务",s.threads.single().title)
    }
}
