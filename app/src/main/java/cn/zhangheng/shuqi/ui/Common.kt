package cn.zhangheng.shuqi.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.zhangheng.shuqi.data.BottleFlow
import cn.zhangheng.shuqi.data.BottleFlowType
import cn.zhangheng.shuqi.data.StockLine
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 全进程的数据版本号。
 *
 * 以前每次保存完都靠 App 里 `key(rev, route)` 把整棵界面销毁重建来刷新，
 * 于是每次保存、每次进来都要把所有 SQL 在主线程重跑一遍、把列表和输入框重新搭一遍，
 * 点一下就能感觉出停顿。现在改成：谁改了库就把这个数 +1，
 * 页面把它当查询的 key —— 只重跑查询和受影响的那部分界面，界面本身不销毁。
 */
internal object DataRev {
    var v by mutableIntStateOf(0)
    fun bump() { v++ }
}

/**
 * 把查库挪到 IO 线程：keys 里任何一个变了就重查一次，返回 null 表示「还在路上」。
 *
 * 页面照样子写法：`val d = query(rev, DataRev.v) { Repo.xxx() }`
 * d 为 null 时先画「载入中」，别在主线程里同步查 —— 老客户单子一多，
 * 组合期同步查库就是「点进详情卡一下」的元凶。
 */
@Composable
fun <T : Any> query(vararg keys: Any?, loader: () -> T): T? {
    val st = androidx.compose.runtime.produceState<T?>(null, *keys) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { loader() }
    }
    return st.value
}

/** 输入框配套的键盘：金额走小数点键盘，瓶数走纯数字，电话走拨号键盘 */
val kMoney = KeyboardOptions(keyboardType = KeyboardType.Decimal)
val kInt = KeyboardOptions(keyboardType = KeyboardType.Number)
val kPhone = KeyboardOptions(keyboardType = KeyboardType.Phone)

/**
 * 统一的输入框配色，所有 OutlinedTextField 都传它。
 *
 * 默认的 OutlinedTextField 没聚焦时边框取 colorScheme.outline，那个色是照着分割线调的，
 * 铺在白底弹窗上几乎看不见 —— 看起来就是一行提示文字浮着，不知道哪里能点、能输多长。
 * 这里给：看得清的灰蓝描边 + 一层极浅的底，聚焦时换成蓝边白底、蓝色光标，
 * 顺便把 label / placeholder 的颜色也统一了（Material 默认偏灰，小字号下更糊）。
 */
@Composable
fun fieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = InkDark,
    unfocusedTextColor = InkDark,
    focusedContainerColor = Color.White,
    unfocusedContainerColor = Color(0xFFF7F9FC),
    focusedBorderColor = Blue,
    unfocusedBorderColor = Color(0xFFC7D0DE),
    cursorColor = Blue,
    focusedLabelColor = Blue,
    unfocusedLabelColor = Sub,
    focusedPlaceholderColor = Sub,
    unfocusedPlaceholderColor = Sub
)

fun money(v: Double): String =
    if (v % 1.0 == 0.0) v.toInt().toString() else String.format(Locale.CHINA, "%.2f", v)

fun money2(v: Double): String = String.format(Locale.CHINA, "%,.2f", v)

/** 带符号的金额：负数写成 −¥500.00，别写成 ¥-500.00 那种别扭样子 */
fun moneyNeg(v: Double): String =
    if (v < -0.0005) "−¥${money2(-v)}" else "¥${money2(v)}"

fun moneyPlain(v: Double): String = String.format(Locale.CHINA, "%,.0f", v)

/**
 * 瓶进出那一行文字：「买 4 · ¥720　退 1 · ¥180」这种。
 * 只看数量不为 0 的项；没填钱的项只写数量，免得满屏「¥0」。
 */
private fun flowPart(verb: String, qty: Int, amount: Double): String =
    if (amount > 0.001) "$verb $qty · ¥${money(amount)}" else "$verb $qty"

