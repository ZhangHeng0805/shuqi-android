package cn.zhangheng.shuqi.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.zhangheng.shuqi.data.CustomerBrief
import cn.zhangheng.shuqi.data.Repo
import cn.zhangheng.shuqi.util.Pinyin
import kotlinx.coroutines.launch
import java.text.Collator
import java.util.Locale


// ---------------- 客户列表 ----------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CustomersScreen(
    pickMode: Boolean,
    onOpen: (Long) -> Unit,
    onNew: () -> Unit,
    onPick: (Long) -> Unit,
    onBack: () -> Unit,
    ui: CustomersUi = remember { CustomersUi() }
) {

    var q by ui.q
    val ctx = LocalContext.current
    var rev by remember { mutableStateOf(0) }
    // 打字时只更新输入框，停手 150ms 才真正查库：
    // 客户搜索要为每户算欠款和欠瓶（4 个关联子查询），一个字查一次就是一路掉帧
    var appliedQ by remember { mutableStateOf(q) }
    LaunchedEffect(q) {
        if (q == appliedQ) return@LaunchedEffect
        kotlinx.coroutines.delay(150)
        appliedQ = q
    }
    val list = remember(appliedQ, rev, DataRev.v) { Repo.customers(appliedQ) }
    var delCustomer by remember { mutableStateOf<Long?>(null) }

    // 未结算的钉在最前面，其余按首字母分段
    // 预售单（钱先收了、气还没送）也算未结算：回头要补送的那几户得能在最上面找到
    val isOpen = { c: CustomerBrief -> c.debt > 0.001 || c.bottles != 0 || c.pendingCnt > 0 }
    val openDebt = remember(list) { list.filter(isOpen) }
    val settled = remember(list) { list.filter { !isOpen(it) } }

    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = if (pickMode) "选客户开单" else "客户",
            subtitle = when {
                openDebt.isEmpty() -> if (pickMode) "点客户直接开单" else "共 ${list.size} 户"
                else -> "共 ${list.size} 户 · ${openDebt.size} 户未结算"
            },
            // 客户是底部标签页，返回箭头没地方去；只有进来挑客户时才留
            back = pickMode,
            onBack = onBack,
            action = "＋新增",
            onAction = onNew
        )
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = q,
                onValueChange = { q = it },
                placeholder = { Text("搜名字 / 电话 / 地址 / 备注", fontSize = 13.sp) },
                trailingIcon = { ClearTrailing(q) { q = "" } },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = fieldColors()
            )
        }
        // 底部让位统一在 App 里做了（非标签页给 navigationBarsPadding），这里不用再补
        Box(Modifier.weight(1f)) {
            val scope = rememberCoroutineScope()
            val listState = ui.listState

            // 未结算的钉在最前面；其余跟手机通讯录一样按首字母分段
            val groups = remember(settled) { byInitial(settled) }
            // 索引条上每个字母落在列表的第几行，用来跳转
            val jump = remember(openDebt, groups) {
                val m = HashMap<String, Int>()
                var i = 0
                if (openDebt.isNotEmpty()) {
                    m[OPEN_KEY] = 0
                    i += openDebt.size + 1
                }
                groups.forEach { (ch, rows) ->
                    m[ch.toString()] = i
                    i += rows.size + 1
                }
                m
            }

            // 工作台「今日要提醒」点进来：列表默认会恢复到上次那一屏，
            // 这里主动拉回未结算段；消费掉标记，之后从详情返回仍然停在原处
            LaunchedEffect(ui.seekOpen.value, jump, list.size) {
                if (!ui.seekOpen.value) return@LaunchedEffect
                if (list.isNotEmpty()) listState.scrollToItem(jump[OPEN_KEY] ?: 0, 0)
                ui.seekOpen.value = false
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = 30.dp),
                contentPadding = PaddingValues(start = 14.dp, end = 8.dp, top = 4.dp, bottom = 78.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (openDebt.isNotEmpty()) {
                    stickyHeader(key = "h-open") {
                        LetterHead(
                            "未结算",
                            buildString {
                                append("${openDebt.size} 户 · 共欠 ¥${money2(openDebt.sumOf { it.debt })}")
                                // 只欠瓶没欠钱的户也算未结算，标题里得把瓶数交代清楚，不然看不出在提醒什么
                                val bottles = openDebt.sumOf { it.bottles }
                                if (bottles != 0) append(" · 欠瓶 $bottles 只")
                                // 预售单也一样：这些户不欠钱不欠瓶，但还有气没送，得交代清楚
                                val pending = openDebt.sumOf { it.pendingCnt }
                                if (pending > 0) append(" · 待送气 $pending 单")
                            }
                        )
                    }
                    items(openDebt, key = { "c${it.id}" }) { c ->
                        CustomerRow(c, pickMode, onOpen, onPick) { delCustomer = it }
                    }
                }
                groups.forEach { (ch, rows) ->
                    stickyHeader(key = "h-$ch") {
                        LetterHead(
                            if (ch == Pinyin.OTHER) "其他" else ch.toString(),
                            if (ch == Pinyin.OTHER) "${rows.size} 户 · 拼音认不出来，暂时放这" else "${rows.size} 户"
                        )
                    }
                    items(rows, key = { "c${it.id}" }) { c ->
                        CustomerRow(c, pickMode, onOpen, onPick) { delCustomer = it }
                    }
                }
                if (list.isEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Hint(
                                if (appliedQ.isBlank()) "还没有客户，先建一个。"
                                else "没找到「$appliedQ」。",
                                Ink2,
                                Color(0xFFF1F3F7)
                            )
                            // 搜不着就地建：名字跟着走，建完直接开单，
                            // 不用退回列表再搜一遍、名字也不用再打第二遍
                            CardBox(onClick = onNew, pad = 12.dp) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(BlueSoft),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "＋",
                                            color = Blue,
                                            fontSize = 19.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            if (appliedQ.isBlank()) "新建客户"
                                            else "新建「$appliedQ」",
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = InkDark,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            if (pickMode) "名字直接带过去，建好就开单"
                                            else "名字直接带过去，记得再补电话和地址",
                                            fontSize = 11.sp,
                                            color = Sub
                                        )
                                    }
                                    Text("›", fontSize = 16.sp, color = Sub)
                                }
                            }
                        }
                    }
                }
            }

            // 右侧字母条：铺满整个列表高度、每格均分，点一下跳到那一段；这一页没有的字母是灰的
            Column(
                Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(28.dp)
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 注意别写成 listOf(OPEN_KEY) + ALPHABET：String 会被当成一整个元素，
                // 结果整串字母挤在一行横着显示，要逐字母拆开
                (listOf(OPEN_KEY) + ALPHABET.map { it.toString() }).forEach { key ->
                    val at = jump[key]
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(7.dp))
                            .clickable(enabled = at != null) {
                                at?.let { i -> scope.launch { listState.scrollToItem(i) } }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            key,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (at != null) Blue else Sub.copy(alpha = 0.3f)
                        )
                    }
                }
            }

            BackToTopButton(
                listState,
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 36.dp, bottom = 18.dp)
            )
        }
    }

    val dc = delCustomer
    if (dc != null) {
        val target = list.firstOrNull { it.id == dc }
        AlertDialog(
            onDismissRequest = { delCustomer = null },
            title = { Text("删掉这个客户？", fontSize = 16.sp) },
            text = {
                Text(
                    buildString {
                        append("「${target?.name ?: ""}」")
                        if (target != null && target.debt > 0) append("还欠 ¥${money2(target.debt)}，")
                        append("电话、地址、开单、收款记录都会一起删掉，不能撤销。")
                    },
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    Repo.deleteCustomer(dc)
                    delCustomer = null
                    rev++
                }) { Text("确认删除", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { delCustomer = null }) { Text("不删") } }
        )
    }
}

