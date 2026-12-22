package cn.zhangheng.shuqi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.zhangheng.shuqi.data.Repo
import kotlinx.coroutines.launch
import java.util.Calendar

/** 记账单里混排的一条：kind = day（日结现金）/ out（开销） */
private data class CashItem(
    val kind: String,
    val ts: Long,
    val day: Long,
    val amount: Double,
    val note: String,
    val outId: Long? = null,
    val cash: Double = 0.0,
    val wechat: Double = 0.0,
    val alipay: Double = 0.0
)

/** 一条金额输入：标签 + ¥ 输入框，三种渠道共用 */
@Composable
private fun MoneyField(label: String, hint: String, value: String, accent: Color, onChange: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(52.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(accent.copy(alpha = 0.12f))
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = accent, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        OutlinedTextField(
            value = value,
            onValueChange = { onChange(it.filter { ch -> ch.isDigit() || ch == '.' }) },
            keyboardOptions = kMoney,
            placeholder = { Text(hint, fontSize = 11.sp) },
            prefix = { Text("¥", fontSize = 12.sp) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f),
            colors = fieldColors()
        )
    }
}

/** 日结里的一小块渠道金额 */
@Composable
private fun MiniMoney(label: String, value: Double, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 10.sp, color = Sub)
        Spacer(Modifier.width(3.dp))
        Text("¥${money(value)}", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = color)
    }
}

/**
 * 一笔开销的表单：金额 + 花在哪 + 记哪天。
 * 新记和改旧的用同一个，省得两边字段各改一半对不上。
 */
