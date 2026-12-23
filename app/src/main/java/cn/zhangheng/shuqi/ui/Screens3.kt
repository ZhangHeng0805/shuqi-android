package cn.zhangheng.shuqi.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import cn.zhangheng.shuqi.data.Backup
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 一次导出的记录：文件叫什么、放在哪、发出去用哪个 uri。 */
private data class ExportRec(
    val ts: Long,
    val name: String,
    val path: String,
    val uri: String,
    val scope: String
)

private fun shortScope(keys: List<String>): String {
    if (keys.size == Backup.ALL.size) return "全部数据"
    val map = mapOf(
        Backup.TYPES to "瓶种", Backup.CUSTOMERS to "客户", Backup.BILLS to "开单",
        Backup.REPAYS to "收款", Backup.FILLS to "充气", Backup.STOCK to "期初"
    )
    return keys.joinToString("+") { map[it] ?: it }
}

private fun loadRecs(prefs: SharedPreferences): List<ExportRec> = try {
    val s = prefs.getString("recs", null)
    if (s.isNullOrBlank()) emptyList() else {
        val arr = JSONArray(s)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            ExportRec(
                o.optLong("ts"), o.optString("name"), o.optString("path"),
                o.optString("uri"), o.optString("scope")
            )
        }
    }
} catch (e: Exception) {
    emptyList()
}

/**
 * 备份文件留多久。过期就自动删掉：导出的都是整套客户名单、电话、地址，
 * 在 Download 里一躺就是明文，留一天多一天风险，7 天够打包去另一台手机了。
 */
private const val EXPORT_KEEP_DAYS = 7L

private fun exportCutoff(): Long = System.currentTimeMillis() - EXPORT_KEEP_DAYS * 86400000L

/** 导出记录只留最近一次，旧记录不再占位（文件按 7 天规则自己到期） */
private fun saveRecs(prefs: SharedPreferences, list: List<ExportRec>) {
    val arr = JSONArray()
    list.take(1).forEach { r ->
        arr.put(
            JSONObject()
                .put("ts", r.ts).put("name", r.name).put("path", r.path)
                .put("uri", r.uri).put("scope", r.scope)
        )
    }
    prefs.edit().putString("recs", arr.toString()).apply()
}

/**
 * 删掉超过 7 天的备份文件，返回删了几个。
 *
 * 不看导出记录、直接扫位置：记录只留最近一次，旧文件的路由已经没人记得了，
 * 只有扫目录才能保证它们也会被清掉。
 */
private fun purgeOldExports(ctx: Context): Int {
    var n = 0
    val cutoff = exportCutoff()

    // 1) 应用私有目录：写不进公共目录时的兜底位置
    try {
        File(ctx.filesDir, "backup").listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() < cutoff && f.delete()) n++
        }
    } catch (e: Exception) {
    }

    // 2) 公共「下载/送气助手」：只碰自己写进去的，超期的才删
    try {
        val sel = "(${MediaStore.Downloads.RELATIVE_PATH} LIKE ?) AND (${MediaStore.Downloads.DATE_ADDED}<?)"
        val args = arrayOf(
            "${Environment.DIRECTORY_DOWNLOADS}/送气助手%",
            (cutoff / 1000).toString()
        )
        n += ctx.contentResolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI, sel, args)
    } catch (e: Exception) {
        // 有些 ROM 不给删，就算了；下次进来再试
    }
    return n
}

/**
 * 在文件管理器里打开备份所在的位置。
 *
 * Android 没有「选中某个文件」的标准 Intent，能做的是让系统「文件」直接进到
 * 下载/送气助手 这个目录；进不去就退一步，把这份文件本身交给系统打开，
 * 文件管理器/查看器自己会停在它所在的地方。
 *
 * @return 是否成功起了界面（没有可用应用时返回 false，由调用方提示）
 */
