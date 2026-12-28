package cn.zhangheng.shuqi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.zhangheng.shuqi.data.BillRow
import cn.zhangheng.shuqi.data.CustRank
import cn.zhangheng.shuqi.data.DayReport
import cn.zhangheng.shuqi.data.FillRow
import cn.zhangheng.shuqi.data.Repo
import cn.zhangheng.shuqi.data.StockAdj
import cn.zhangheng.shuqi.data.StockLine
import cn.zhangheng.shuqi.data.TrendPoint
import cn.zhangheng.shuqi.data.TypeStockDays

// ---------------- 日报 ----------------

/**
 * 报表页的选中标签和筛选条件放在外面，
 * 这样点进客户详情再退回来，还停在刚才那一页，不会跳回概览。
 */
class ReportUi {
    val tab = mutableStateOf("概览")
    val billFilter = mutableStateOf("全部")
    val dateFilter = mutableStateOf("全部时间")
    val dayFrom = mutableStateOf<Long?>(null)
    val dayTo = mutableStateOf<Long?>(null)
    /** 用气排行看多久：30 / 90 / 0（全部） */
    val rankDays = mutableStateOf(30)
    /** 库存标签里的小标签：每日结存 / 库存变更 */
    val stockTab = mutableStateOf("每日结存")
    /** 充气标签里的小标签：全部 / 未付清 / 已付清 */
    val fillFilter = mutableStateOf("全部")

    /** 每个标签各自记着自己的滚动位置，切走再回来不会跳回顶部 */
    private val scrolls = mutableMapOf<String, ScrollState>()
    fun scrollOf(tab: String): ScrollState = scrolls.getOrPut(tab) { ScrollState(0) }
}

/** 进程被系统回收后重建，报表还停在原来那个标签、那套筛选条件 */
val ReportUiSaver: Saver<ReportUi, Any> = Saver(
    save = {
        arrayListOf<Any>(
            it.tab.value,
            it.billFilter.value,
            it.dateFilter.value,
            it.dayFrom.value ?: -1L,
            it.dayTo.value ?: -1L,
            it.rankDays.value,
            it.stockTab.value,
            it.fillFilter.value
        )
    },
    restore = { v ->
        @Suppress("UNCHECKED_CAST")
        val a = v as List<Any>
        ReportUi().apply {
            tab.value = a[0] as String
            billFilter.value = a[1] as String
            dateFilter.value = a[2] as String
            dayFrom.value = (a[3] as Long).takeIf { d -> d > 0 }
            dayTo.value = (a[4] as Long).takeIf { d -> d > 0 }
            rankDays.value = a[5] as Int
            stockTab.value = a[6] as String
            fillFilter.value = a.getOrNull(7) as? String ?: "全部"
        }
    }
)

/** 报表页一次要的 7 份数据，装一个包里整批在 IO 线程取，主线程只管画 */
private data class ReportBase(
    val trend: List<TrendPoint>,
    val bills: List<BillRow>,
    val rep: DayReport,
    val fills: List<FillRow>,
    val adjusts: List<StockAdj>,
    val stock: List<StockLine>,
    val rank: List<CustRank>
)

private fun loadReportBase(from: Long, to: Long, rankDays: Int) = ReportBase(
    trend = Repo.trend(7),
    bills = Repo.bills(null, 300),
    rep = Repo.report(from, to),
    fills = Repo.fills(300),
    adjusts = Repo.stockAdjusts(300),
    stock = Repo.stock(),
    rank = Repo.rank(rankDays)
)

/** 把某天各瓶种的结存拼成一行：「5kg 满12 空8 欠0　15kg 满17 空11 欠0」 */
private fun typeStockLine(list: List<TypeStockDays>, day: Long): String = buildString {
    list.forEach { t ->
        val s = t.on(day) ?: return@forEach
        if (isNotEmpty()) append("　")
        append(t.type.name)
            .append(" 满").append(s.full)
            .append(" 空").append(s.empty)
            .append(" 欠").append(s.atCustomer)
    }
}