@Composable
private fun OutDialog(
    title: String,
    today: Long,
    initAmount: String,
    initNote: String,
    initDay: Long,
    confirmText: String,
    hint: String,
    onSave: (amount: Double, note: String, day: Long) -> Unit,
    onDismiss: () -> Unit
) {
    var outAmount by remember { mutableStateOf(initAmount) }
    var outNote by remember { mutableStateOf(initNote) }
    var outDay by remember { mutableStateOf(initDay) }
    var outPick by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontSize = 16.sp) },
        text = {
            Column {
                OutlinedTextField(
                    value = outAmount,
                    onValueChange = { outAmount = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    keyboardOptions = kMoney,
                    label = { Text("花了多少钱", fontSize = 11.sp) },
                    prefix = { Text("¥", fontSize = 13.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = outNote,
                    onValueChange = { outNote = it },
                    label = { Text("花在哪了（可不填）", fontSize = 11.sp) },
                    placeholder = { Text("进货、修车、加油、吃饭…") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors()
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    FilterChip("今天", -1, outDay == today) { outDay = today }
                    FilterChip("昨天", -1, outDay == today - 86400000L) {
                        outDay = today - 86400000L
                    }
                    FilterChip(
                        if (outDay == today || outDay == today - 86400000L) "选日期"
                        else "${mdText(outDay)} 改",
                        -1,
                        outDay != today && outDay != today - 86400000L
                    ) { outPick = true }
                }
                Spacer(Modifier.height(8.dp))
                Hint(
                    "记在 ${mdText(outDay)}${if (outDay == today) "（今天）" else "（补录）"}，$hint",
                    Ink2,
                    Color(0xFFF4F6FA)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = outAmount.toDoubleOrNull() ?: 0.0
                if (v > 0) onSave(v, outNote.trim(), outDay)
                onDismiss()
            }) { Text(confirmText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
    if (outPick) {
        DayPickDialog(
            title = "这笔开销记在哪天",
            init = outDay,
            onPick = { d ->
                outDay = d
                outPick = false
            },
            onDismiss = { outPick = false }
        )
    }
}

/**
 * 记账单：每天算完账，把手里现金记下来，顺带记当天的开销。
 * 和开单/充气是两本账，这里只管「手里有多少钱、花出去多少」。
 */
@Composable
fun CashScreen(onBack: () -> Unit) {
    var rev by remember { mutableStateOf(0) }
    val today = remember(DataRev.v) { Repo.todayStart() }
    // 日结默认记今天，补账时可以改到别的日子
    var selDay by remember { mutableStateOf(today) }
    val selRec = remember(rev, DataRev.v, selDay) { Repo.cashDay(selDay) }
    val days = remember(rev, DataRev.v) { Repo.cashDays(200) }
    val outs = remember(rev, DataRev.v) { Repo.cashOuts(500) }

    // 明细的日期检索，跟报表同一套 chips
    var dateFilter by remember { mutableStateOf("全部时间") }
    var dayFrom by remember { mutableStateOf<Long?>(null) }
    var dayTo by remember { mutableStateOf<Long?>(null) }
    var pickWhich by remember { mutableStateOf(0) }
    // 明细再分「日结 / 开销」，开销不设类别，想找哪笔直接搜备注或金额
    var kindFilter by remember { mutableStateOf("全部") }
    var kw by remember { mutableStateOf("") }

    val monthStart = remember {
        Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val monthOut = remember(rev, DataRev.v) { Repo.cashOutSum(monthStart) }
    val monthOutCount = outs.count { it.ts >= monthStart }
    val lastCash = days.firstOrNull()

    // 日结三种渠道的月合计，方便看这个月微信支付宝收了多少
    val monthDays = days.filter { it.day >= monthStart }
    val monthCash = monthDays.sumOf { it.cash }
    val monthWechat = monthDays.sumOf { it.wechat }
    val monthAlipay = monthDays.sumOf { it.alipay }

    var cashIn by remember(selRec) {
        mutableStateOf(selRec?.let { if (it.cash == 0.0) "" else money(it.cash) } ?: "")
    }
    var wechatIn by remember(selRec) {
        mutableStateOf(selRec?.let { if (it.wechat == 0.0) "" else money(it.wechat) } ?: "")
    }
    var alipayIn by remember(selRec) {
        mutableStateOf(selRec?.let { if (it.alipay == 0.0) "" else money(it.alipay) } ?: "")
    }
    var note by remember(selRec) { mutableStateOf(selRec?.note ?: "") }
    val inTotal = (cashIn.toDoubleOrNull() ?: 0.0) +
        (wechatIn.toDoubleOrNull() ?: 0.0) + (alipayIn.toDoubleOrNull() ?: 0.0)

    var addOut by remember { mutableStateOf(false) }
    // 点明细里的一笔开销 → 带着原值打开同一个表单改
    var editOut by remember { mutableStateOf<CashItem?>(null) }
    var delOut by remember { mutableStateOf<Long?>(null) }
    var delDay by remember { mutableStateOf<Long?>(null) }

    // 日期范围
    val dateStart = when (dateFilter) {
        "今日" -> today
        "昨天" -> today - 86400000L
        "近7天" -> today - 6 * 86400000L
        "本月" -> monthStart
        "自定义" -> dayFrom ?: 0L
        else -> 0L
    }
    val dateEnd = when (dateFilter) {
        "今日" -> today + 86400000L
        "昨天" -> today
        "自定义" -> if (dayTo != null) dayTo!! + 86400000L else Long.MAX_VALUE
        else -> Long.MAX_VALUE
    }

    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = "记账单",
            subtitle = "算完账记下手里现金，顺手记开销",
            back = true,
            onBack = onBack,
            color = Ok
        )
        Box(Modifier.weight(1f)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 日结：默认今天，补账可改日期；现金 / 微信 / 支付宝分开填
            CardBox {
                SectionTitle(
                    "${mdText(selDay)} ${if (selDay == today) "· 今天" else "· 补账"}",
                    if (selRec != null) "已记 ¥${money2(selRec!!.amount)}" else "还没记"
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    FilterChip("今天", -1, selDay == today) { selDay = today }
                    FilterChip("昨天", -1, selDay == today - 86400000L) { selDay = today - 86400000L }
                    FilterChip("选日期", -1, selDay != today && selDay != today - 86400000L) {
                        pickWhich = 3
                    }
                }
                if (selDay > today) {
                    Spacer(Modifier.height(6.dp))
                    Hint("选的是以后的日子。要记今天的账，点上面的「今天」。")
                }
                Spacer(Modifier.height(8.dp))
                MoneyField("现金", "手里现钞", cashIn, Blue) { cashIn = it }
                Spacer(Modifier.height(8.dp))
                MoneyField("微信", "微信到账", wechatIn, Ok) { wechatIn = it }
                Spacer(Modifier.height(8.dp))
                MoneyField("支付宝", "支付宝到账", alipayIn, Violet) { alipayIn = it }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF4F6FA))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("合计", fontSize = 12.sp, color = Sub)
                    Spacer(Modifier.weight(1f))
                    Text("¥${money2(inTotal)}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = InkDark)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（可不填）", fontSize = 11.sp) },
                    placeholder = { Text("今天收了 600，拿 200 进货…") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors()
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { addOut = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("记一笔开销") }
                    Button(
                        onClick = {
                            Repo.saveCashDay(
                                selDay,
                                cashIn.toDoubleOrNull() ?: 0.0,
                                wechatIn.toDoubleOrNull() ?: 0.0,
                                alipayIn.toDoubleOrNull() ?: 0.0,
                                note.trim()
                            )
                            rev++
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            when {
                                selRec == null && selDay == today -> "记下今天"
                                selRec == null -> "补记这天"
                                else -> "更新这天"
                            }
                        )
                    }
                }
                val prev = days.firstOrNull { it.day < selDay }
                if (prev != null) {
                    Spacer(Modifier.height(8.dp))
                    Hint(
                        "上次（${mdText(prev.day)}）手里合计 ¥${money2(prev.amount)}（现金 ${money(prev.cash)} · 微信 ${money(prev.wechat)} · 支付宝 ${money(prev.alipay)}），对账时对照着算。",
                        Ink2,
                        Color(0xFFF4F6FA)
                    )
                }
            }

            // 本月概览
            CardBox {
                SectionTitle("本月概览", "记了 ${monthDays.size} 天")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("本月现金", "¥${money2(monthCash)}", Blue)
                    KV("本月微信", "¥${money2(monthWechat)}", Ok)
                    KV("本月支付宝", "¥${money2(monthAlipay)}", Violet)
                }
                Spacer(Modifier.height(8.dp))
                Divider()
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("本月开销", "¥${money2(monthOut)}", if (monthOut > 0.001) Warn else InkDark)
                    KV("开销笔数", "$monthOutCount 笔")
                    KV(
                        "最近合计",
                        if (lastCash != null) "¥${money2(lastCash.amount)}" else "—",
                        Ok
                    )
                }
            }

            // 明细：先选日期，再和开销按时间混排
            SectionTitle("明细", "范围：$dateFilter")
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                listOf("全部时间", "今日", "昨天", "近7天", "本月", "自定义").forEach { d ->
                    FilterChip(d, -1, dateFilter == d) {
                        if (d == "自定义") {
                            if (dayFrom == null) dayFrom = today - 6 * 86400000L
                            if (dayTo == null) dayTo = today
                            pickWhich = 1
                        }
                        dateFilter = d
                    }
                }
            }
            if (dateFilter == "自定义") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip("开始 ${mdText(dayFrom)}", -1, false) { pickWhich = 1 }
                    FilterChip("结束 ${mdText(dayTo)}", -1, false) { pickWhich = 2 }
                    FilterChip("清空", -1, false) {
                        dayFrom = null
                        dayTo = null
                        dateFilter = "全部时间"
                    }
                }
            }

            val feed = remember(days, outs, dateStart, dateEnd) {
                val list = mutableListOf<CashItem>()
                // 按「记的是哪天」筛，不能按录入时间筛：补账的日子录入时间是今天，
                // 按 ts 筛会让补录的记录落到「今日」里，看着像筛错了。
                days.forEach { d ->
                    if (d.day >= dateStart && d.day < dateEnd) {
                        list += CashItem("day", d.ts, d.day, d.amount, d.note, null, d.cash, d.wechat, d.alipay)
                    }
                }
                outs.forEach { o ->
                    if (o.day >= dateStart && o.day < dateEnd) {
                        list += CashItem("out", o.ts, o.day, o.amount, o.note, o.id)
                    }
                }
                list.sortedWith(compareByDescending<CashItem> { it.day }.thenByDescending { it.ts })
            }
            // 再按种类挑：日结 / 开销；开销不设类别，下面搜索框按备注或金额找
            val dayCnt = feed.count { it.kind == "day" }
            val outCnt = feed.count { it.kind == "out" }
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                FilterChip("全部", feed.size, kindFilter == "全部") { kindFilter = "全部" }
                FilterChip("日结", dayCnt, kindFilter == "日结") { kindFilter = "日结" }
                FilterChip("开销", outCnt, kindFilter == "开销") { kindFilter = "开销" }
            }
            OutlinedTextField(
                value = kw,
                onValueChange = { kw = it },
                placeholder = { Text("搜备注或金额，例如「加油」「300」", fontSize = 13.sp) },
                trailingIcon = { ClearTrailing(kw) { kw = "" } },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = fieldColors()
            )

            val kwT = kw.trim()
            val kindOnly = when (kindFilter) {
                "日结" -> feed.filter { it.kind == "day" }
                "开销" -> feed.filter { it.kind == "out" }
                else -> feed
            }
            val shown = if (kwT.isBlank()) kindOnly else kindOnly.filter {
                it.note.contains(kwT, ignoreCase = true) || money2(it.amount).contains(kwT)
            }
            val feedDays = shown.count { it.kind == "day" }
            val feedOut = shown.filter { it.kind == "out" }.sumOf { it.amount }
            SectionTitle("共 ${shown.size} 条", "日结 $feedDays 天 · 开销 ¥${money2(feedOut)}")
            if (shown.isEmpty()) {
                Hint(
                    if (feed.isEmpty()) {
                        "这段时间还没有记录。算完账把现金、微信、支付宝填上去，花出去的钱也记一笔。"
                    } else {
                        "没有匹配的记录。换个词搜，或者把上面的筛选改回「全部」。"
                    }
                )
            }
            shown.forEach { item ->
                if (item.kind == "day") {
                    SwipeDelete(onDelete = { delDay = item.day }) {
                        CardBox(onClick = {
                            // 这天的日结就在上面那张表单里改：切到这天，再滚回去
                            selDay = item.day
                            scope.launch { scroll.animateScrollTo(0) }
                        }) {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "${mdText(item.day)} 日结",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        "合计 ¥${money2(item.amount)}",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Ok
                                    )
                                }
                                Spacer(Modifier.height(5.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    if (item.cash > 0.001) MiniMoney("现金", item.cash, Blue)
                                    if (item.wechat > 0.001) MiniMoney("微信", item.wechat, Ok)
                                    if (item.alipay > 0.001) MiniMoney("支付宝", item.alipay, Violet)
                                }
                                if (item.note.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(item.note, fontSize = 10.5.sp, color = Sub)
                                }
                            }
                        }
                    }
                } else {
                    SwipeDelete(onDelete = { delOut = item.outId }) {
                        CardBox(onClick = { editOut = item }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (item.note.isBlank()) "开销" else "开销 · ${item.note}",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(dayTime(item.ts), fontSize = 10.5.sp, color = Sub)
                                }
                                Text(
                                    "−¥${money2(item.amount)}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Warn
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(72.dp))
        }
        BackToTopButton(
            scroll,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
        )
        }
    }

    if (addOut) {
        OutDialog(
            title = "记一笔开销",
            today = today,
            initAmount = "",
            initNote = "",
            initDay = today,
            confirmText = "记下",
            hint = "只记在记账单里，不影响客户欠款和开单金额。",
            onSave = { amount, outNote, outDay ->
                Repo.saveCashOut(amount, outNote, outDay)
                rev++
            },
            onDismiss = { addOut = false }
        )
    }

    // 明细里点一笔开销，就地改金额 / 备注 / 日期
    val editing = editOut
    if (editing != null) {
        OutDialog(
            title = "改这笔开销",
            today = today,
            initAmount = money2(editing.amount),
            initNote = editing.note,
            initDay = editing.day,
            confirmText = "保存修改",
            hint = "改完开销合计会跟着变，客户欠款和开单金额不受影响。",
            onSave = { amount, outNote, outDay ->
                Repo.updateCashOut(editing.outId!!, amount, outNote, outDay)
                rev++
            },
            onDismiss = { editOut = null }
        )
    }

    val doId = delOut
    if (doId != null) {
        AlertDialog(
            onDismissRequest = { delOut = null },
            title = { Text("删掉这笔开销？", fontSize = 16.sp) },
            text = { Text("删了不会补回来，开销合计会跟着少。", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    Repo.deleteCashOut(doId)
                    delOut = null
                    rev++
                }) { Text("确认删除", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { delOut = null }) { Text("不删") } }
        )
    }

    val dd = delDay
    if (dd != null) {
        AlertDialog(
            onDismissRequest = { delDay = null },
            title = { Text("删掉这天的日结？", fontSize = 16.sp) },
            text = { Text("只是把 ${mdText(dd)} 记的现金去掉，当天的开销记录还在。", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    Repo.deleteCashDay(dd)
                    delDay = null
                    rev++
                }) { Text("确认删除", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { delDay = null }) { Text("不删") } }
        )
    }

    if (pickWhich != 0) {
        DayPickDialog(
            title = when (pickWhich) {
                1 -> "明细从哪天开始"
                2 -> "明细到哪天结束"
                else -> "补记哪一天的账"
            },
            init = when (pickWhich) {
                1 -> dayFrom
                2 -> dayTo
                else -> selDay
            },
            onPick = { d ->
                when (pickWhich) {
                    1 -> {
                        dayFrom = d
                        if (dayTo != null && dayTo!! < d) dayTo = d
                        dateFilter = "自定义"
                    }
                    2 -> {
                        dayTo = d
                        if (dayFrom != null && dayFrom!! > d) dayFrom = d
                        dateFilter = "自定义"
                    }
                    else -> selDay = d
                }
                pickWhich = 0
            },
            onDismiss = { pickWhich = 0 }
        )
    }
}
