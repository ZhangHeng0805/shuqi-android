package cn.zhangheng.shuqi.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.zhangheng.shuqi.data.Backup
import cn.zhangheng.shuqi.net.LanServer
import cn.zhangheng.shuqi.net.Qr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 局域网扫码同步：一台当主机开热点/连同一 Wi-Fi 出二维码，
 * 另一台扫码把数据拉过去（合并或覆盖）。
 */
@Composable
fun SyncScreen(onChanged: () -> Unit, onBack: () -> Unit) {
    var scan by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // 这台手机叫什么（系统设备名/型号），主机客机都靠它让对方认出是谁
    val devLabel = remember { cn.zhangheng.shuqi.net.DeviceName.label(ctx) }

    // ---- 主机 ----
    val picked = remember { mutableStateListOf<String>().apply { addAll(Backup.ALL) } }
    val cnt = remember(DataRev.v) { Backup.counts() }
    val brief = remember { Backup.brief() }
    var server by remember { mutableStateOf<LanServer?>(null) }
    var hostUrl by remember { mutableStateOf("") }
    val logs = remember { mutableStateListOf<String>() }
    val qr = remember(hostUrl) {
        if (hostUrl.isBlank()) null else runCatching { Qr.bitmap(hostUrl, 720) }.getOrNull()
    }

    // ---- 客机 ----
    var loading by remember { mutableStateOf(false) }
    var pendingJson by remember { mutableStateOf<String?>(null) }
    var pendingFrom by remember { mutableStateOf("") }
    // 数据是从哪台手机上拉来的（对面写进 X-Device 头的设备名），认不出就留空
    var pendingFromName by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    // 导完弹一个明显的完成提示，别让人猜到底成没成
    var doneMsg by remember { mutableStateOf<String?>(null) }
    // 主机这边：给谁发过，发完在卡片上留一行
    var sentTo by remember { mutableStateOf("") }
    // 本次同步的会话密钥和配对码：数据用 key 加密，配对码给两边人对一眼
    var sessionKey by remember { mutableStateOf("") }
    var hostCode by remember { mutableStateOf("") }
    // 客机：拉下来的这份数据是不是加密的、用的哪个 key
    var pendingKey by remember { mutableStateOf("") }
    // 扫码扫不出来时的兜底：手动把主机上那串地址贴进来
    var manualOpen by remember { mutableStateOf(false) }
    var manualText by remember { mutableStateOf("") }

    // 进度条：主机打包/发送、客机接收/导入，各一条
    var hostProg by remember { mutableStateOf<TaskProgress?>(null) }
    var recvProg by remember { mutableStateOf<TaskProgress?>(null) }
    var importProg by remember { mutableStateOf<TaskProgress?>(null) }
    val hostBridge = remember { progressBridge { hostProg = it } }
    val recvBridge = remember { progressBridge { recvProg = it } }
    val importBridge = remember { progressBridge { importProg = it } }

    fun say(text: String) {
        android.widget.Toast.makeText(ctx, text, android.widget.Toast.LENGTH_LONG).show()
    }

    androidx.compose.runtime.LaunchedEffect(sentTo) {
        if (sentTo.isNotBlank()) say("备份已发给 $sentTo")
    }

    DisposableEffect(Unit) {
        onDispose { server?.stop() }
    }

    fun startHost() {
        if (picked.isEmpty()) {
            msg = "先勾上要发过去的数据"
            return
        }
        logs.clear()
        val key = cn.zhangheng.shuqi.data.BackupCrypto.sessionKey()
        sessionKey = key
        hostCode = cn.zhangheng.shuqi.data.BackupCrypto.pairCode(key)
        val s = LanServer({ step ->
            // 数据在发出去之前就加密好：同一 Wi-Fi 抓包也只是一串密文
            cn.zhangheng.shuqi.data.BackupCrypto.encrypt(Backup.exportJson(picked.toSet(), step), key)
        }, key, { ph, d, t -> hostBridge(TaskProgress(ph, d, t)) }, devLabel)
        val ip = s.start(
            onEvent = { line ->
                logs.add(0, line)
                if (logs.size > 6) logs.removeAt(logs.lastIndex)
            },
            // 发完一次这张码就不能再用了：服务已经关了，页面把码标成作废
            onServed = { remote -> sentTo = remote }
        )
        if (ip == null) {
            msg = "连不上局域网：先让两台手机连同一个 Wi-Fi（或开热点让另一台连）"
            sessionKey = ""
            hostCode = ""
            return
        }
        server = s
        hostUrl = s.url
        msg = null
    }

    fun stopHost() {
        server?.stop()
        server = null
        hostUrl = ""
        sessionKey = ""
        hostCode = ""
        sentTo = ""
        hostProg = null
    }

    /** 发完一轮后再要一份：旧码作废，重新开一个端口和 token */
    fun restartHost() {
        stopHost()
        startHost()
    }

    fun fetch(url: String) {
        loading = true
        msg = null
        recvProg = TaskProgress("正在连接对面的手机…", 0, 0)
        pendingFrom = url.substringAfter("http://").substringBefore("/")
        pendingFromName = ""
        val key = url.substringAfter("k=", "").substringBefore("&")
        // 顺手把自己的名字（设备名）带上，主机那边才知道是谁来取的
        val reqUrl = url + (if (url.contains('?')) "&" else "?") +
            "d=" + cn.zhangheng.shuqi.net.DeviceName.encode(devLabel)
        scope.launch {
            // 下载、判密文、解口令（PBKDF2 六万次迭代）全在 IO 线程做完再回主线程
            val res = withContext(Dispatchers.IO) {
                var fromName = ""
                val text = try {
                    val conn = (URL(reqUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 30000
                        requestMethod = "GET"
                    }
                    val code = conn.responseCode
                    // 主机把它的设备名放在响应头里，认一眼是哪台手机，不用靠猜 IP
                    fromName = runCatching {
                        cn.zhangheng.shuqi.net.DeviceName.decode(conn.getHeaderField("X-Device"))
                    }.getOrDefault("")
                    val stream = if (code == 200) conn.inputStream else conn.errorStream
                    // 边上边报进度：几万单的备份有几百 KB 到几 MB，一次 readText 会像卡死
                    val buf = ByteArray(32 * 1024)
                    val out = java.io.ByteArrayOutputStream()
                    var read = 0L
                    val expect = conn.contentLengthLong
                    stream?.use { ins ->
                        while (true) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            read += n
                            recvBridge(
                                if (expect > 0L) TaskProgress(
                                    "正在接收数据…", read, expect, read
                                ) else TaskProgress("正在接收数据…", 0, 0, read)
                            )
                        }
                    }
                    conn.disconnect()
                    if (code == 200) {
                        recvBridge(TaskProgress("正在解密…", 1, 1))
                        out.toByteArray().toString(Charsets.UTF_8)
                    } else null
                } catch (e: Exception) {
                    null
                }
                when {
                    text.isNullOrBlank() -> Triple(
                        null, null,
                        "没拉下来：先确认对面点过「开启同步」、两台手机在同一个 Wi-Fi 下" +
                            "（发过一次就自动关了，要让对面重新点开启）"
                    )
                    cn.zhangheng.shuqi.data.BackupCrypto.isEncrypted(text) && key.isBlank() ->
                        Triple(null, null, "这份数据是加密的，但二维码里没带密钥，重新扫一次")
                    cn.zhangheng.shuqi.data.BackupCrypto.isEncrypted(text) -> {
                        val plain = cn.zhangheng.shuqi.data.BackupCrypto.decrypt(text, key)
                        if (plain == null) Triple(
                            null, null, "解不开这份数据：密钥对不上或者传输中被改过，重新扫码试试"
                        ) else Triple(plain, key, null)
                    }
                    else -> Triple(text, "", null)
                } to fromName
            }
            val plain = res.first.first
            val okKey = res.first.second
            val err = res.first.third
            pendingFromName = res.second
            loading = false
            recvProg = null
            if (err != null) {
                msg = err
                return@launch
            }
            pendingJson = plain
            pendingKey = okKey ?: ""
            if (!okKey.isNullOrBlank()) {
                say("配对码 ${cn.zhangheng.shuqi.data.BackupCrypto.pairCode(okKey)}，和主机对一下")
            }
        }
    }

    fun doImport(replaceTypes: Set<String>) {
        val json = pendingJson ?: return
        if (loading) return
        loading = true
        msg = if (replaceTypes.isNotEmpty()) "正在整份覆盖导入…" else "正在合并导入…"
        importProg = TaskProgress(if (replaceTypes.isNotEmpty()) "正在覆盖导入…" else "正在合并导入…", 0, 0)
        scope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    // 分类以备份里真有的为准（老文件的 scope 可能漏写瓶种），
                    // 不然下面 replaceTypes.intersect 会把瓶种剔掉，价格就覆盖不过来
                    val scopes = runCatching { typesIn(json).toSet() }
                        .getOrNull()?.takeIf { it.isNotEmpty() } ?: Backup.ALL.toSet()
                    // 覆盖会先清空，动手前自动留一份现场
                    val snap = if (replaceTypes.isNotEmpty()) Backup.snapshot("同步覆盖前") else ""
                    snap to Backup.importJson(json, scopes, replaceTypes.intersect(scopes)) { ph, d, t ->
                        importBridge(TaskProgress(ph, d, t))
                    }
                }
            }
            loading = false
            importProg = null
            pendingJson = null
            pendingKey = ""
            res.onSuccess { (snap, r) ->
                msg = if (r.ok && snap.isNotBlank()) r.message + "（覆盖前已自动存快照）" else r.message
                if (r.ok) {
                    onChanged()
                    doneMsg = r.message
                    say("同步完成")
                } else {
                    say("同步没成功，看看下面的提示")
                }
            }.onFailure { e ->
                msg = "导入失败：${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    if (scan) {
        QrScanScreen(
            onResult = { url ->
                scan = false
                fetch(url)
            },
            onHint = { msg = it },
            onBack = { scan = false }
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = "局域网同步",
            subtitle = "同一个 Wi-Fi 下扫码搬数据",
            back = true,
            onBack = onBack
        )
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 主机
            CardBox {
                SectionTitle("① 这部手机当主机")
                if (hostUrl.isBlank()) {
                    Text(
                        "先勾要发出去的数据，点开启后会出现二维码，让另一台手机扫。",
                        fontSize = 11.5.sp, color = Ink2, lineHeight = 17.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Backup.ALL.forEach { k ->
                        val on = picked.contains(k)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (on) picked.remove(k) else picked.add(k)
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = on,
                                onCheckedChange = { if (on) picked.remove(k) else picked.add(k) },
                                colors = CheckboxDefaults.colors(checkedColor = Blue)
                            )
                            Text(
                                Backup.label(k),
                                fontSize = 12.5.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    "${cnt[k] ?: 0} ${Backup.unit(k)}",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (on) Blue else Sub
                                )
                                val b = brief[k] ?: ""
                                if (b.isNotEmpty()) {
                                    Text(b, fontSize = 9.5.sp, color = Sub)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { startHost() },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("开启局域网同步") }
                } else if (sentTo.isNotBlank()) {
                    // 这张码已经用掉了：服务发完就自动关了，码在这儿直接标成作废
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFFF1F3F7)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            Modifier.padding(vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("✓", fontSize = 32.sp, color = Sub, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "这张二维码已作废",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = InkDark
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "数据已经发给 $sentTo，同步服务已自动停止",
                                fontSize = 11.sp,
                                color = Sub
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Hint(
                        "二维码只能用一次。要再发一份，点「重新开启同步」会换新端口和新 token，旧码再也连不上。",
                        Ink2,
                        Color(0xFFF4F6FA)
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { restartHost() },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("重新开启同步") }
                        OutlinedButton(
                            onClick = { stopHost() },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("关闭") }
                    }
                } else {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (qr != null) {
                            Image(
                                bitmap = qr.asImageBitmap(),
                                contentDescription = "同步二维码",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(220.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White)
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        hostUrl,
                        fontSize = 10.5.sp,
                        color = Sub,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(4.dp))
                    // 让用户知道对面扫码后会看到这台叫什么，两台一对就知道没连错
                    Text(
                        "本机：$devLabel　（客机那边会显示这个名字）",
                        fontSize = 10.5.sp,
                        color = Sub,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (hostCode.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Hint(
                            "配对码 $hostCode　数据已加密，发出去一次就自动关；" +
                                "客机那边会显示同一个码，对上了才是同一份数据。",
                            Ink2,
                            Color(0xFFF4F6FA)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { stopHost() },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("停止同步") }
                    }
                }
                // 对方连上来之后：打包 + 往网上写，全程都在这儿看进度
                val hp = hostProg
                if (hp != null && sentTo.isBlank()) {
                    Spacer(Modifier.height(10.dp))
                    ProgressPanel(hp, Blue)
                }
                if (logs.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    logs.forEach { l ->
                        Text("· $l", fontSize = 10.5.sp, color = Ink2, lineHeight = 15.sp)
                    }
                } else if (sentTo.isBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text("等另一台手机扫码…", fontSize = 10.5.sp, color = Sub)
                }
            }

            // 客机
            CardBox {
                SectionTitle("② 这部手机接收")
                Text(
                    "另一台手机开好同步后，在这里扫码。拉下来的是对面勾选的那几类数据，" +
                        "导完可以选合并或覆盖。",
                    fontSize = 11.5.sp, color = Ink2, lineHeight = 17.sp
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { scan = true },
                    enabled = !loading,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (loading) "正在拉数据…" else "扫主机二维码") }
                Spacer(Modifier.height(8.dp))
                // 相机对不上焦、没给权限、老机器扫不动时的兜底：主机二维码下面那串地址可以手输
                OutlinedButton(
                    onClick = { manualOpen = true; manualText = "" },
                    enabled = !loading,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("扫不出来？手动输地址") }
                if (loading) {
                    Spacer(Modifier.height(8.dp))
                    val p = importProg ?: recvProg
                    if (p != null) {
                        ProgressPanel(p, Blue)
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Blue,
                            strokeWidth = 2.dp
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Hint(
                    "一台同时只能当一头：主机出码、客机扫码。要反方向同步，就到对面那台上开一次主机。",
                    Ink2,
                    Color(0xFFF4F6FA)
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "本机：$devLabel　（拉数据时主机那边会显示这个名字）",
                    fontSize = 10.5.sp,
                    color = Sub,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            val m = msg
            if (m != null) Hint(m, Ok, OkSoft)
            Spacer(Modifier.height(20.dp))
        }
    }

    // 手动输地址：主机页上二维码下面那串 http://192.168.x.x:port/b?t=… 整段贴进来
    if (manualOpen) {
        var err by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { manualOpen = false },
            title = { Text("手动输入同步地址", fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        value = manualText,
                        onValueChange = { manualText = it.trim(); err = "" },
                        label = { Text("主机上显示的地址", fontSize = 11.sp) },
                        placeholder = {
                            Text("http://192.168.1.14:8080/b?t=…", fontSize = 11.5.sp)
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (err.isNotBlank()) err else
                            "主机点「开启局域网同步」后，二维码下面会有一行地址，整段贴进来。" +
                                "一行只能用一次，取完就失效。",
                        fontSize = 11.sp,
                        color = if (err.isNotBlank()) Danger else Sub,
                        lineHeight = 16.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val u = manualText.trim()
                    when {
                        u.isBlank() -> err = "先把它贴进来：http:// 开头、带 /b?t= 的整串"
                        !(u.startsWith("http://") && u.contains("/b?t=")) ->
                            err = "这不像同步地址：要 http:// 开头、带 /b?t= 的那一整串"
                        else -> {
                            manualOpen = false
                            fetch(u)
                        }
                    }
                }) { Text("取数据") }
            },
            dismissButton = {
                TextButton(onClick = { manualOpen = false }) { Text("取消") }
            }
        )
    }

    val json = pendingJson
    if (json != null) {
        val info = remember(json) { summarize(json) }
        val types = remember(json) { typesIn(json) }
        val cntIn = remember(json) { countsIn(json) }
        // 默认整份覆盖：对面删掉的、改过的，这台手机跟着一致，不用再逐类点；
        // 只想补缺的，在上面点「全部合并」
        val replaceTypes = remember(json) { mutableStateListOf<String>().apply { addAll(types) } }
        var confirmOver by remember(json) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { pendingJson = null; pendingKey = "" },
            title = {
                Text(
                    if (pendingFromName.isBlank()) "从 $pendingFrom 收到数据"
                    else "从 $pendingFrom（$pendingFromName）收到数据",
                    fontSize = 16.sp
                )
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(info, fontSize = 12.sp, color = Ink2, lineHeight = 18.sp)
                    if (pendingKey.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Hint(
                            "配对码 " + cn.zhangheng.shuqi.data.BackupCrypto.pairCode(pendingKey) +
                                "　和主机屏幕上的码对一眼，一样才是同一份数据。",
                            Ok,
                            OkSoft
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "每一类可以自己定：合并只补缺的、重复跳过；覆盖先清空这一类再整份写进去。",
                        fontSize = 11.sp,
                        color = Sub,
                        lineHeight = 16.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    // 整份怎么处理：一键全合并 / 一键全覆盖，下面再按类微调
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SyncChip("全部合并", replaceTypes.isEmpty(), Ok, OkSoft) {
                            replaceTypes.clear()
                        }
                        SyncChip(
                            "全部覆盖",
                            types.isNotEmpty() && replaceTypes.size == types.size,
                            Danger,
                            DangerSoft
                        ) {
                            replaceTypes.clear()
                            replaceTypes.addAll(types)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    types.forEach { k ->
                        val over = replaceTypes.contains(k)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                Backup.label(k),
                                fontSize = 12.5.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "${cntIn[k] ?: 0} ${Backup.unit(k)}",
                                fontSize = 10.5.sp,
                                color = Sub
                            )
                            Spacer(Modifier.width(8.dp))
                            SyncChip("合并", !over, Ok, OkSoft) {
                                if (over) replaceTypes.remove(k)
                            }
                            Spacer(Modifier.width(6.dp))
                            SyncChip("覆盖", over, Danger, DangerSoft) {
                                if (!over) replaceTypes.add(k)
                            }
                        }
                    }
                    if (replaceTypes.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "要覆盖：${replaceTypes.joinToString("、") { Backup.label(it) }}，这些会先被清空。",
                            fontSize = 11.sp,
                            color = Danger,
                            lineHeight = 16.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    // 只要有一类选了覆盖，就会先清空那几类，动手前都问一句
                    if (replaceTypes.isNotEmpty()) {
                        confirmOver = true
                    } else {
                        doImport(replaceTypes.toSet())
                    }
                }) {
                    Text(
                        when {
                            replaceTypes.isEmpty() -> "全部合并导入"
                            replaceTypes.size == types.size -> "全部覆盖导入"
                            else -> "开始导入"
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingJson = null; pendingKey = "" }) { Text("取消") }
            }
        )

        // 覆盖会先清空这台手机上的数据，动手前再问一次
        if (confirmOver) {
            AlertDialog(
                onDismissRequest = { confirmOver = false },
                title = {
                    Text(
                        if (replaceTypes.size == types.size) "确定全部覆盖？" else "确定覆盖这几类？",
                        fontSize = 16.sp
                    )
                },
                text = {
                    Column {
                        Text(
                            "这台手机现有的这几类数据会先清空，再用对面这份整份写进去：" +
                                replaceTypes.joinToString("、") { Backup.label(it) } + "。",
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Hint("清空前会自动存一份快照，备份页能找回。只想补缺的那几类，用「合并」更稳。", Danger, DangerSoft)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmOver = false
                        doImport(replaceTypes.toSet())
                    }) { Text("确认覆盖", color = Danger) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmOver = false }) { Text("再想想") }
                }
            )
        }
    }

    val dm = doneMsg
    if (dm != null) {
        AlertDialog(
            onDismissRequest = { doneMsg = null },
            title = { Text("同步完成", fontSize = 16.sp) },
            text = {
                Column {
                    Text(dm, fontSize = 12.5.sp, color = InkDark, lineHeight = 19.sp)
                    Spacer(Modifier.height(8.dp))
                    Hint("数据已经写进这台手机，返回就能看到。对面主机可以停掉同步了。", Ok, OkSoft)
                }
            },
            confirmButton = {
                TextButton(onClick = { doneMsg = null }) { Text("知道了") }
            },
            dismissButton = {
                TextButton(onClick = {
                    doneMsg = null
                    onBack()
                }) { Text("返回") }
            }
        )
    }
}

@Composable
private fun SyncChip(label: String, on: Boolean, color: Color, bg: Color, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 11.5.sp,
        color = if (on) Color.White else color,
        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (on) color else bg)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 5.dp)
    )
}