// ---------------- 客户列表：分组与行 ----------------

/** 索引条最上面那一格，指的是「未结算」这一段 */
private const val OPEN_KEY = "未"

private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"

private val nameCollator: Collator = Collator.getInstance(Locale.CHINA)

/** 按首字母分段，段内按拼音排；没认出来的归到「其他」放最后 */
private fun byInitial(list: List<CustomerBrief>): List<Pair<Char, List<CustomerBrief>>> {
    // 每家只算一次首字母（转拼音不算便宜），再按 首字母 → 拼音 → id 排
    val keyed = list.map { it to Pinyin.initial(it.name) }
    val sorted = keyed.sortedWith { a, b ->
        val ka = if (a.second == Pinyin.OTHER) "ZZZ#" else a.second.toString()
        val kb = if (b.second == Pinyin.OTHER) "ZZZ#" else b.second.toString()
        var r = ka.compareTo(kb)
        if (r == 0) r = nameCollator.compare(a.first.name, b.first.name)
        if (r == 0) r = a.first.id.compareTo(b.first.id)
        r
    }
    return sorted.map { it.first to it.second }
        .groupBy({ it.second }, { it.first })
        .toList()
}

@Composable
private fun LetterHead(title: String, hint: String) {
    Row(
        Modifier
            .fillMaxWidth()
            // 字母条是吸顶的，底色要跟页面一致，不然卡片会从字后面透出来
            .background(BgColor)
            .padding(start = 2.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Blue)
        Spacer(Modifier.width(6.dp))
        Text(hint, fontSize = 10.5.sp, color = Sub)
    }
}

