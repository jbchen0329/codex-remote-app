package dev.codexremote.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.codexremote.app.ssh.*
import dev.codexremote.app.ui.*
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private val client = SshClient()
    private var workspace = SshWorkspace(client)
    private var busy by mutableStateOf(false)
    private var ready by mutableStateOf(false)
    private var message by mutableStateOf<String?>(null)
    private var state by mutableStateOf(RemoteAppState())
    private var selected: String? = null
    private var directory by mutableStateOf<String?>(null)
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val poll = object : Runnable { override fun run() { if (ready && directory != null && !busy) refresh(); handler.postDelayed(this,5000) } }
    private fun work(action: () -> Unit) {
        if (busy) return
        busy=true; message=null
        executor.execute {
            try { action() } catch (e: Exception) { runOnUiThread { message=e.message ?: "连接失败"; if (!client.connected) ready=false } }
            finally { runOnUiThread { busy=false } }
        }
    }
    private fun refresh() = work {
        val snapshot=filteredSnapshot()
        val id=selected
        val history=id?.let { workspace.history(it) }
        runOnUiThread { state=state.withSnapshot(snapshot); if (id!=null && history!=null) state=state.withHistory(id,history) }
    }
    private fun filteredSnapshot(): dev.codexremote.app.protocol.Snapshot {
        val path = directory ?: error("请先选择远程目录")
        val snapshot = workspace.snapshot()
        return snapshot.copy(
            threads = snapshot.threads.filter { it.projectId == path || it.projectId.startsWith(path.trimEnd('/') + "/") },
            projects = listOf(dev.codexremote.app.protocol.ProjectOption(path, path)),
        )
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs=getSharedPreferences("ssh_profile",MODE_PRIVATE)
        val known=File(filesDir,"ssh_known_hosts").apply { if (!exists()) createNewFile() }
        setContent {
            MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xFFA8E6CF),background=Color(0xFF10151D),surface=Color(0xFF18212C))) {
                var host by remember { mutableStateOf(prefs.getString("host","")!!) }
                var user by remember { mutableStateOf(prefs.getString("user","")!!) }
                var port by remember { mutableStateOf(prefs.getString("port","22")!!) }
                var password by remember { mutableStateOf("") }
                var pendingKey by remember { mutableStateOf<com.jcraft.jsch.HostKey?>(null) }
                pendingKey?.let { key ->
                    val fingerprint=Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(key.key)))
                    AlertDialog(onDismissRequest={pendingKey=null},title={Text("确认服务器身份")},text={Text("首次连接或主机密钥已变化。请核对服务器指纹：\nSHA256:$fingerprint")},confirmButton={TextButton(onClick={known.appendText("${key.host} ${key.type} ${key.key}\n");pendingKey=null;message="已信任主机，请点击连接"}){Text("信任此主机")}},dismissButton={TextButton(onClick={pendingKey=null}){Text("取消")}})
                }
                var browsePath by remember { mutableStateOf("") }
                var folders by remember { mutableStateOf<List<String>>(emptyList()) }
                if (ready && directory == null) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
                            Text("选择远程目录",style=MaterialTheme.typography.headlineMedium)
                            Text("选择项目工作目录，读取此目录及子目录的 Codex 会话。")
                            OutlinedTextField(browsePath,{browsePath=it},label={Text("远程路径")},modifier=Modifier.fillMaxWidth(),enabled=!busy)
                            fun browse(path: String) { work { val result=client.directories(path);runOnUiThread {browsePath=result.first;folders=result.second} } }
                            Row {
                                TextButton(onClick={browse(browsePath)},enabled=!busy){Text("打开路径")}
                                TextButton(onClick={browse(browsePath.trimEnd('/').substringBeforeLast('/', "").ifBlank { "/" })},enabled=!busy){Text("上级目录")}
                            }
                            Button(onClick={work {
                                val checked=client.directories(browsePath).first
                                directory=checked
                                try {val snapshot=filteredSnapshot();runOnUiThread {state=RemoteAppState().withSnapshot(snapshot)}}
                                catch(e: Exception){directory=null;throw e}
                            }},enabled=!busy){Text("选择此目录并读取会话")}
                            message?.let {Text(it,color=MaterialTheme.colorScheme.error)}
                            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                            folders.forEach { name -> TextButton(onClick={browse(browsePath.trimEnd('/')+"/"+name)},enabled=!busy){Text("▸  $name")} }
                        }
                    }
                } else if (ready) {
                    Column(Modifier.fillMaxSize().statusBarsPadding()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                            Text("SSH · $user@$host",style=MaterialTheme.typography.labelMedium)
                            TextButton(onClick={directory=null;selected=null;state=RemoteAppState()},enabled=!busy) { Text("换目录") }
                            TextButton(onClick={client.close();ready=false;selected=null;directory=null}) { Text("断开") }
                        }
                        HomeScreen(state,busy,message,::refresh,{ id -> selected=id; work { val history=workspace.history(id);runOnUiThread { state=state.withHistory(id,history) } } },{selected=null},{_,_->},
                            {cwd,prompt,model,effort->work { workspace.start(cwd,prompt,model,effort); val snapshot=filteredSnapshot();runOnUiThread {state=state.withSnapshot(snapshot);message="任务已创建"} }},
                            {id,prompt->work {workspace.send(id,prompt);runOnUiThread {message="已发送"}}},{message="通过 SSH 直连 · 不保存密码"},{_,_,_->},{_,_->})
                    }
                } else Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                        Spacer(Modifier.height(32.dp))
                        Text("CODEX / WORKSPACE",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                        Text("你的工作台，\n随时连接。",style=MaterialTheme.typography.headlineLarge)
                        Text("通过 SSH 安全连接 Linux，继续你的 Codex 会话。",color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Card { Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                            Text("服务器连接",style=MaterialTheme.typography.titleLarge)
                            OutlinedTextField(host,{host=it},label={Text("IP 地址 / 主机名")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!busy)
                            OutlinedTextField(port,{port=it},label={Text("SSH 端口")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!busy)
                            OutlinedTextField(user,{user=it},label={Text("用户名")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!busy)
                            OutlinedTextField(password,{password=it},label={Text("密码")},visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!busy)
                            Button(onClick={
                                work {
                                    val number=port.toIntOrNull()?.takeIf {it in 1..65535} ?: error("端口必须为 1–65535")
                                    require(host.isNotBlank() && user.isNotBlank() && password.isNotEmpty()) {"请填写地址、用户名和密码"}
                                    val key=SshClient.scanHost(host.trim(),number)
                                    if (!known.readLines().contains("${key.host} ${key.type} ${key.key}")) {runOnUiThread {pendingKey=key};return@work}
                                    client.connect(host.trim(),number,user.trim(),password,known.path)
                                    workspace=SshWorkspace(client)
                                    val listing=client.directories(".")
                                    prefs.edit().putString("host",host.trim()).putString("user",user.trim()).putString("port",port).apply()
                                    runOnUiThread {password="";state=RemoteAppState();directory=null;browsePath=listing.first;folders=listing.second;ready=true}
                                }
                            },enabled=!busy,modifier=Modifier.fillMaxWidth().height(52.dp)) {Text(if(busy) "正在连接…" else "连接工作台 →")}
                            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        } }
                        message?.let {Text(it,color=MaterialTheme.colorScheme.error)}
                        Text("无需 Tailscale · 无需 Bridge\n密码仅用于本次连接，不保存在设备上。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        handler.postDelayed(poll,5000)
    }
    override fun onDestroy() { handler.removeCallbacks(poll);client.close();executor.shutdownNow();super.onDestroy() }
}