fun bottleFlowText(f: BottleFlowType): String = buildList {
    if (f.buyQty > 0) add(flowPart("买", f.buyQty, f.buyAmount))
    if (f.backQty > 0) add(flowPart("退", f.backQty, f.backAmount))
    if (f.depositQty > 0) add(flowPart("押", f.depositQty, f.depositAmount))
    if (f.sellQty > 0) add(flowPart("卖", f.sellQty, f.sellAmount))
}.joinToString("　")

/** 同上，不分瓶种时的合计 */
fun bottleFlowText(flow: BottleFlow): String = buildList {
    if (flow.buyQty > 0) add(flowPart("买", flow.buyQty, flow.buyAmount))
    if (flow.backQty > 0) add(flowPart("退", flow.backQty, flow.backAmount))
    if (flow.depositQty > 0) add(flowPart("押", flow.depositQty, flow.depositAmount))
    if (flow.sellQty > 0) add(flowPart("卖", flow.sellQty, flow.sellAmount))
}.joinToString("　")

fun dateTime(ts: Long): String = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(ts))

fun timeOnly(ts: Long): String = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(ts))

/** 记录行上的时间：今天的写「今天 14:59」，往前的一律带日期，免得不知道是哪天 */
fun dayTime(ts: Long): String {
    val cal = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }
    return if (ts >= cal.timeInMillis) "今天 ${timeOnly(ts)}" else dateTime(ts)
}

fun todayLabel(): String = SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date())

/** 今天 0 点的时间戳 */
fun todayStart(): Long = java.util.Calendar.getInstance().apply {
    set(java.util.Calendar.HOUR_OF_DAY, 0)
    set(java.util.Calendar.MINUTE, 0)
    set(java.util.Calendar.SECOND, 0)
    set(java.util.Calendar.MILLISECOND, 0)
}.timeInMillis

/** 列表右上角那种短日期：今天/昨天直接说，往前报月日，跨年才带年份 */
fun dayShort(ts: Long): String {
    if (ts <= 0L) return ""
    fun dayStart(v: Long) = java.util.Calendar.getInstance().apply {
        timeInMillis = v
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    // 两边都归到各自那天的 0 点再相减。只拿「今天 0 点」减订单时刻的话，
    // 昨天下午的单离今天 0 点还不到 24 小时，一除就成了 0 天，会被误判成今天
    val days = Math.round((dayStart(System.currentTimeMillis()) - dayStart(ts)) / 86400000.0).toInt()
    return when {
        days <= 0 -> "今天"
        days == 1 -> "昨天"
        days in 2..6 -> "${days}天前"
        else -> {
            val d = Date(ts)
            val y = SimpleDateFormat("yyyy", Locale.CHINA)
            if (y.format(d) == y.format(Date())) SimpleDateFormat("M月d日", Locale.CHINA).format(d)
            else SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(d)
        }
    }
}

/** 两个时间是不是同一天（本地时区）。开单日和送气日分开记时，用来判断要不要多标一行 */
fun sameDay(a: Long, b: Long): Boolean {
    fun dayStart(v: Long) = java.util.Calendar.getInstance().apply {
        timeInMillis = v
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    return dayStart(a) == dayStart(b)
}

/** 日期检索里显示的「12/20」 */
fun mdText(ts: Long?): String =
    if (ts == null) "未选" else SimpleDateFormat("M月d日", Locale.CHINA).format(Date(ts))

@Composable
fun AppBar(
    title: String,
    subtitle: String? = null,
    back: Boolean = false,
    onBack: (() -> Unit)? = null,
    color: Color = Blue,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    /** 右侧第二个小胶囊，排在 action 左边（首页用来放「来电识别」开关） */
    action2: String? = null,
    onAction2: (() -> Unit)? = null,
    action2On: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(color)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (back) {
            Box(
                Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.16f))
                    .clickable { onBack?.invoke() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "‹",
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.offset(y = (-1).dp)
                )
            }
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = Color.White.copy(alpha = 0.72f), fontSize = 11.5.sp)
            }
        }
        if (action2 != null) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = if (action2On) 0.34f else 0.14f))
                    .clickable { onAction2?.invoke() }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "☎",
                    color = Color.White,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    action2,
                    color = Color.White.copy(alpha = if (action2On) 1f else 0.7f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.width(6.dp))
        }
        if (action != null) {
            Text(
                action,
                color = Color.White,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.18f))
                    .clickable { onAction?.invoke() }
                    .padding(horizontal = 11.dp, vertical = 5.dp)
            )
        }
    }
}