@Composable
private fun CustomerRow(
    c: CustomerBrief,
    pickMode: Boolean,
    onOpen: (Long) -> Unit,
    onPick: (Long) -> Unit,
    onDelete: (Long) -> Unit
) {
    SwipeDelete(onDelete = { onDelete(c.id) }) {
        CardBox(onClick = { if (pickMode) onPick(c.id) else onOpen(c.id) }, pad = 12.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(BlueSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        c.name.take(1),
                        color = Blue,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                BoxWithConstraints(Modifier.weight(1f)) {
                    // 电话和备注要不要并排放，看这一列还剩多少宽度：
                    // 并排后备注至少还能露出 10 个汉字才有意义，挤得只能看到两三个字，
                    // 不如退回去上下两行（小屏幕、系统大字号、带欠瓶的宽行都走这条路）
                    val measurer = rememberTextMeasurer()
                    val hasPhone = c.phone.isNotBlank()
                    val hasNote = c.note.isNotBlank()
                    val phoneWidth = remember(c.phone) {
                        if (hasPhone) measurer.measure(c.phone, phoneMeasure).size.width else 0
                    }
                    val noteNeed = remember { measurer.measure(NOTE_SAMPLE, noteMeasure).size.width }
                    val gap = with(LocalDensity.current) { (6.dp + 9.dp + 1.8.dp).toPx() }
                    val inline = hasPhone && hasNote && run {
                        val room = with(LocalDensity.current) { maxWidth.toPx() }
                        phoneWidth + gap + noteNeed <= room
                    }
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            c.name,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = InkDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (inline) {
                            Row(
                                Modifier.padding(top = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    c.phone,
                                    fontSize = 11.5.sp,
                                    color = Ink2,
                                    style = TNUM,
                                    maxLines = 1
                                )
                                Spacer(Modifier.width(6.dp))
                                NoteLine(c.note, Modifier.weight(1f, fill = false))
                            }
                        } else {
                            if (hasPhone) {
                                Text(
                                    c.phone,
                                    fontSize = 11.5.sp,
                                    color = Ink2,
                                    style = TNUM,
                                    maxLines = 1,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                            if (hasNote) {
                                NoteLine(
                                    c.note,
                                    Modifier.padding(top = if (hasPhone) 3.dp else 2.dp)
                                )
                            }
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    if (c.debt > 0) {
                        Text("欠 ¥${money2(c.debt)}", fontSize = 12.sp, color = Warn,
                            fontWeight = FontWeight.Bold, style = TNUM)
                    } else {
                        // 不欠款就别占一行字说「不欠款」，报最近一次开单时间更有用
                        Text(
                            if (c.lastAt > 0) dayShort(c.lastAt) else "还没开过单",
                            fontSize = 11.sp,
                            color = Sub,
                            style = TNUM
                        )
                    }
                    if (c.bottles != 0) {
                        Text("欠瓶 ${c.bottles} 只", fontSize = 11.sp, color = Violet, style = TNUM)
                    }
                    // 预售单：钱已经收了但气还没送，既不欠钱也不欠瓶，单独标一行免得被漏掉
                    if (c.pendingCnt > 0) {
                        Text(
                            "待送气 ${c.pendingCnt} 单 ¥${money2(c.pendingAmt)}",
                            fontSize = 11.sp,
                            color = Blue,
                            fontWeight = FontWeight.Bold,
                            style = TNUM
                        )
                    }
                }
            }
        }
    }
}

/** 判断「并排够不够」时的基准：10 个汉字。量这个比按字号乘更准，中西文混排也不会差太多 */
private const val NOTE_SAMPLE = "测测测测测测测测测测"

private val phoneMeasure = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum")
private val noteMeasure = TextStyle(fontSize = 11.sp)

/** 备注那一行：左边一根竖线，直接画在文字自己身上，高度跟着这一行实际高度走 */
@Composable
private fun NoteLine(text: String, modifier: Modifier = Modifier) {
    val bar = Blue.copy(alpha = 0.35f)
    Text(
        text,
        fontSize = 11.sp,
        color = Sub,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .padding(start = 9.dp)
            .drawBehind {
                val bw = 1.8.dp.toPx()
                // 上下各内缩一点，正好压在这一行汉字的墨迹上：
                // 缩多了线会显得比字短、比字高，看着就像没对齐
                val inset = 1.2.dp.toPx()
                drawRoundRect(
                    color = bar,
                    topLeft = Offset(-9.dp.toPx(), inset),
                    size = Size(bw, (size.height - inset * 2).coerceAtLeast(bw)),
                    cornerRadius = CornerRadius(bw / 2f, bw / 2f)
                )
            }
    )
}
