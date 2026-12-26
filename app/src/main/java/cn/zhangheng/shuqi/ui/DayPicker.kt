package cn.zhangheng.shuqi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Calendar


/** 某一天的 00:00（本地时区），报表按日期检索都用它做边界 */
fun dayStart(ts: Long): Long = Calendar.getInstance().apply {
    timeInMillis = ts
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

/** 选一天：给报表做日期检索用，返回当天 00:00 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayPickDialog(
    title: String,
    init: Long?,
    onPick: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = init ?: System.currentTimeMillis()
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val ms = state.selectedDateMillis
                if (ms != null) onPick(dayStart(ms)) else onDismiss()
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    ) {
        DatePicker(
            state = state,
            title = {
                Text(
                    title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp)
                )
            }
        )
    }
}

/** 某个时间戳落在哪一年 */
private fun yearOf(ts: Long): Int =
    Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.YEAR)

private fun ymdText(ts: Long): String =
    java.text.SimpleDateFormat("yyyy年M月d日", java.util.Locale.CHINA).format(java.util.Date(ts))

/** 只要有一头不在今年（跨年查老账、或者选到明年），整段都带年份，免得看着像今年的 */
private fun needYear(from: Long?, to: Long?): Boolean {
    val cy = Calendar.getInstance().get(Calendar.YEAR)
    return (from != null && yearOf(from) != cy) || (to != null && yearOf(to) != cy)
}

/** 单个日期的文字：不在今年就带上年份，免得补记账看不出是哪一年 */
fun dateText(ts: Long?): String =
    if (ts == null) "未选" else if (needYear(ts, null)) ymdText(ts) else mdText(ts)

/** 日期筛选 chip 上的文字：同一天就写一个日子，不然写成「12月20日 ~ 12月23日」；不在今年的带年份 */
fun rangeText(from: Long?, to: Long?): String {
    val withYear = needYear(from, to)
    fun f(ts: Long) = if (withYear) ymdText(ts) else mdText(ts)
    return when {
        from == null && to == null -> "选日期"
        from == null -> "~ ${f(to!!)}"
        to == null -> "${f(from)} ~"
        from == to -> f(from)
        else -> "${f(from)} ~ ${f(to)}"
    }
}