@Composable
fun CardBox(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    /** 卡片内边距。列表里一行一项的卡片传小一点，不然一屏放不下几条 */
    pad: androidx.compose.ui.unit.Dp = 15.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    // 以前只有 1dp 阴影，在浅灰背景上几乎看不出卡片边界；改成细描边 + 更圆的角，
    // 整页看起来才有「一块一块」的层次。阴影只留一丝，防止描边在某些 ROM 上被抠掉。
    Surface(
        color = Color.White,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 0.5.dp,
        border = androidx.compose.foundation.BorderStroke(0.9.dp, CardLine),
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
    ) {
        Column(Modifier.padding(pad), content = content)
    }
}

@Composable
fun SectionTitle(title: String, right: String? = null, onRight: (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 2.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = InkDark)
        if (right != null) {
            Text(
                right,
                fontSize = 11.sp,
                color = Blue,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onRight?.invoke() }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

/**
 * 搜索框右边的清空按钮：有字才出现，点一下把搜索词抹掉。
 * 长按着删字太麻烦，尤其搜了电话、金额这种一长串的。
 */
@Composable
fun ClearTrailing(value: String, onClear: () -> Unit) {
    if (value.isEmpty()) return
    Text(
        "✕",
        fontSize = 11.sp,
        color = Sub,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .padding(end = 8.dp)
            .clip(RoundedCornerShape(50))
            .background(Color(0xFFE9EDF4))
            .clickable { onClear() }
            .padding(horizontal = 7.dp, vertical = 4.dp)
    )
}

/**
 * 一件耗时的活儿干到哪儿了：阶段名 + 已完成 / 总数。
 * 备份导出、导入、局域网收发都用它，数据大时用户至少知道是在动，而不是死了。
 */
data class TaskProgress(
    val phase: String = "",
    val done: Long = 0,
    val total: Long = 0,
    /** 收发的字节数，只有局域网传输才填 */
    val bytes: Long = 0
) {
    val pct: Float get() = if (total <= 0L) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
    val pctText: String get() = if (total <= 0L) "" else "${(pct * 100).toInt()}%"
}

/**
 * 把后台线程的进度回调转成 Compose 状态。
 *
 * 序列化几万条会回调上千次，每次都写 state 会白白掉帧，
 * 这里只在「百分比真的变了」时才更新一次，并且一律 post 到主线程。
 */
fun progressBridge(apply: (TaskProgress) -> Unit): (TaskProgress) -> Unit {
    val main = android.os.Handler(android.os.Looper.getMainLooper())
    var lastPct = -1
    return { p ->
        val pct = (p.pct * 100).toInt()
        if (pct != lastPct) {
            lastPct = pct
            main.post { apply(p) }
        }
    }
}

/** 进度条 + 一行说明：正在打包 · 开单 120/500 · 24% */
@Composable
fun ProgressPanel(p: TaskProgress, tint: Color = Blue) {
    Column(Modifier.fillMaxWidth()) {
        val head = buildString {
            append(p.phase)
            if (p.total > 0L) append("  ${p.done}/${p.total}")
            if (p.pctText.isNotEmpty()) append(" · ${p.pctText}")
            if (p.bytes > 0L) append(" · ${cn.zhangheng.shuqi.data.Backup.humanSize(p.bytes)}")
        }.trim()
        Text(head, fontSize = 11.sp, color = Ink2)
        Spacer(Modifier.height(5.dp))
        LinearProgressIndicator(
            progress = { if (p.total <= 0L) 0.02f else p.pct },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = tint,
            trackColor = Color(0xFFE9EEF6)
        )
    }
}

/**
 * 数量步进器：− / 数字 / ＋。中间的数字可以直接点进去手输，
 * 买 10 瓶不用连点 10 下加号。
 */@Composable
fun Stepper(value: Int, min: Int = 0, max: Int = 999, unit: String = "", onChange: (Int) -> Unit) {
    NumField(value = value, min = min, max = max, unit = unit, onChange = onChange)
}

/**
 * 可手输的数字框：− / 输入框 / ＋。手输和点按都能改，给「收回空瓶」这类
 * 数量用，避免只能一格一格点、或者被上限卡住改不了。
 */
@Composable
fun NumField(
    value: Int,
    min: Int = 0,
    max: Int = 999,
    unit: String = "",
    modifier: Modifier = Modifier,
    onChange: (Int) -> Unit
) {
    Row(
        modifier
            .clip(RoundedCornerShape(9.dp))
            .background(Color(0xFFF7F9FC))
            .height(36.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(width = 30.dp, height = 36.dp)
                .clickable { if (value > min) onChange(value - 1) },
            contentAlignment = Alignment.Center
        ) { Text("−", color = Blue, fontSize = 17.sp) }
        Row(
            Modifier.width(if (unit.isEmpty()) 44.dp else 56.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .height(36.dp),
                contentAlignment = Alignment.Center
            ) {
                // 值为 0 时输入框是空的，垫一个浅色 0 当占位，点一下就能输
                if (value == 0) {
                    Text("0", fontSize = 14.sp, color = Sub.copy(alpha = 0.6f), fontWeight = FontWeight.Bold)
                }
                BasicTextField(
                    value = if (value == 0) "" else "$value",
                    onValueChange = { s ->
                        val digits = s.filter { it.isDigit() }.take(3)
                        if (digits.isEmpty()) {
                            onChange(min.coerceAtLeast(0))
                        } else {
                            val n = digits.toIntOrNull() ?: 0
                            onChange(n.coerceIn(min, max))
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = TextStyle(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark,
                        textAlign = TextAlign.Center
                    ),
                    cursorBrush = SolidColor(Blue),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (unit.isNotEmpty()) {
                Text(
                    unit,
                    fontSize = 10.5.sp,
                    color = Sub,
                    modifier = Modifier.padding(end = 7.dp)
                )
            }
        }
        Box(
            Modifier
                .size(width = 30.dp, height = 36.dp)
                .clickable { if (value < max) onChange(value + 1) },
            contentAlignment = Alignment.Center
        ) { Text("＋", color = Blue, fontSize = 15.sp) }
    }
}

@Composable
fun Tag(text: String, color: Color = Ink2, bg: Color = Color(0xFFF1F3F7)) {
    Text(
        text,
        fontSize = 10.5.sp,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

/** 报表顶部的标签页：选中蓝底白字，后面可带当天条数 */
@Composable
fun ReportTab(
    label: String,
    badge: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .clip(shape)
            // 分段控件：选中的实心蓝，没选中的白底加一圈描边。
            // 原来未选中是浅灰 #F3F5F9，在白色底上看着像禁用。
            .background(if (selected) Blue else Color.White)
            .then(if (selected) Modifier else Modifier.border(0.9.dp, Color(0xFFD8DEE9), shape))
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = if (selected) Color.White else Ink2
            )
            if (badge.isNotEmpty() && badge != "0") {
                Spacer(Modifier.width(3.dp))
                Text(
                    badge,
                    fontSize = 9.5.sp,
                    color = if (selected) Color.White.copy(alpha = 0.9f) else Sub
                )
            }
        }
    }
}

/** 分类检索用的筛选项：选中蓝底白字，count >= 0 时后面带条数 */
@Composable
fun FilterChip(
    label: String,
    count: Int = -1,
    selected: Boolean,
    onClick: () -> Unit
) {
    Text(
        if (count >= 0) "$label $count" else label,
        fontSize = 11.5.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        color = if (selected) Color.White else Ink2,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) Blue else Color(0xFFF1F3F7))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}

@Composable
fun KV(key: String, value: String, valueColor: Color = InkDark) {
    Column {
        Text(key, fontSize = 11.sp, color = Sub)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = valueColor)
    }
}

@Composable
fun Divider() {    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(LineColor)
    )
}

/**
 * 像 QQ 聊天一样左滑露出红色「删除」，再点一下才真的删。
 * 内容自己带白底，否则会透出后面的红色。
 */
@Composable
fun SwipeDelete(
    modifier: Modifier = Modifier,
    actionText: String = "删除",
    onDelete: () -> Unit,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val actionPx = with(density) { 76.dp.toPx() }
    val off = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    Box(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(16.dp))
                // 红底别静止铺着：它和上层卡片的圆角、描边差着半个像素，
                // 平时就从四边透出一圈红，看着像给这一行套了个红框。
                // 跟着滑动距离渐显，松开手弹回去就消失。
                .background(Danger.copy(alpha = (-off.value / actionPx).coerceIn(0f, 1f))),
            contentAlignment = Alignment.CenterEnd
        ) {
            Box(
                Modifier
                    .width(76.dp)
                    .fillMaxHeight()
                    .clickable {
                        scope.launch { off.animateTo(0f) }
                        onDelete()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    actionText,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Box(
            Modifier
                .offset { IntOffset(off.value.roundToInt(), 0) }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            scope.launch {
                                off.animateTo(if (off.value < -actionPx / 2) -actionPx else 0f)
                            }
                        },
                        onDragCancel = { scope.launch { off.animateTo(0f) } }
                    ) { change, dragAmount ->
                        change.consume()
                        scope.launch {
                            off.snapTo((off.value + dragAmount).coerceIn(-actionPx, 0f))
                        }
                    }
                }
        ) { content() }
    }
}

