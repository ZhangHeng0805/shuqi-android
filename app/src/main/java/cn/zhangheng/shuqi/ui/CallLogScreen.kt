package cn.zhangheng.shuqi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.zhangheng.shuqi.data.CallLogRow
import cn.zhangheng.shuqi.data.Repo
import cn.zhangheng.shuqi.util.CallWatch

/**
 * 来电记录：每通来电一行，认出客户带欠款欠瓶快照，认不出的留号码。
 * 只存在本机，不进同步 / 导出（换手机时号码不跟着跑）。
 */
@Composable
fun CallLogScreen(
    onOpenCustomer: (Long) -> Unit,
    /** 陌生号码一键建客户：把记录 id 和号码带过去，建好后回填这条记录 */
    onNewCustomer: (logId: Long, number: String) -> Unit,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    var kw by remember { mutableStateOf("") }
    // 0 全部、1 老客户、2 陌生号码
    var kind by remember { mutableStateOf(0) }
    var askClear by remember { mutableStateOf(false) }

    // 来电是收到广播时写入的，靠 CallWatch.rev 让这一页跟着刷新
    val stat = query(DataRev.v, CallWatch.rev) { Repo.callLogStat() }
    val list = query(DataRev.v, kw, kind, CallWatch.rev) { Repo.callLogs(kw, kind) }
    val rows = list.orEmpty()
    val st = stat

    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = "来电记录",
            subtitle = "只存在这台手机 · 共 ${st?.total ?: 0} 条" +
                if ((st?.today ?: 0) > 0) "（今天 ${st!!.today} 通）" else "",
            back = true,
            onBack = onBack,
            action = "清空",
            onAction = { if ((st?.total ?: 0) > 0) askClear = true }
        )

        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                FilterChip("全部", st?.total ?: 0, kind == 0) { kind = 0 }
                FilterChip("老客户", st?.known ?: 0, kind == 1) { kind = 1 }
                FilterChip("陌生", st?.unknown ?: 0, kind == 2) { kind = 2 }
            }
            OutlinedTextField(
                value = kw,
                onValueChange = { kw = it },
                placeholder = { Text("搜号码或客户名", fontSize = 13.sp) },
                trailingIcon = { ClearTrailing(kw) { kw = "" } },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = fieldColors()
            )
        }

        val scroll = rememberLazyListState()
        Box(Modifier.weight(1f)) {
            LazyColumn(
                state = scroll,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val kwT = kw.trim()
                if (list == null) {
                    item { Hint("正在读记录…", Ink2, Color(0xFFF4F6FA)) }
                } else if (rows.isEmpty()) {
                    item {
                        Hint(
                            when {
                                kwT.isNotBlank() -> "没有匹配的记录。换个号码或名字试试，或者把上面的筛选改回「全部」。"
                                st?.total == 0 -> "还没有来电记录。\n开启首页顶栏的「☎」之后，来电会自动记下号码；认出老客户还会一起记当时欠多少钱、欠几只瓶。"
                                else -> "这一类还没有记录。"
                            }
                        )
                    }
                } else {
                    item {
                        Text(
                            "共 ${rows.size} 条" +
                                if (kwT.isNotBlank()) "（搜「$kwT」）" else "",
                            fontSize = 11.5.sp,
                            color = Sub,
                            modifier = Modifier.padding(start = 2.dp, bottom = 2.dp)
                        )
                    }
                    items(rows, key = { it.id }) { row ->
                        CallLogItem(
                            row = row,
                            onClick = {
                                val id = row.customerId
                                if (row.known && id != null && id > 0L) {
                                    onOpenCustomer(id)
                                } else {
                                    copyNumber(ctx, row.number)
                                }
                            },
                            onNewCustomer = { onNewCustomer(row.id, row.number) }
                        )
                    }
                    item {
                        Text(
                            "记录只保存本机，不会随同步 / 导出带走。" +
                                "点老客户一条可以进他的客户页；陌生号码点「＋ 建客户」直接建档，号码自动带过去。",
                            fontSize = 11.sp,
                            color = Sub,
                            modifier = Modifier.padding(start = 2.dp, top = 4.dp)
                        )
                    }
                }
            }
            BackToTopButton(
                scroll,
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 16.dp)
            )
        }
    }

    if (askClear) {
        AlertDialog(
            onDismissRequest = { askClear = false },
            title = { Text("清空来电记录？", fontSize = 16.sp) },
            text = {
                Text(
                    "一共 ${st?.total ?: 0} 条来电记录会被删掉，删了找不回来。" +
                        "客户、单据、收款都不受影响。",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askClear = false
                    Repo.clearCallLogs()
                    CallWatch.rev += 1
                    android.widget.Toast.makeText(
                        ctx, "来电记录已清空", android.widget.Toast.LENGTH_SHORT
                    ).show()
                }) { Text("清空", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { askClear = false }) { Text("算了") }
            }
        )
    }
}

@Composable
private fun CallLogItem(row: CallLogRow, onClick: () -> Unit, onNewCustomer: () -> Unit) {
    val known = row.known
    val title = if (known && row.name.isNotBlank()) row.name else row.number.ifBlank { "未知号码" }
    val sub = buildString {
        if (known && row.number.isNotBlank()) {
            append(prettyNumber(row.number))
            append("　")
        }
        append(dayTime(row.ts))
        if (!known) append("　不定人，可点右边建客户")
    }
    CardBox(pad = 12.dp, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (known) BlueSoft else Color(0xFFF1F3F7)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (known && row.name.isNotBlank()) row.name.take(1) else "☎",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (known) Blue else Sub
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = InkDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    sub,
                    fontSize = 11.sp,
                    color = Sub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            if (known) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        if (row.debt > 0.001) "欠 ¥${money2(row.debt)}" else "已结清",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (row.debt > 0.001) Warn else Ok
                    )
                    if (row.bottles > 0) {
                        Spacer(Modifier.height(2.dp))
                        Text("欠瓶 ${row.bottles} 只", fontSize = 11.sp, color = Violet)
                    }
                }
            } else {
                // 陌生号码：右上角直接建客户，号码会带到新增页里
                Column(horizontalAlignment = Alignment.End) {
                    Text("陌生号码", fontSize = 11.sp, color = Sub)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "＋ 建客户",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Blue)
                            .clickable { onNewCustomer() }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

/** 11 位手机号按 3-4-4 断开，电话里念、核对都方便 */
private fun prettyNumber(n: String): String =
    if (n.length == 11) "${n.substring(0, 3)} ${n.substring(3, 7)} ${n.substring(7)}" else n

private fun copyNumber(ctx: android.content.Context, number: String) {
    try {
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("phone", number))
        android.widget.Toast.makeText(ctx, "号码已复制", android.widget.Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        android.widget.Toast.makeText(ctx, "复制失败", android.widget.Toast.LENGTH_SHORT).show()
    }
}