/** 当月 1 号 00:00 */
private fun monthStart(ts: Long): Long = Calendar.getInstance().apply {
    timeInMillis = ts
    set(Calendar.DAY_OF_MONTH, 1)
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun shiftMonth(ts: Long, n: Int): Long = Calendar.getInstance().apply {
    timeInMillis = ts
    add(Calendar.MONTH, n)
}.timeInMillis

/** 换到同一个月、另一年（1 号不会踩到月末，安全） */
private fun shiftYear(ts: Long, y: Int): Long = Calendar.getInstance().apply {
    timeInMillis = ts
    set(Calendar.YEAR, y)
}.timeInMillis

/**
 * 一次选完：点一天就是那一天，点两天就是一段。
 *
 * 以前要比照「开始」「结束」各开一次日历，选一段得来回两趟；
 * 现在一个弹窗里既支持单日也支持区间，点第三下重新开始新的一段。
 */
@Composable
fun DayRangePickDialog(
    title: String,
    initFrom: Long?,
    initTo: Long?,
    onPick: (Long, Long) -> Unit,
    onDismiss: () -> Unit
) {
    var from by remember { mutableStateOf(initFrom?.let { dayStart(it) }) }
    var to by remember {
        mutableStateOf(if (initTo != null && initFrom != null && initTo > initFrom) dayStart(initTo) else null)
    }
    var month by remember { mutableStateOf(monthStart(initFrom ?: System.currentTimeMillis())) }
    // 本次点了几下：第 1 下是起点、第 2 下是终点、第 3 下重新开一段。
    // 不能靠 from/to 判断，因为进来时可能已经带着上次选的日期，
    // 那样第一下会被当成"终点"，点两个日期反而选不出范围
    var taps by remember { mutableStateOf(0) }
    val today = remember { dayStart(System.currentTimeMillis()) }
    // 点「2026年12月」进年份面板：一次翻 12 年，不用一个月一个月点
    var yearMode by remember { mutableStateOf(false) }
    var yearPage by remember {
        val y = Calendar.getInstance().apply { timeInMillis = month }.get(Calendar.YEAR)
        mutableStateOf(y - y % 12)
    }

    val cal = remember(month) {
        Calendar.getInstance().apply { timeInMillis = month }
    }
    val curYear = cal.get(Calendar.YEAR)
    val offset = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7   // 周一排第一
    val days = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val cells = (0 until 42).map { i ->
        val d = i - offset + 1
        if (d in 1..days) month + (d - 1) * 86400000L else null
    }
    val monthText = java.text.SimpleDateFormat("yyyy年M月", java.util.Locale.CHINA)
        .format(java.util.Date(month))

    val withYear = needYear(from, to)
    fun f(ts: Long) = if (withYear) ymdText(ts) else mdText(ts)
    val hFrom = from
    val hTo = to
    val headText = when {
        hFrom == null -> "点一天选单日，点两天选一段"
        hTo == null -> "${f(hFrom)}（再点一天就是一段）"
        hTo == hFrom -> "${f(hFrom)}　单日"
        else -> "${f(hFrom)} ~ ${f(hTo)}　共 ${Math.round((hTo - hFrom) / 86400000.0).toInt() + 1} 天"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color.White,
            modifier = Modifier
                .padding(horizontal = 18.dp)
                .fillMaxWidth()
                .widthIn(max = 420.dp)
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkDark)
                Spacer(Modifier.height(4.dp))
                Text(headText, fontSize = 12.sp, color = if (from == null) Sub else Blue)

                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NavBtn("‹") {
                        if (yearMode) yearPage -= 12 else month = shiftMonth(month, -1)
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                yearPage = curYear - curYear % 12
                                yearMode = !yearMode
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (yearMode) "$yearPage - ${yearPage + 11}" else monthText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = InkDark,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.width(3.dp))
                            Text("▾", fontSize = 10.sp, color = Sub)
                        }
                    }
                    NavBtn("›") {
                        if (yearMode) yearPage += 12 else month = shiftMonth(month, 1)
                    }
                }

                Spacer(Modifier.height(6.dp))
                // 日历和年份面板占同样高度，切来切去弹窗不会跳
                Box(Modifier.fillMaxWidth().height(258.dp)) {
                    if (yearMode) {
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(4.dp))
                            for (row in 0 until 4) {
                                Row(Modifier.fillMaxWidth().height(50.dp)) {
                                    for (col in 0 until 3) {
                                        val y = yearPage + row * 3 + col
                                        Box(
                                            Modifier.weight(1f).fillMaxHeight().clickable {
                                                month = shiftYear(month, y)
                                                yearMode = false
                                            },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                Modifier
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(if (y == curYear) Blue else Color.Transparent)
                                                    .padding(horizontal = 18.dp, vertical = 6.dp)
                                            ) {
                                                Text(
                                                    "$y",
                                                    fontSize = 13.sp,
                                                    fontWeight = if (y == curYear) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (y == curYear) Color.White else InkDark
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth()) {
                                listOf("一", "二", "三", "四", "五", "六", "日").forEach {
                                    Text(
                                        it,
                                        fontSize = 11.sp,
                                        color = Sub,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            for (row in 0 until 6) {
                                Row(Modifier.fillMaxWidth()) {
                                    for (col in 0 until 7) {
                                        val d = cells[row * 7 + col]
                                        Box(
                                            Modifier.weight(1f).height(40.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (d != null) {
                                                DayCell(
                                                    day = d,
                                                    isFrom = d == from,
                                                    isTo = d == to,
                                                    inRange = from != null && to != null && d > from!! && d < to!!,
                                                    isToday = d == today
                                                ) {
                                                    when (taps) {
                                                        0 -> {
                                                            from = d
                                                            to = null
                                                            taps = 1
                                                        }
                                                        1 -> {
                                                            val s = from
                                                            when {
                                                                s == null || d == s -> to = d
                                                                d < s -> {
                                                                    to = s
                                                                    from = d
                                                                }
                                                                else -> to = d
                                                            }
                                                            taps = 2
                                                        }
                                                        // 已经选完一段，再点就是从新的一段开始
                                                        else -> {
                                                            from = d
                                                            to = null
                                                            taps = 1
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = {
                        from = null
                        to = null
                        taps = 0
                        yearMode = false
                        month = monthStart(System.currentTimeMillis())
                    }) { Text("重选", fontSize = 13.sp, color = Sub) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("取消", fontSize = 13.sp, color = Ink2) }
                    TextButton(onClick = {
                        val s = from
                        if (s != null) onPick(s, to ?: s) else onDismiss()
                    }) { Text("确定", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Blue) }
                }
            }
        }
    }
}

@Composable
private fun NavBtn(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(BgColor)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 16.sp, color = Ink2)
    }
}

@Composable
private fun DayCell(
    day: Long,
    isFrom: Boolean,
    isTo: Boolean,
    inRange: Boolean,
    isToday: Boolean,
    onClick: () -> Unit
) {
    val dayNum = remember(day) {
        java.text.SimpleDateFormat("d", java.util.Locale.CHINA).format(java.util.Date(day))
    }
    Box(
        Modifier
            .fillMaxSize()
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(
                    when {
                        isFrom || isTo -> Blue
                        inRange -> BlueSoft
                        else -> Color.Transparent
                    }
                )
                .then(
                    if (isToday && !(isFrom || isTo)) {
                        Modifier.border(1.dp, Blue.copy(alpha = 0.45f), CircleShape)
                    } else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                dayNum,
                fontSize = 12.5.sp,
                fontWeight = if (isFrom || isTo) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    isFrom || isTo -> Color.White
                    inRange -> Blue
                    isToday -> Blue
                    else -> InkDark
                }
            )
        }
    }
}