/**
 * 库存详情弹窗：点工作台 / 报表里的瓶数小字弹出来，按瓶种看清满瓶、空瓶、欠瓶各多少。
 */
@Composable
fun StockDetailDialog(lines: List<StockLine>, onDismiss: () -> Unit) {
    val full = lines.sumOf { it.full }
    val empty = lines.sumOf { it.empty }
    val atCust = lines.sumOf { it.atCustomer }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("库存详情", fontSize = 16.sp) },
        text = {
            Column {
                Text(
                    "满瓶 $full 只　空瓶 $empty 只　欠瓶 $atCust 只",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = InkDark
                )
                Spacer(Modifier.height(8.dp))
                Divider()
                lines.forEach { l ->
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                l.type.name,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = InkDark
                            )
                            Text(
                                "满 ${l.full} 只　空 ${l.empty} 只" +
                                    if (l.atCustomer > 0) "　欠瓶 ${l.atCustomer} 只" else "",
                                fontSize = 11.sp,
                                color = Sub
                            )
                        }
                        Text(
                            "共 ${l.full + l.empty + l.atCustomer} 只",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Blue
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "满瓶在自己手里、空瓶待充，欠瓶是客户手上还没还的。数字实时，跟着开单、充气、退瓶一起变。",
                    fontSize = 10.5.sp,
                    color = Sub,
                    lineHeight = 16.sp
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } }
    )
}