private fun revealBackup(ctx: Context, uri: String, path: String): Boolean {
    // 1) MediaStore 导出的都在这儿：让系统「文件」直接进 Download/送气助手
    if (!path.startsWith("/")) {
        val dir = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:${Environment.DIRECTORY_DOWNLOADS}/送气助手"
        )
        // 显式点系统「文件」，否则系统看有好几个能处理的，会先弹一层「打开方式」让人挑
        val explicit = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(dir, DocumentsContract.Document.MIME_TYPE_DIR)
            component = ComponentName(
                "com.android.documentsui",
                "com.android.documentsui.files.FilesActivity"
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (startQuietly(ctx, explicit)) return true
        // 换过机型的 ROM 里「文件」包名不同，退回按目录类型挑应用
        val byMime = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(dir, DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (startQuietly(ctx, byMime)) return true
    }
    // 2) 退一步：直接打开这份文件（json 没应用就按任意类型再试一次）
    val u = runCatching { Uri.parse(uri) }.getOrNull() ?: return false
    for (mime in listOf("application/json", "*/*")) {
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(u, mime)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (startQuietly(ctx, i)) return true
    }
    return false
}

private fun startQuietly(ctx: Context, i: Intent): Boolean = try {
    ctx.startActivity(i)
    true
} catch (e: Exception) {
    false
}

/**
 * 删掉备份文件本身。
 * @return null 表示删掉了（或本来就不在了），否则是给用户看的原因
 */
private fun deleteBackupFile(ctx: Context, r: ExportRec): String? {
    // 写不进公共目录时退到了应用私有目录，path 记的是绝对路径
    if (r.path.startsWith("/")) {
        val f = File(r.path)
        if (!f.exists()) return null
        return if (f.delete()) null else "这个文件删不掉：${f.absolutePath}"
    }
    val u = runCatching { Uri.parse(r.uri) }.getOrNull() ?: return "这条记录没有文件地址"
    return try {
        val n = ctx.contentResolver.delete(u, null, null)
        if (n > 0) null else "系统那边没删掉，可能文件已经被人挪走了"
    } catch (e: Exception) {
        "删不掉：${e.message ?: e.javaClass.simpleName}"
    }
}

/**
 * 把备份写到手机公共的「下载/送气助手」目录（Android 10+ 走 MediaStore，免存储权限）。
 * 返回 uri 和给人看的位置，写不进去就给空串，用应用内文件兜底。
 */
private fun writeToDownloads(ctx: Context, name: String, body: String): Pair<String, String> {
    return try {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/送气助手")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return "" to ""
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(body.toByteArray()) }
        uri.toString() to "内部存储/${Environment.DIRECTORY_DOWNLOADS}/送气助手/$name"
    } catch (e: Exception) {
        "" to ""
    }
}

