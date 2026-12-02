package dev.codexremote.app.ssh

import com.jcraft.jsch.*
import kotlinx.serialization.json.*
import java.io.BufferedWriter
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger

open class SshClient : AutoCloseable {
    private var session: Session? = null
    private var channel: ChannelExec? = null
    private lateinit var writer: BufferedWriter
    private val ids = AtomicInteger()
    private val pending = ConcurrentHashMap<Int, CompletableFuture<JsonObject>>()
    @Volatile var connected = false
        private set
    fun connect(host: String, port: Int, user: String, password: String, knownHosts: String) {
        close()
        val jsch = JSch()
        jsch.setKnownHosts(knownHosts)
        val s = jsch.getSession(user, host, port)
        session = s
        s.setPassword(password)
        s.setConfig("StrictHostKeyChecking", "yes")
        s.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        s.serverAliveInterval = 15000
        s.connect(15000)
        val c = s.openChannel("exec") as ChannelExec
        channel = c
        c.setCommand("bash -ic 'exec codex app-server'")
        val reader = c.inputStream.bufferedReader()
        writer = c.outputStream.bufferedWriter()
        c.setErrStream(object : java.io.OutputStream() { override fun write(b: Int) {} })
        c.connect(15000)
        connected = true
        Thread({
            try {
                reader.forEachLine { line ->
                    val obj = parseServerLine(line) ?: return@forEachLine
                    val id = obj["id"]?.jsonPrimitive?.intOrNull
                    if (obj["method"] != null && obj["id"] != null) {
                        // Fail closed on interactive approval requests.
                        synchronized(this) {
                            writer.write(buildJsonObject { put("id", obj.getValue("id")); put("error", buildJsonObject { put("code", -32601); put("message", "Interactive approval unavailable on Android") }) }.toString()+"\n")
                            writer.flush()
                        }
                    } else if (id != null) pending.remove(id)?.complete(obj)
                }
            } catch (_: Exception) {} finally {
                connected = false
                pending.values.forEach { it.completeExceptionally(IllegalStateException("SSH 连接已断开，请重新连接")) }
                pending.clear()
            }
        }, "ssh-codex-reader").apply { isDaemon = true; start() }
        call("initialize", buildJsonObject {
            put("clientInfo", buildJsonObject { put("name", "codex_android"); put("version", "1.1.0") })
            put("capabilities", buildJsonObject { put("experimentalApi", true) })
        })
    }
    open fun call(method: String, params: JsonObject = buildJsonObject {}): JsonObject {
        check(connected) { "SSH 未连接" }
        val id = ids.incrementAndGet()
        val future = CompletableFuture<JsonObject>()
        pending[id] = future
        try {
            synchronized(this) {
                writer.write(buildJsonObject { put("id", id); put("method", method); put("params", params) }.toString()+"\n")
                writer.flush()
            }
            val response = future.get(45, TimeUnit.SECONDS)
            response["error"]?.let { throw IllegalStateException(it.jsonObject["message"]?.jsonPrimitive?.content ?: "Codex 请求失败") }
            return response["result"]?.jsonObject ?: buildJsonObject {}
        } finally { pending.remove(id) }
    }
    override fun close() {
        connected = false
        channel?.disconnect(); session?.disconnect()
        channel = null; session = null
    }
    fun directories(path: String): Pair<String, List<String>> {
        val c = session?.openChannel("sftp") as? ChannelSftp ?: error("SSH 未连接")
        try {
            c.connect(15000)
            val canonical = c.realpath(path.trim().ifBlank { "." })
            c.cd(canonical)
            val names = c.ls(".").map { it as ChannelSftp.LsEntry }
                .filter { it.attrs.isDir && it.filename != "." && it.filename != ".." }
                .map { it.filename }.sorted()
            return canonical to names
        } catch (e: SftpException) {
            throw IllegalStateException("无法访问远程目录：${path.trim()}（${e.message}）", e)
        } finally { c.disconnect() }
    }
    companion object {
        fun scanHost(host: String, port: Int): HostKey {
            val jsch = JSch()
            var key: HostKey? = null
            jsch.hostKeyRepository = object : HostKeyRepository {
                override fun check(h: String, k: ByteArray): Int { key = HostKey(h, k); return HostKeyRepository.NOT_INCLUDED }
                override fun add(k: HostKey, ui: UserInfo?) {}
                override fun remove(h: String, t: String) {}
                override fun remove(h: String, t: String, k: ByteArray) {}
                override fun getKnownHostsRepositoryID() = "probe"
                override fun getHostKey() = emptyArray<HostKey>()
                override fun getHostKey(h: String?, t: String?) = emptyArray<HostKey>()
            }
            val s = jsch.getSession("probe", host, port)
            s.setConfig("StrictHostKeyChecking", "yes")
            try { s.connect(10000) } catch (_: JSchException) {} finally { s.disconnect() }
            return key ?: error("无法获取 SSH 主机密钥，请检查地址与端口")
        }
    }
}

internal fun parseServerLine(line: String): JsonObject? =
    runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull()