@Composable
/**
 * 点页面空白处自动收键盘。
 * 挂在根容器上（派发在 Main pass，子节点先处理）：
 * 输入框、按钮、开关、滑动删除这些都自己消费了触摸，事件传不到这里，
 * 所以不会抢它们的点击；只有点到没人管的空白才顺手把键盘收掉。
 */
fun Modifier.hideKeyboardOnBlankTap(): Modifier = composed {
    val fm = LocalFocusManager.current
    val kb = LocalSoftwareKeyboardController.current
    pointerInput(Unit) {
        detectTapGestures(onTap = {
            fm.clearFocus()
            kb?.hide()
        })
    }
}

@Composable
fun Hint(text: String, color: Color = Warn, bg: Color = WarnSoft) {
    Text(
        text,
        fontSize = 11.5.sp,
        color = color,
        lineHeight = 17.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 9.dp)
    )
}

/**
 * 键盘弹起来了没有。
 * 浮动按钮（回顶部之类）压在底部，键盘一弹就被顶上来盖住搜索框右边的清空按钮，那时候要收起来。
 */
@Composable
private fun imeOpened(): Boolean = WindowInsets.ime.getBottom(LocalDensity.current) > 0

/**
 * 页面滑长了，右下角浮出一个「回顶部」。
 * 放在 Box 里用，自己给 modifier 里的 align(BottomEnd)：
 *   Box { 内容 ; BackToTopButton(sc, Modifier.align(Alignment.BottomEnd)) }
 */