@Composable
fun BackupScreen(onChanged: () -> Unit, onSync: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("backup", Context.MODE_PRIVATE) }

    val picked = remember { mutableStateListOf<String>().apply { addAll(Backup.ALL) } }
    // 导出记录只留最近一次；超过 7 天的记录也不留着占位
    val recs = remember {
        mutableStateListOf<ExportRec>().apply {
            addAll(loadRecs(prefs))
            removeAll { it.ts < exportCutoff() }
            while (size > 1) removeAt(size - 1)
        }
    }
    var counts by remember { mutableStateOf(Backup.counts()) }
    var brief by remember { mutableStateOf(Backup.brief()) }
    var msg by remember { mutableStateOf<String?>(null) }
    var pendingJson by remember { mutableStateOf<String?>(null) }
    // 导出 / 导入 / 解口令都是重活（整库序列化 + PBKDF2 六万次迭代 + 几百条 insert），
    // 以前全压在点击那一帧的主线程上；现在统一扔 IO，界面上先显示进行中文案、按钮防连点
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val io = kotlinx.coroutines.Dispatchers.IO
    // 导出前设口令、导入密文时输口令
    var exportPass by remember { mutableStateOf<String?>(null) }
    var askPassFor by remember { mutableStateOf<String?>(null) }
    // 导出/导入的进度：几万条时序列化和逐条写入都要十几秒，得让人看见在动
    var taskProg by remember { mutableStateOf<TaskProgress?>(null) }
    val taskBridge = remember { progressBridge { taskProg = it } }
    // 要删哪一条导出记录（弹一次确认，删的是磁盘上的备份文件）
    var askDelete by remember { mutableStateOf<ExportRec?>(null) }
    // 「清空」导出记录、选「覆盖」导入，都是把现有东西抹掉，各再问一句
    var askClearRecs by remember { mutableStateOf(false) }
    var askReplace by remember { mutableStateOf(false) }

    // 进页面先把超过 7 天的旧备份清掉：导出的是整套客户名单，不该在手机里长期躺着
    LaunchedEffect(Unit) {
        val gone = kotlinx.coroutines.withContext(io) { purgeOldExports(ctx) }
        saveRecs(prefs, recs)
        if (gone > 0) msg = "已清掉 $gone 个超过 $EXPORT_KEEP_DAYS 天的旧备份文件"
    }

    fun toggle(k: String) {
        if (picked.contains(k)) picked.remove(k) else picked.add(k)
    }

    fun share(r: ExportRec) {
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, Uri.parse(r.uri))
                putExtra(Intent.EXTRA_SUBJECT, r.name)
                putExtra(Intent.EXTRA_TEXT, "送气助手备份 ${r.scope}，另一台手机选「导入备份」即可合并。")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(
                Intent.createChooser(send, "把备份发到微信 / 文件")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            msg = "分享失败：${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun doExport(pass: String) {
        if (picked.isEmpty()) {
            msg = "先勾上要备份的数据"
            return
        }
        if (busy) return
        busy = true
        taskProg = TaskProgress("正在打包备份…", 0, 0)
        msg = "正在导出…（数据多时要几秒，别退出）"
        val scopeSet = picked.toSet()
        scope.launch {
            val res = runCatching {
                kotlinx.coroutines.withContext(io) {
                    val plain = Backup.exportJson(scopeSet) { ph, d, t ->
                        taskBridge(TaskProgress(ph, d, t))
                    }
                    val body = if (pass.isBlank()) plain
                    else cn.zhangheng.shuqi.data.BackupCrypto.encrypt(plain, pass)
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.CHINA).format(Date())
                    val name = if (pass.isBlank()) "送气助手备份-$stamp.json"
                    else "送气助手备份-$stamp-加密.json"

                    var (uri, where) = writeToDownloads(ctx, name, body)
                    if (uri.isEmpty()) {
                        // 有些机型不给写公共下载目录，退回应用私有目录，靠分享发出去
                        val dir = File(ctx.filesDir, "backup").apply { mkdirs() }
                        val f = File(dir, name)
                        f.writeText(body)
                        uri = FileProvider.getUriForFile(
                            ctx, "${ctx.packageName}.fileprovider", f
                        ).toString()
                        where = f.absolutePath
                    }
                    val rec = ExportRec(
                        System.currentTimeMillis(), name, where, uri, shortScope(scopeSet.toList())
                    )
                    rec to pass.isBlank()
                }
            }
            busy = false
            taskProg = null
            res.onSuccess { (rec, plainOut) ->
                // 记录只留最近一次，旧的一条直接顶掉（旧文件按 7 天规则到期自清）
                recs.clear()
                recs.add(rec)
                saveRecs(prefs, recs)
                msg = (if (plainOut) "已导出（未加密，明文可读，别乱发），文件位置：" else "已加密导出，记得记住口令。文件位置：") + rec.path
                share(rec)
            }.onFailure { e ->
                msg = "导出失败：${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        msg = "正在读取备份文件…"
        scope.launch {
            val text = runCatching {
                kotlinx.coroutines.withContext(io) {
                    ctx.contentResolver.openInputStream(uri)?.use { Backup.decodeBytes(it.readBytes()) }
                }
            }.getOrElse { e ->
                msg = "读不了这个文件：${e.message ?: e.javaClass.simpleName}"
                null
            }
            if (text == null) return@launch
            msg = null
            if (cn.zhangheng.shuqi.data.BackupCrypto.isEncrypted(text)) {
                askPassFor = text   // 密文先要口令
            } else {
                pendingJson = text
            }
        }
    }

    fun unlock(cipherText: String, pass: String) {
        askPassFor = null
        if (busy) return
        busy = true
        msg = "正在解口令…"
        scope.launch {
            // PBKDF2 六万次迭代在低端机上要几百毫秒，绝不能压在主线程
            val plain = runCatching {
                kotlinx.coroutines.withContext(io) {
                    cn.zhangheng.shuqi.data.BackupCrypto.decrypt(cipherText, pass)
                }
            }.getOrNull()
            busy = false
            if (plain == null) {
                msg = "口令不对，或者这个文件坏了，没有导入"
            } else {
                msg = null
                pendingJson = plain
            }
        }
    }

    fun doImport(replace: Boolean) {
        val json = pendingJson ?: return
        if (busy) return
        busy = true
        taskProg = TaskProgress(if (replace) "正在覆盖导入…" else "正在合并导入…", 0, 0)
        msg = if (replace) "正在整份覆盖导入…" else "正在合并导入…"
        val scopeSet = picked.toSet()
        scope.launch {
            val res = runCatching {
                kotlinx.coroutines.withContext(io) {
                    // 覆盖会先清空，动手前自动留一份现场，导错了还能捞回来
                    val snap = if (replace) Backup.snapshot("覆盖前") else ""
                    snap to Backup.importJson(json, scopeSet, replace) { ph, d, t ->
                        taskBridge(TaskProgress(ph, d, t))
                    }
                }
            }
            busy = false
            taskProg = null
            pendingJson = null
            res.onSuccess { (snap, r) ->
                msg = if (r.ok && snap.isNotBlank()) {
                    r.message + "（导入前已自动存快照：$snap）"
                } else {
                    r.message
                }
                if (r.ok) {
                    counts = Backup.counts()
                    brief = Backup.brief()
                    onChanged()
                }
            }.onFailure { e ->
                msg = "导入失败：${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    fun doVacuum() {
        if (busy) return
        busy = true
        msg = "正在整理数据库，数据多时要几秒，别退出…"
        scope.launch {
            val res = kotlinx.coroutines.withContext(io) { runCatching { Backup.vacuum() } }
            busy = false
            res.onSuccess { (ok, text) ->
                msg = text
                if (ok) {
                    counts = Backup.counts()
                    brief = Backup.brief()
                    onChanged()
                }
            }.onFailure { e ->
                msg = "整理失败：${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    fun copyPath(text: String) {        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("备份位置", text))
        msg = "位置已复制：$text"
    }

    /** 在系统「文件」里找这份备份；找不到就退成打开文件，再不行把位置复制给人 */
    fun openInFiles(r: ExportRec) {
        if (!revealBackup(ctx, r.uri, r.path)) {
            copyPath(r.path)
            msg = "这台手机没有能定位到文件的应用，位置已经复制，可以到文件管理器里粘一下"
        }
    }

    /** 删除备份文件 + 这条记录。文件已经被挪走的，只清记录 */
    fun doDelete(r: ExportRec) {
        askDelete = null
        val err = deleteBackupFile(ctx, r)
        recs.remove(r)
        saveRecs(prefs, recs)
        msg = err ?: "已删除备份文件：${r.name}"
    }

    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = "备份与同步",
            subtitle = "数据只在本机，换手机前先备份　v${cn.zhangheng.shuqi.BuildConfig.VERSION_NAME}",
            back = true,
            onBack = onBack
        )
        Box(Modifier.weight(1f)) {
        val backupScroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(backupScroll)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CardBox {
                SectionTitle("要备份的数据", "全选", onRight = {
                    if (picked.size == Backup.ALL.size) picked.clear() else {
                        picked.clear(); picked.addAll(Backup.ALL)
                    }
                })
                Backup.ALL.forEach { k ->
                    val on = picked.contains(k)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { toggle(k) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = on,
                            onCheckedChange = { toggle(k) },
                            colors = CheckboxDefaults.colors(checkedColor = Blue)
                        )
                        Column(Modifier.weight(1f)) {
                            Text(Backup.label(k), fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            Text(Backup.note(k), fontSize = 10.5.sp, color = Sub)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                "${counts[k] ?: 0} ${Backup.unit(k)}",
                                fontSize = 12.sp,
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
            }

            CardBox {
                SectionTitle("两台手机直接同步")
                Text(
                    "同一个 Wi-Fi 下（或一台开热点给另一台连），一台出二维码、一台扫码，" +
                        "不用经过微信和文件，几百条客户几秒钟就过去了。",
                    fontSize = 11.5.sp,
                    color = Ink2,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onSync,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("局域网扫码同步") }
            }

            CardBox {
                SectionTitle("备份")
                Text(
                    "导出一份文件，存进手机「下载/送气助手」文件夹，同时弹出分享，" +
                        "可以直接发微信给自己，也可以拷到新手机。",
                    fontSize = 11.5.sp,
                    color = Ink2,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { exportPass = "" },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("导出备份文件（${picked.size} 类 · ${picked.sumOf { counts[it] ?: 0 }} 条）") }
            }

            if (recs.isNotEmpty()) {
                CardBox {
                    SectionTitle("导出记录", "清空", onRight = { askClearRecs = true })
                    Text(
                        "只留最近一次导出；文件 $EXPORT_KEEP_DAYS 天后自动删除（应用内和下载目录里的都算）。",
                        fontSize = 10.5.sp,
                        color = Sub,
                        lineHeight = 15.sp
                    )
                    recs.forEachIndexed { index, r ->
                        if (index > 0) {
                            Spacer(Modifier.height(8.dp))
                            Divider()
                            Spacer(Modifier.height(8.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                r.name,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(dateTime(r.ts), fontSize = 10.5.sp, color = Sub)
                        }
                        Text("包含：${r.scope}", fontSize = 10.5.sp, color = Sub)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "位置：${r.path}",
                            fontSize = 10.5.sp,
                            color = Ink2,
                            lineHeight = 15.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { openInFiles(r) }
                                .padding(vertical = 2.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallChip3("在文件里打开") { openInFiles(r) }
                            SmallChip3("复制位置") { copyPath(r.path) }
                            SmallChip3("再发一次") { share(r) }
                            SmallChip3("删除", Danger, DangerSoft) { askDelete = r }
                        }
                    }
                }
            }

            CardBox {
                SectionTitle("同步 / 恢复")
                Text(
                    "在新手机上装好 App，选「导入备份」，挑之前发过去的文件。两边的数据就一致了。" +
                        "同一份文件重复导入不会重复记账。",
                    fontSize = 11.5.sp,
                    color = Ink2,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { openDoc.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("导入备份文件") }
                Spacer(Modifier.height(10.dp))
                Hint(
                    "「合并」= 保留手机里现有的，只把缺的补进来，适合两台手机互相同步；" +
                        "「覆盖」= 先清空勾上的那些数据再导入，适合换机后整机恢复。",
                    Ink2,
                    Color(0xFFF4F6FA)
                )
            }

            CardBox {
                SectionTitle("数据库维护")
                Text(
                    "删单、改单多了以后，库文件里会留下一堆空洞，既占空间也拖慢查询。" +
                        "整理一次把这些空间收回去，顺便把写日志合并进主库。数据多时要几秒。",
                    fontSize = 11.5.sp,
                    color = Ink2,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { doVacuum() },
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (busy) "正在整理…" else "整理数据库（回收空间）") }
            }

            // 导出 / 导入进行中：一条进度条，几万条时也能看出在动
            val tp = taskProg
            if (tp != null) {
                Spacer(Modifier.height(10.dp))
                CardBox {
                    ProgressPanel(tp, Blue)
                }
            }

            val m = msg
            if (m != null) {
                Hint(m, Ok, OkSoft)
            }
            // 覆盖导入前自动留的现场：导错了能捞回来
            val snaps = remember(msg) {
                runCatching { Backup.latestSnapshots(3) }.getOrDefault(emptyList())
            }
            if (snaps.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                CardBox {
                    SectionTitle("自动快照")
                    Text(
                        "每次覆盖导入前都会自动留一份现场，只留最近 5 份，存在 App 自己的目录里。",
                        fontSize = 11.sp, color = Sub, lineHeight = 16.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    snaps.forEach { f ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name, fontSize = 12.sp, color = InkDark)
                                Text(fileSize(f.length()), fontSize = 10.5.sp, color = Sub)
                            }
                            SmallChip3("还原这份") {
                                val text = Backup.decodeFile(f)
                                if (text == null) {
                                    msg = "读不出来：${f.absolutePath}"
                                } else {
                                    pendingJson = text
                                    picked.clear()
                                    picked.addAll(Backup.ALL)
                                    msg = "选「覆盖」就会整份还原成那时的数据"
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(72.dp))
        }
        BackToTopButton(
            backupScroll,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
        )
        }
    }

    if (pendingJson != null) {
        AlertDialog(
            onDismissRequest = { pendingJson = null },
            title = { Text("怎么导入？", fontSize = 16.sp) },
            text = {
                Text(
                    "合并：留下现在的数据，只补缺的，重复的自动跳过。\n" +
                        "覆盖：先清空勾上的 ${picked.size} 种数据，再整份写进去。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { doImport(replace = false) }) { Text("合并") }
            },
            dismissButton = {
                TextButton(onClick = { askReplace = true }) {
                    Text("覆盖", color = Danger)
                }
            }
        )
    }

    // 覆盖导入 = 先清空再写，点完再问一句
    if (askReplace) {
        AlertDialog(
            onDismissRequest = { askReplace = false },
            title = { Text("确定覆盖导入？", fontSize = 16.sp) },
            text = {
                Column {
                    Text(
                        "这台手机现在勾上的 ${picked.size} 种数据会先被清空，再用这份备份整份写进去：" +
                            picked.joinToString("、") { Backup.label(it) } + "。",
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Hint("导入前会自动留一份快照，备份页能找回。只想补缺的，用「合并」更稳。", Danger, DangerSoft)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    askReplace = false
                    doImport(replace = true)
                }) { Text("确认覆盖", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { askReplace = false }) { Text("再想想") }
            }
        )
    }

    // 清空导出记录：只清记录不删文件，但也是删，问一句
    if (askClearRecs) {
        AlertDialog(
            onDismissRequest = { askClearRecs = false },
            title = { Text("清空导出记录？", fontSize = 16.sp) },
            text = {
                Column {
                    Text(
                        "列表里的 ${recs.size} 条记录会清掉；手机上已经导出的备份文件还在下载目录里，不会被删。",
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    askClearRecs = false
                    recs.clear()
                    saveRecs(prefs, recs)
                    msg = "导出记录已清空（文件还在下载目录里）"
                }) { Text("清空", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { askClearRecs = false }) { Text("不清") }
            }
        )
    }

    // 删备份文件：文件在磁盘上，删了就没了，先问一句
    val del = askDelete
    if (del != null) {
        AlertDialog(
            onDismissRequest = { askDelete = null },
            title = { Text("删掉这份备份？", fontSize = 16.sp) },
            text = {
                Column {
                    Text(del.name, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "手机上的这个文件会一起删掉，这条导出记录也清掉。删了找不回来，" +
                            "要留底就先「再发一次」给自己。",
                        fontSize = 12.sp,
                        color = Ink2,
                        lineHeight = 18.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { doDelete(del) }) { Text("删除", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { askDelete = null }) { Text("取消") }
            }
        )
    }

    // 导出时设口令：留空就是不加密
    if (exportPass != null) {
        var p1 by remember { mutableStateOf("") }
        var p2 by remember { mutableStateOf("") }
        val tooShort = p1.isNotBlank() && p1.length < 4
        AlertDialog(
            onDismissRequest = { exportPass = null },
            title = { Text("给备份加个口令", fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        value = p1,
                        onValueChange = { p1 = it },
                        label = { Text("口令（至少 4 位，留空不加密）", fontSize = 11.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = p2,
                        onValueChange = { p2 = it },
                        label = { Text("再输一遍", fontSize = 11.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )
                    Spacer(Modifier.height(8.dp))
                    if (tooShort) {
                        Hint("口令太短，至少要 4 位。", Danger, DangerSoft)
                    } else if (p1.isNotBlank() && p1 != p2) {
                        Hint("两次输的不一样。", Danger, DangerSoft)
                    } else if (p1.isBlank()) {
                        Hint(
                            "不加密＝明文文件：客户的名字、电话、地址、欠款全部直接可读，" +
                                "发微信、传网盘、手机被拿去翻都看得见。只在自己手机自己用时再这么导。",
                            Danger,
                            DangerSoft
                        )
                    } else {
                        Hint(
                            "加密后文件是密文，发微信、放网盘都读不出内容；" +
                                "换手机导入时要输同一个口令，忘了就打不开了。",
                            Ink2,
                            Color(0xFFF4F6FA)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pass = p1
                        if (pass.isBlank() || (pass.length >= 4 && pass == p2)) {
                            exportPass = null
                            doExport(pass)
                        }
                    }
                ) { Text(if (p1.isBlank()) "不加密导出" else "加密导出") }
            },
            dismissButton = { TextButton(onClick = { exportPass = null }) { Text("取消") } }
        )
    }

    // 导入密文要口令
    val cipher = askPassFor
    if (cipher != null) {
        var p by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { askPassFor = null },
            title = { Text("这份备份是加密的", fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        value = p,
                        onValueChange = { p = it },
                        label = { Text("导出时设的口令", fontSize = 11.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )
                    Spacer(Modifier.height(8.dp))
                    Hint("口令不对解不开；文件被改过也解不开，会直接拒绝导入。", Ink2, Color(0xFFF4F6FA))
                }
            },
            confirmButton = {
                TextButton(onClick = { unlock(cipher, p) }) { Text("解开") }
            },
            dismissButton = { TextButton(onClick = { askPassFor = null }) { Text("取消") } }
        )
    }
}

private fun fileSize(n: Long): String = when {
    n >= 1024 * 1024 -> String.format(Locale.CHINA, "%.1f MB", n / 1024.0 / 1024.0)
    n >= 1024 -> String.format(Locale.CHINA, "%.0f KB", n / 1024.0)
    else -> "$n B"
}

@Composable
private fun SmallChip3(
    text: String,
    color: Color = Blue,
    bg: Color = BlueSoft,
    onClick: () -> Unit
) {
    Text(
        text,
        fontSize = 11.sp,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 5.dp)
    )
}