@Composable
fun ReportScreen(
    onNav: (Route) -> Unit,
    onBack: (() -> Unit)? = null,
    ui: ReportUi = remember { ReportUi() }
) {
    var rev by remember { mutableStateOf(0) }
    var billFilter by ui.billFilter
    var dateFilter by ui.dateFilter
    var dayFrom by ui.dayFrom
    var dayTo by ui.dayTo
    var rangePick by remember { mutableStateOf(false) }
    var delBill by remember { mutableStateOf<Long?>(null) }
    var tab by ui.tab
    var rankDays by ui.rankDays
    var stockTab by ui.stockTab
    var fillFilter by ui.fillFilter
    var dayDetail by remember { mutableStateOf<TrendPoint?>(null) }
    var stockDetail by remember { mutableStateOf(false) }

    val todayStart = remember {
        java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    // 先按日期筛一遍，再在结果里分「全部 / 未结清 / 已结清」
    val dateStart = when (dateFilter) {
        "今日" -> todayStart
        "昨天" -> todayStart - 86400000L
        "近7天" -> todayStart - 6 * 86400000L
        "本月" -> java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.DAY_OF_MONTH, 1)
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        "自定义" -> dayFrom ?: 0L
        else -> 0L
    }
    val dateEnd = when (dateFilter) {
        "今日" -> todayStart + 86400000L
        "昨天" -> todayStart
        "自定义" -> if (dayTo != null) dayTo!! + 86400000L else Long.MAX_VALUE
        else -> Long.MAX_VALUE
    }

    // 报表这一页有 7 条查询，以前全在组合期同步跑；现在整包扔到 IO 线程，
    // 日期区间或排行天数变了才重查
    val base = query(rev, DataRev.v, dateStart, dateEnd, rankDays) {
        loadReportBase(dateStart, dateEnd, rankDays)
    }
    if (base == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("载入中…", fontSize = 12.sp, color = Sub)
        }
        return
    }
    val trend = base.trend
    val bills = base.bills
    val rep = base.rep
    val cToday = bills.count { it.ts >= todayStart }
    val fillsAll = base.fills
    val todayFillList = fillsAll.filter { it.ts >= todayStart }
    val adjAll = base.adjusts
    val todayAdj = adjAll.filter { it.ts >= todayStart }
    val stockNow = base.stock
    val rankList = base.rank

    val dateList = bills.filter { it.ts >= dateStart && it.ts < dateEnd }
    val fillList = fillsAll.filter { it.ts >= dateStart && it.ts < dateEnd }
    val adjList = adjAll.filter { it.ts >= dateStart && it.ts < dateEnd }
    val shown = when (billFilter) {
        // 预售单（钱收了、气没送）还没走完流程，跟详情页一样归在「未结清」这一档
        "未结清" -> dateList.filter { !it.allSettled || !it.delivered }
        "已结清" -> dateList.filter { it.allSettled && it.delivered }
        else -> dateList
    }
    val shownSum = shown.sumOf { it.total }
    val shownOpen = shown.filter { !it.settled }.sumOf { it.remain }
    val shownDueQty = shown.sumOf { it.dueQty }

    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = "报表",
            subtitle = "范围：$dateFilter　${todayLabel()}",
            // 报表是底部标签页，返回箭头点了也没反应，去掉
            action = "结存",
            onAction = { onNav(Route.Stock) }
        )
        // 分标签页展示，报表再长也不用一路往下滑
        Row(
            Modifier
                .fillMaxWidth()
                // 浅灰底把白底未选中项衬出来，不然白底白页看不出是控件
                .background(Color(0xFFF6F8FB))
                .padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ReportTab("概览", "", tab == "概览", Modifier.weight(1f)) { tab = "概览" }
            ReportTab("开单", "$cToday", tab == "开单", Modifier.weight(1f)) { tab = "开单" }
            ReportTab("充气", "${todayFillList.size}", tab == "充气", Modifier.weight(1f)) { tab = "充气" }
            ReportTab("库存", "${todayAdj.size}", tab == "库存", Modifier.weight(1f)) { tab = "库存" }
            ReportTab("排行", "", tab == "排行", Modifier.weight(1f)) { tab = "排行" }
        }
        // 每个标签自己的滚动位置，存在 ReportUi 里，跳走再回来还停在原处
        val sc = ui.scrollOf(tab)
        Box(Modifier.weight(1f)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(sc)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 近 7 天卖气图固定在筛选条件上面，自己就是「最近 7 天」，不跟日期检索走
            if (tab == "概览") {
                val weekIds = remember(rev, DataRev.v, todayStart) {
                    bills.filter { it.ts >= todayStart - 6 * 86400000L }.map { it.id }
                }
                val weekMix = remember(weekIds) { Repo.billQtyMix(weekIds) }
                TrendCard(trend, mix = weekMix, onDayClick = { dayDetail = it })
            }

            // 开单 / 充气 / 库存 / 概览共用一套日期筛选，切页面时不用重新选
            if (tab != "排行") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    val dates = listOf("全部时间", "今日", "昨天", "近7天", "本月", "自定义")
                    dates.forEach { d ->
                        FilterChip(d, -1, dateFilter == d) {
                            if (d == "自定义") {
                                // 点一下就开日历，单日或区间在同一个弹窗里点完
                                if (dayFrom == null) dayFrom = todayStart
                                if (dayTo == null) dayTo = todayStart
                                dateFilter = "自定义"
                                rangePick = true
                            } else {
                                dateFilter = d
                            }
                        }
                    }
                }
                if (dateFilter == "自定义") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(rangeText(dayFrom, dayTo), -1, false) { rangePick = true }
                        FilterChip("清空", -1, false) {
                            dayFrom = null
                            dayTo = null
                            dateFilter = "全部时间"
                        }
                    }
                }
            }

            if (tab == "概览") {
            CardBox {
                SectionTitle("卖气 · $dateFilter")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("开单", "${rep.billCount} 单")
                    KV("瓶数", "${rep.soldQty} 只")
                    KV("金额", "¥${money2(rep.saleTotal)}", Blue)
                    KV("挂账未结", "¥${money2(rep.debtTotal)}", if (rep.debtTotal > 0.001) Warn else InkDark)
                }
                if (rep.soldMix.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text("卖出 ${rep.soldQty} 只：${rep.soldMix}", fontSize = 10.5.sp, color = Sub)
                }
                Spacer(Modifier.height(10.dp))
                Divider()
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("现金", "¥${money2(rep.cash + rep.repayCash)}")
                    KV("微信", "¥${money2(rep.wechat + rep.repayWechat)}")
                    KV("支付宝", "¥${money2(rep.alipay + rep.repayAlipay)}")
                    KV(
                        "实收",
                        "¥${money2(rep.cash + rep.wechat + rep.alipay + rep.repayTotal)}",
                        Ok
                    )
                }
                if (rep.repayTotal > 0.001) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "其中收回欠款 ¥${money2(rep.repayTotal)}（现金 ¥${money2(rep.repayCash)}　" +
                            "微信 ¥${money2(rep.repayWechat)}　支付宝 ¥${money2(rep.repayAlipay)}）",
                        fontSize = 10.5.sp,
                        color = Sub
                    )
                }
            }

            CardBox {
                SectionTitle("充气 · $dateFilter")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("充气费", "¥${money2(rep.fillAmount)}", Violet)
                    KV("已付气站", "¥${money2(rep.fillPaid)}", Ok)
                    KV("欠气站", "¥${money2(rep.fillCredit)}", if (rep.fillCredit > 0) Warn else InkDark)
                }
                if (rep.fillInQty > 0 || rep.fillOutQty > 0) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        "拉回满瓶 ${rep.fillInQty} 只　拉走空瓶 ${rep.fillOutQty} 只　" +
                            "共 ${rep.fillInQty + rep.fillOutQty} 只",
                        fontSize = 10.5.sp,
                        color = Sub
                    )
                }
                Spacer(Modifier.height(10.dp))
                Divider()
                Spacer(Modifier.height(8.dp))
                Text("当前库存（实时，不受上面的日期影响）", fontSize = 9.5.sp, color = Sub)
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("现存满瓶", "${rep.fullLeft}", Blue)
                    KV("现存空瓶", "${rep.emptyLeft}")
                    KV("客户欠瓶", "${rep.atCustomer}", Violet)
                }
                if (stockNow.isNotEmpty()) {
                    Spacer(Modifier.height(5.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { stockDetail = true }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            stockNow.joinToString("　") {
                                "${it.type.name} 满 ${it.full} · 空 ${it.empty}" +
                                    if (it.atCustomer > 0) " · 欠瓶 ${it.atCustomer}" else ""
                            },
                            fontSize = 10.sp,
                            color = Sub,
                            lineHeight = 15.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Text("详情 ›", fontSize = 10.sp, color = Blue)
                    }
                    if (stockDetail) {
                        StockDetailDialog(stockNow) { stockDetail = false }
                    }
                }
            }
            }

            if (tab == "充气") {
            // 充气记录：先按上面的日期筛，再分「全部 / 未付清 / 已付清」
            val fillShown = when (fillFilter) {
                "未付清" -> fillList.filter { it.credit > 0.001 }
                "已付清" -> fillList.filter { it.credit <= 0.001 }
                else -> fillList
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                FilterChip("全部", fillList.size, fillFilter == "全部") { fillFilter = "全部" }
                FilterChip(
                    "未付清",
                    fillList.count { it.credit > 0.001 },
                    fillFilter == "未付清"
                ) { fillFilter = "未付清" }
                FilterChip(
                    "已付清",
                    fillList.count { it.credit <= 0.001 },
                    fillFilter == "已付清"
                ) { fillFilter = "已付清" }
            }
            SectionTitle("充气记录 · $dateFilter", "共 ${fillShown.size} 条")
            if (fillShown.isNotEmpty()) {
                Text(
                    "合计 ¥${money2(fillShown.sumOf { it.amount })}　" +
                        "已付 ¥${money2(fillShown.sumOf { it.paid })}　" +
                        "欠气站 ¥${money2(fillShown.sumOf { it.credit })}",
                    fontSize = 11.sp,
                    color = Sub
                )
            }
            if (fillShown.isEmpty()) {
                Hint(
                    if (fillFilter == "全部") "这段时间没有充气记录。" else "这段时间没有${fillFilter}的记录。",
                    Ink2,
                    Color(0xFFF1F3F7)
                )
            }
            fillShown.forEach { f ->
                CardBox(onClick = { onNav(Route.Fill) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (f.station.isBlank()) "气站未记名" else f.station,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                dayTime(f.ts) + if (f.items.isNotBlank()) "　${f.items}" else "",
                                fontSize = 10.5.sp,
                                color = Sub
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("¥${money2(f.amount)}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Violet)
                            Text(
                                if (f.credit > 0.001) "欠 ¥${money2(f.credit)}" else "已付清",
                                fontSize = 10.5.sp,
                                color = if (f.credit > 0.001) Warn else Ok
                            )
                        }
                    }
                }
            }
            }

            if (tab == "库存") {
            // 瓶种多于一种时才算每种瓶各有多少；单瓶种时合计本身就是那个数，不用重复
            val byType = if (stockNow.size > 1) {
                query(rev, DataRev.v) { Repo.dailyStockByType() } ?: emptyList()
            } else {
                emptyList()
            }
            CardBox {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("满瓶合计", "${stockNow.sumOf { it.full }}", Blue)
                    KV("空瓶待充", "${stockNow.sumOf { it.empty }}", Ink2)
                    KV("客户欠瓶", "${stockNow.sumOf { it.atCustomer }}", Violet)
                }
                // 合计下面按瓶种拆开，一眼看出哪种瓶占了多数
                if (stockNow.size > 1) {
                    Spacer(Modifier.height(8.dp))
                    Divider()
                    Spacer(Modifier.height(2.dp))
                    stockNow.forEach { s ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(s.type.name, fontSize = 11.sp, color = Sub, modifier = Modifier.weight(1f))
                            Text("满 ${s.full}", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Blue)
                            Spacer(Modifier.width(10.dp))
                            Text("空 ${s.empty}", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Ink2)
                            Spacer(Modifier.width(10.dp))
                            Text("欠 ${s.atCustomer}", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Violet)
                        }
                    }
                }
            }
            // 每天收工时的瓶数：今天实时，往前按当天的进出倒推，一直推到有记录的第一天
            val stockDaysAll = remember(rev, DataRev.v) { Repo.dailyStock() }
            val dayRows = stockDaysAll.indices.filter { i ->
                val d = stockDaysAll[i].dayStart
                d >= dateStart && d < dateEnd
            }
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                FilterChip("每日结存", dayRows.size, stockTab == "每日结存") { stockTab = "每日结存" }
                FilterChip("库存变更", adjList.size, stockTab == "库存变更") { stockTab = "库存变更" }
            }

            if (stockTab == "每日结存") {
            SectionTitle("每日结存 · $dateFilter", "共 ${dayRows.size} 天")
            Text(
                "从有记录的第一天（期初）一直列到今天。今天这行是实时数；往前的每天，" +
                    "是按当天的开单、充气、退瓶、新增报废倒推出来的。",
                fontSize = 10.5.sp,
                color = Sub,
                lineHeight = 15.sp
            )
            if (dayRows.isEmpty()) {
                Hint("这段时间没有结存记录。", Ink2, Color(0xFFF1F3F7))
            }
            dayRows.forEach { i ->
                val d = stockDaysAll[i]
                val prev = stockDaysAll.getOrNull(i + 1)
                val dFull = if (prev != null) d.full - prev.full else 0
                val dEmpty = if (prev != null) d.empty - prev.empty else 0
                val dAt = if (prev != null) d.atCustomer - prev.atCustomer else 0
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                (if (d.dayStart == todayStart) "今天 " else "") + mdText(d.dayStart),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val chg = buildString {
                                fun add(label: String, v: Int) {
                                    if (v == 0) return
                                    if (isNotEmpty()) append("　")
                                    append(label).append(if (v > 0) " +$v" else " $v")
                                }
                                add("满", dFull)
                                add("空", dEmpty)
                                add("欠瓶", dAt)
                            }
                            Text(
                                when {
                                    prev == null -> "有记录的第一天（期初）"
                                    chg.isEmpty() -> "这天没有进出"
                                    else -> "当天 $chg"
                                },
                                fontSize = 10.sp,
                                color = if (chg.isEmpty()) Sub else Ink2
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(horizontalAlignment = Alignment.End) {
                                Text("满瓶", fontSize = 9.5.sp, color = Sub)
                                Text("${d.full}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Blue)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("空瓶", fontSize = 9.5.sp, color = Sub)
                                Text("${d.empty}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("欠瓶", fontSize = 9.5.sp, color = Sub)
                                Text("${d.atCustomer}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Violet)
                            }
                        }
                    }
                    // 当天再按瓶种拆一行，合计跟上面三个数能对上
                    if (byType.isNotEmpty()) {
                        val mix = typeStockLine(byType, d.dayStart)
                        if (mix.isNotBlank()) {
                            Spacer(Modifier.height(5.dp))
                            Text(mix, fontSize = 9.5.sp, color = Sub, lineHeight = 14.sp)
                        }
                    }
                }
            }
            } else {
            // 库存变更：手记的新增 / 报废，加上开单时押出、卖断的瓶
            SectionTitle("库存变更 · $dateFilter", "共 ${adjList.size} 条")
            if (adjList.isNotEmpty()) {
                val fromBill = adjList.count { it.billId > 0L }
                Text(
                    "新增 ${adjList.count { it.kind != "报废" && it.billId <= 0L }} 次　" +
                        "报废 ${adjList.count { it.kind == "报废" }} 次" +
                        if (fromBill > 0) "　开单押/卖 $fromBill 次" else "",
                    fontSize = 11.sp,
                    color = Sub
                )
            }
            if (adjList.isEmpty()) {
                Hint("这段时间没有库存变更。", Ink2, Color(0xFFF1F3F7))
            }
            adjList.forEach { a ->
                CardBox(onClick = { onNav(Route.Stock) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            // 报废、押瓶、卖瓶都是从库里拿出去，另外几类（买瓶、退瓶）是加进来
                            val out = a.kind == "报废" || a.kind == "押瓶" || a.kind == "卖瓶"
                            val sign = if (out) "−" else "+"
                            Text(
                                "${a.typeName}　${a.kind}　满 ${sign}${kotlin.math.abs(a.fullDelta)}　" +
                                    "空 ${sign}${kotlin.math.abs(a.emptyDelta)}",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = when {
                                    a.kind == "报废" -> Danger
                                    a.kind == "押瓶" || a.kind == "卖瓶" -> Violet
                                    else -> Ok
                                }
                            )
                            Text(
                                dayTime(a.ts) + when {
                                    a.note.isBlank() -> ""
                                    // 账单上来的 note 是客户名，标一下
                                    a.billId > 0L -> "　客户 ${a.note}"
                                    else -> "　${a.note}"
                                },
                                fontSize = 10.5.sp,
                                color = Sub
                            )
                        }
                    }
                }
            }
            }
            }

            if (tab == "开单") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                FilterChip("全部", dateList.size, billFilter == "全部") { billFilter = "全部" }
                FilterChip(
                    "未结清",
                    dateList.count { !it.allSettled || !it.delivered },
                    billFilter == "未结清"
                ) { billFilter = "未结清" }
                FilterChip(
                    "已结清",
                    dateList.count { it.allSettled && it.delivered },
                    billFilter == "已结清"
                ) { billFilter = "已结清" }
            }
            // 头部只留要紧的：单数瓶数一行、钱一行（应收 / 实收 / 未结），然后直接进单子列表
            val shownQty = shown.sumOf { it.qty }
            val shownMix = remember(shown) { Repo.billQtyMix(shown.map { it.id }) }
            // 实收按「应收 − 未结」算：这样三栏一定对得上，也不会漏掉补收/找零的单
            val shownGot = (shownSum - shownOpen).coerceAtLeast(0.0)
            Text(
                "${shown.size} 单 · $shownQty 只" +
                    (if (shownMix.isNotBlank()) "（$shownMix）" else "") +
                    if (shownDueQty > 0) " · 欠瓶 $shownDueQty" else "",
                fontSize = 10.5.sp,
                color = Sub
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MoneyInline("应收", shownSum, InkDark, Modifier.weight(1f))
                MoneyInline("实收", shownGot, Ok, Modifier.weight(1f))
                MoneyInline(
                    "未结", shownOpen,
                    if (shownOpen > 0.001) Warn else InkDark, Modifier.weight(1f)
                )
            }
            if (shown.isEmpty()) {
                Hint("这一类里没有单子。", Ink2, Color(0xFFF1F3F7))
            }
            shown.take(80).forEach { b ->
                SwipeDelete(onDelete = { delBill = b.id }) {
                    CardBox(onClick = { onNav(Route.Bill(b.customerId, b.id)) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                // 点客户名直接进客户详情，点别处仍打开这张单
                                Text(
                                    b.customerName,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Blue,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { onNav(Route.Detail(b.customerId)) }
                                        .padding(vertical = 1.dp, horizontal = 2.dp)
                                )
                                Text(
                                    "${dateTime(b.ts)}　${b.summary}",
                                    fontSize = 11.sp,
                                    color = Sub,
                                    lineHeight = 16.sp
                                )
                                if (!b.delivered) {
                                    // 预售单：只收了钱，满瓶还没出库，点进去关掉开关就确认送气
                                    Text("未送气 · 钱先收", fontSize = 10.5.sp, color = Warn)
                                }
                                if (b.extra > 0.001) {
                                    // 额外收费单独一行，把当时写的名目带出来，别只写"这类"
                                    Text(
                                        "另收 ¥${money2(b.extra)}" +
                                            if (b.extraText.isNotBlank()) "（${b.extraText}）" else "",
                                        fontSize = 10.5.sp,
                                        color = Violet,
                                        lineHeight = 15.sp
                                    )
                                }
                                if (b.note.isNotBlank()) {
                                    Text(b.note, fontSize = 10.5.sp, color = Ink2)
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("¥${money2(b.total)}", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    when {
                                        // 实收比合计多，说明这单的金额记歪了，直接标出来
                                        b.credit <= 0.001 && b.over > 0.001 ->
                                            "多收 ¥${money2(b.over)}"
                                        b.credit <= 0.001 -> "已现结"
                                        b.settled -> "已收清"
                                        else -> "还欠 ¥${money2(b.remain)}"
                                    },
                                    fontSize = 10.5.sp,
                                    color = if ((b.credit > 0.001 && !b.settled) || b.over > 0.001) Warn else Ok
                                )
                                // 钱清了瓶没还，单独标一行
                                if (b.dueQty > 0) {
                                    Text(
                                        "欠瓶 ${b.dueQty} 只",
                                        fontSize = 10.5.sp,
                                        color = Violet,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }

            if (tab == "排行") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                FilterChip("近30天", -1, rankDays == 30) { rankDays = 30 }
                FilterChip("近90天", -1, rankDays == 90) { rankDays = 90 }
                FilterChip("全部时间", -1, rankDays == 0) { rankDays = 0 }
            }
            val sumBills = rankList.sumOf { it.bills }
            val sumQty = rankList.sumOf { it.qty }
            val sumAmt = rankList.sumOf { it.amount }
            SectionTitle("用气排行", "共 ${rankList.size} 户开过单")
            Text(
                "合计 $sumBills 单 · $sumQty 只 · ¥${money2(sumAmt)}　" +
                    "按开单次数排，次数一样看金额。",
                fontSize = 11.sp,
                color = Sub
            )
            if (rankList.isEmpty()) {
                Hint("这段时间还没有开单。", Ink2, Color(0xFFF1F3F7))
            }
            val gold = Color(0xFFE9A13B)
            val silver = Color(0xFF8F99A8)
            val bronze = Color(0xFFC08052)
            rankList.take(30).forEachIndexed { i, r ->
                CardBox(onClick = { onNav(Route.Detail(r.customerId)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    when (i) {
                                        0 -> gold
                                        1 -> silver
                                        2 -> bronze
                                        else -> Color(0xFFF1F3F7)
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "${i + 1}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (i < 3) Color.White else Ink2
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.name, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "${r.bills} 单 · ${r.qty} 只 · " +
                                    if (r.bills > 1) {
                                        "平均 ${"%.1f".format(r.gapDays)} 天一次"
                                    } else {
                                        "只来过 1 次"
                                    },
                                fontSize = 10.5.sp,
                                color = Sub
                            )
                            Text(
                                "上次 ${mdText(r.lastTs)}" +
                                    if (r.debt > 0.001) "　还欠 ¥${money2(r.debt)}" else "",
                                fontSize = 10.5.sp,
                                color = if (r.debt > 0.001) Warn else Sub
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                "¥${money2(r.amount)}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Blue
                            )
                            Text("累计", fontSize = 9.5.sp, color = Sub)
                        }
                    }
                }
            }
            }

            Spacer(Modifier.height(72.dp))
        }

        // 页面滑长了给个回顶部的按钮
        BackToTopButton(
            sc,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
        )
        }
    }

    val delId = delBill
    if (delId != null) {
        val target = bills.firstOrNull { it.id == delId }
        AlertDialog(
            onDismissRequest = { delBill = null },
            title = { Text("删掉这一单？", fontSize = 16.sp) },
            text = {
                Text(
                    buildString {
                        append(target?.customerName ?: "这一单")
                        if (target != null) append("　${dateTime(target.ts)}")
                        append("。删了会把金额、欠款和收回的空瓶一起扣掉，不能撤销。")
                    },
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    Repo.deleteBill(delId)
                    delBill = null
                    rev++
                }) { Text("确认删除", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { delBill = null }) { Text("不删") } }
        )
    }

    // 点柱子弹出来的：这一天的卖气 / 收款 / 充气明细
    val dd = dayDetail
    if (dd != null) {
        val one = remember(dd) { Repo.report(dd.dayStart, dd.dayStart + 86400000L) }
        AlertDialog(
            onDismissRequest = { dayDetail = null },
            title = { Text("${mdText(dd.dayStart)} 的账", fontSize = 16.sp) },
            text = {
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        KV("开单", "${one.billCount} 单")
                        KV("瓶数", "${one.soldQty} 只")
                        KV("卖气", "¥${money2(one.saleTotal)}", Blue)
                    }
                    if (one.soldMix.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(one.soldMix, fontSize = 10.5.sp, color = Sub)
                    }
                    Spacer(Modifier.height(10.dp))
                    Divider()
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        KV("现金", "¥${money2(one.cash + one.repayCash)}")
                        KV("微信", "¥${money2(one.wechat + one.repayWechat)}")
                        KV("支付宝", "¥${money2(one.alipay + one.repayAlipay)}")
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        KV("当天挂账", "¥${money2(one.newCredit)}", if (one.newCredit > 0.001) Warn else InkDark)
                        KV("收回欠款", "¥${money2(one.repayTotal)}", if (one.repayTotal > 0.001) Ok else InkDark)
                    }
                    if (one.fillAmount > 0.001 || one.fillInQty > 0 || one.fillOutQty > 0) {
                        Spacer(Modifier.height(10.dp))
                        Divider()
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            KV("充气费", "¥${money2(one.fillAmount)}", Violet)
                            KV("拉回满瓶", "${one.fillInQty} 只")
                            KV("拉走空瓶", "${one.fillOutQty} 只")
                        }
                    }
                    if (one.billCount == 0 && one.fillAmount <= 0.001) {
                        Spacer(Modifier.height(8.dp))
                        Text("这一天没有开单和充气。", fontSize = 11.5.sp, color = Sub)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dayDetail = null }) { Text("知道了") } }
        )
    }

    if (rangePick) {
        DayRangePickDialog(
            title = "检索哪段时间",
            initFrom = dayFrom,
            initTo = dayTo,
            onPick = { f, t ->
                dayFrom = f
                dayTo = t
                dateFilter = "自定义"
                rangePick = false
            },
            onDismiss = { rangePick = false }
        )
    }
}

/** 「应收 ¥1,234.00」挤成一行，标题小字、金额加粗，省出列表的版面 */
@Composable
private fun MoneyInline(
    label: String,
    amount: Double,
    color: Color,
    modifier: Modifier = Modifier
) {
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Text(label, fontSize = 10.sp, color = Sub)
        Spacer(Modifier.width(4.dp))
        Text(
            "¥${money2(amount)}",
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}