@Composable
fun BackToTopButton(scroll: ScrollState, modifier: Modifier = Modifier, threshold: Int = 600) {
    // scope 必须在条件判断之前拿：一旦滑过阈值就提前 return，按钮离开组合，
    // scope 会被取消，正在跑的回顶动画就停在半路（到不了第一条）。
    val scope = rememberCoroutineScope()
    var going by remember { mutableStateOf(false) }
    if (!going && (scroll.value <= threshold || imeOpened())) return
    Row(
        modifier
            // 半透明毛玻璃底：压在列表上时底下的行、金额还能透出来；
            // 字用蓝色而不是白字，透出来的深色内容才不至于和按钮字互相对冲
            .shadow(4.dp, RoundedCornerShape(22.dp), clip = false)
            .clip(RoundedCornerShape(22.dp))
            .background(Color.White.copy(alpha = 0.72f))
            .border(1.dp, Blue.copy(alpha = 0.32f), RoundedCornerShape(22.dp))
            .clickable {
                if (going) return@clickable
                going = true
                scope.launch {
                    try {
                        scroll.animateScrollTo(0)
                        if (scroll.value != 0) scroll.scrollTo(0)
                    } finally {
                        going = false
                    }
                }
            }
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("↑", color = Blue, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(4.dp))
        Text("顶部", color = Blue, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
    }
}

/** 客户列表用的是 LazyColumn，按「滑过第几行」判断，别拿像素比 */
@Composable
fun BackToTopButton(scroll: LazyListState, modifier: Modifier = Modifier, threshold: Int = 3) {
    val scope = rememberCoroutineScope()
    var going by remember { mutableStateOf(false) }
    if (!going && (scroll.firstVisibleItemIndex <= threshold || imeOpened())) return
    Row(
        modifier
            // 同上：半透明毛玻璃 + 蓝字，压在列表上别把行内容挡死
            .shadow(4.dp, RoundedCornerShape(22.dp), clip = false)
            .clip(RoundedCornerShape(22.dp))
            .background(Color.White.copy(alpha = 0.72f))
            .border(1.dp, Blue.copy(alpha = 0.32f), RoundedCornerShape(22.dp))
            .clickable {
                if (going) return@clickable
                going = true
                scope.launch {
                    try {
                        scroll.animateScrollToItem(0)
                        if (scroll.firstVisibleItemIndex != 0) scroll.scrollToItem(0)
                    } finally {
                        going = false
                    }
                }
            }
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("↑", color = Blue, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(4.dp))
        Text("顶部", color = Blue, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
    }
}

/** 「还有 N 条更早的」：长记录分批渲染，点一下再放开 40 条，别让首帧一次组合几百行 */
@Composable
fun MoreRow(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .clickable { onClick() }
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 12.sp, color = Blue, fontWeight = FontWeight.Medium)
    }
}