/** 这份数据里到底有哪几类（按 Backup.ALL 的顺序）。 */
private fun typesIn(json: String): List<String> {
    val o = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
    fun has(k: String): Boolean = when (k) {
        Backup.TYPES -> o.has("types")
        Backup.CUSTOMERS -> o.has("customers")
        Backup.BILLS -> o.has("bills")
        Backup.REPAYS -> o.has("repays")
        Backup.FILLS -> o.has("fills")
        Backup.STOCK -> o.has("openings")
        else -> false
    }
    // 老备份的 scope 可能漏写瓶种（导出时瓶种是随开单/充气带上的），
    // 所以「备份里真有这一类」也算，不然覆盖时选不到瓶种，价格就改不过来。
    val set = mutableSetOf<String>()
    o.optJSONArray("scope")?.let { scope ->
        for (i in 0 until scope.length()) set += scope.getString(i)
    }
    Backup.ALL.filter { has(it) }.forEach { set += it }
    return Backup.ALL.filter { set.contains(it) }
}

private fun summarize(json: String): String {
    return try {
        val o = JSONObject(json)
        val c = countsIn(json)
        val s = StringBuilder()
        Backup.ALL.forEach { k ->
            val n = c[k] ?: 0
            if (n > 0) s.append("${Backup.short(k)} $n ${Backup.unit(k)}　")
        }
        // 开单顺带报一下多少只瓶子
        var qty = 0
        val arr = o.optJSONArray("bills")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val items = arr.optJSONObject(i)?.optJSONArray("items") ?: continue
                for (j in 0 until items.length()) {
                    qty += items.optJSONObject(j)?.optInt("qty") ?: 0
                }
            }
        }
        if (qty > 0) s.append("共 $qty 只　")
        s.toString().trim().ifBlank { "备份文件是空的" }
    } catch (e: Exception) {
        "这个码拉回来的东西看不懂"
    }
}

/** 备份 JSON 里各类各有多少条 */
private fun countsIn(json: String): Map<String, Int> {
    val o = runCatching { JSONObject(json) }.getOrNull() ?: return emptyMap()
    fun n(key: String) = o.optJSONArray(key)?.length() ?: 0
    return mapOf(
        Backup.TYPES to n("types"),
        Backup.CUSTOMERS to n("customers"),
        Backup.BILLS to n("bills"),
        Backup.REPAYS to n("repays"),
        Backup.FILLS to n("fills"),
        Backup.STOCK to n("openings"),
        // 记账单是「日结 + 开销」两张表拼的一类，漏了这两项预览里就会写 0 条
        Backup.CASH to (n("cashDays") + n("cashOuts"))
    )
}
