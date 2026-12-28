package cn.zhangheng.shuqi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.zhangheng.shuqi.data.BillRow
import cn.zhangheng.shuqi.data.BottleType
import cn.zhangheng.shuqi.data.CustStats
import cn.zhangheng.shuqi.data.CustomerDetail
import cn.zhangheng.shuqi.data.RepayRow
import cn.zhangheng.shuqi.data.Repo
import cn.zhangheng.shuqi.data.ReturnRow
import cn.zhangheng.shuqi.util.Loc


// ---------------- 客户详情 ----------------

/** 客户详情页的记录标签和日期筛选放在外面，进客户再返回还停在原处 */
class CustDetailUi {
    val tab = mutableStateOf("开单")
    val dateFilter = mutableStateOf("全部时间")
    /** 开单标签里的结清筛选：全部 / 未结清 / 已结清 */
    val paidFilter = mutableStateOf("全部")
    val dayFrom = mutableStateOf<Long?>(null)
    val dayTo = mutableStateOf<Long?>(null)
}

val custDetailUi = CustDetailUi()

/** 客户详情要的 8 张表一次性查完，扔到 IO 线程跑；主线程只负责画 */
private data class CustDetailData(
    val c: CustomerDetail?,
    val bills: List<BillRow>,
    val pays: List<RepayRow>,
    val rets: List<ReturnRow>,
    val st: CustStats,
    val types: List<BottleType>,
    val bottles: Map<Long, Int>,
    val qtyByType: Map<Long, Int>
)

private fun loadCustDetail(id: Long) = CustDetailData(
    c = Repo.customer(id),
    bills = Repo.bills(id, 200),
    pays = Repo.repays(id, 200),
    rets = Repo.emptyReturns(id, 200),
    st = Repo.custStats(id),
    types = Repo.types(),
    bottles = Repo.customerBottles(id),
    qtyByType = Repo.customerQtyByType(id)
)

@Composable
fun CustomerDetailScreen(
    customerId: Long,
    onNav: (Route) -> Unit,
    onChanged: () -> Unit,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    var rev by remember { mutableStateOf(0) }
    // 点进详情时这 8 条 SQL 以前是在组合期同步跑的，首帧要等 80ms 左右；
    // 现在整体挪到 IO 线程，主线程先把「载入中」画出来
    val data = query(rev, DataRev.v, customerId) { loadCustDetail(customerId) }
    val c = data?.c
    val bills = data?.bills ?: emptyList()
    var repay by remember { mutableStateOf(false) }
    var delBill by remember { mutableStateOf<Long?>(null) }
    var delPay by remember { mutableStateOf<Long?>(null) }
    var takeBack by remember { mutableStateOf(false) }
    var delRet by remember { mutableStateOf<Long?>(null) }
    // 三类记录的标签 + 日期检索
    var detTab by custDetailUi.tab
    var detDate by custDetailUi.dateFilter
    var detPaid by custDetailUi.paidFilter
    // 老客户可能积几百单，一次性全组合出来会把「点进详情」的第一帧拖慢，
    // 先各渲染最近 40 条，还想往前看再点一次
    var billLimit by remember { mutableStateOf(40) }
    var payLimit by remember { mutableStateOf(40) }
    var retLimit by remember { mutableStateOf(40) }
    var detFrom by custDetailUi.dayFrom
    var detTo by custDetailUi.dayTo
    var rangePick by remember { mutableStateOf(false) }

    if (data == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("载入中…", fontSize = 12.sp, color = Sub)
        }
        return
    }
    if (c == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("客户不存在") }
        return
    }

    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = c.name,
            subtitle = "欠款 ¥${money2(c.debt)}　欠瓶 ${c.bottles} 只",
            back = true,
            onBack = onBack,
            action = "编辑",
            onAction = { onNav(Route.Edit(customerId)) }
        )
        Box(Modifier.weight(1f)) {
        val detailScroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(detailScroll)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 换标签回到顶部，别停在上一类记录的中间
            LaunchedEffect(detTab) { if (detailScroll.value > 400) detailScroll.animateScrollTo(0) }
            // 总消费 / 总用气：一眼看出这个客户分量
            val st = data.st
            val types = data.types
            val bottles = data.bottles
            val qtyByType = data.qtyByType
            CardBox {
                SectionTitle(
                    "用气情况",
                    if (st.bills > 0) "共 ${st.bills} 单" else null
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("总消费", "¥${money2(st.amount)}", Blue)
                    KV("总用气", "${st.qty} 只", Violet)
                    KV("已收款", "¥${money2(st.totalIn)}", if (st.totalIn > 0.001) Ok else InkDark)
                }
                // 总用气再拆到瓶种：大瓶几只、小瓶几只
                val byType = types.filter { (qtyByType[it.id] ?: 0) > 0 }
                if (byType.isNotEmpty()) {
                    Spacer(Modifier.height(7.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        byType.forEach { t ->
                            Tag("${t.name} ${qtyByType[t.id] ?: 0} 只", Violet, VioletSoft)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Divider()
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV(
                        "来气间隔",
                        if (st.bills > 1) "${"%.1f".format(st.gapDays)} 天" else "—"
                    )
                    KV("首次", if (st.firstTs > 0) mdText(st.firstTs) else "—")
                    KV("最近", if (st.lastTs > 0) mdText(st.lastTs) else "—")
                }
                if (st.bills > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        buildString {
                            append("一共开了 ${st.bills} 单")
                            if (st.repaid > 0.001) append("，事后补交 ¥${money2(st.repaid)}")
                            if (c.debt > 0.001) append("，现在还欠 ¥${money2(c.debt)}")
                            if (c.bottles > 0) append("，客户欠瓶 ${c.bottles} 只")
                        },
                        fontSize = 10.5.sp,
                        color = if (c.debt > 0.001) Warn else Sub
                    )
                }
            }

            CardBox {
                SectionTitle("联系方式")
                if (c.phones.isEmpty()) Text("没有电话", fontSize = 12.sp, color = Sub)
                c.phones.forEach { p ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(p.label.ifBlank { "电话" }, fontSize = 10.5.sp, color = Sub, maxLines = 2, modifier = Modifier.width(44.dp))
                        Text(p.phone, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (p.phone.isNotBlank()) {
                            Text(
                                "拨号",
                                color = Ok,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(OkSoft)
                                    .clickable { dial(ctx, p.phone) }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Divider()
                Spacer(Modifier.height(8.dp))
                SectionTitle("送气地址")
                if (c.addrs.isEmpty()) Text("没有地址", fontSize = 12.sp, color = Sub)
                c.addrs.forEach { a ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(a.label.ifBlank { "地址" }, fontSize = 10.5.sp, color = Sub, maxLines = 2, modifier = Modifier.width(44.dp))
                        Text(a.addr, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        if (a.hasCoord) {
                            Text(
                                "看地图",
                                color = Blue,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(BlueSoft)
                                    .clickable {
                                        val title = c.name + (if (a.addr.isBlank()) "" else " " + a.addr)
                                        // 装了高德/百度就走它们；一个都没装就用 App 内置地图画路线
                                        val lat = a.lat ?: 0.0
                                        val lng = a.lng ?: 0.0
                                        val opened = Loc.showOnMap(ctx, lat, lng, title)
                                        if (!opened) {
                                            onNav(Route.Nav(lat, lng, title))
                                        }
                                    }
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                if (c.note.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Hint(c.note, Ink2, Color(0xFFF7F8FB))
                }
            }

            // 欠多少钱、手上欠几只瓶，其实是同一件事的两面，
            // 拆成两张卡各占半屏，中间还夹一条空档，看着像两个不相干的模块
            CardBox(pad = 12.dp) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (c.debt > 0.001) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                "还欠",
                                fontSize = 11.5.sp,
                                color = Sub,
                                modifier = Modifier.padding(end = 5.dp, bottom = 3.dp)
                            )
                            Text(
                                "¥${money2(c.debt)}",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Warn,
                                style = TNUM
                            )
                        }
                        Text("点「收款」记一笔", fontSize = 11.sp, color = Sub)
                    } else if (c.bottles > 0) {
                        // 钱清了瓶没还，两个维度写在一句里，别只写「没有欠款」让人以为全清了
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("钱已结清", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ok)
                            Text(" · ", fontSize = 14.sp, color = Sub)
                            Text(
                                "还欠 ${c.bottles} 只瓶",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Warn
                            )
                        }
                    } else if (c.pendingCnt > 0) {
                        // 钱和瓶都不欠，但还有预售单没送气：不标出来这户看着就像全清了
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("钱已结清", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ok)
                            Text(" · ", fontSize = 14.sp, color = Sub)
                            Text(
                                "还有 ${c.pendingCnt} 单气没送",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Blue
                            )
                        }
                    } else {
                        Text("钱和瓶都结清了", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ok)
                    }
                }
                Spacer(Modifier.height(9.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("客户欠瓶（待收）", fontSize = 11.5.sp, color = Sub)
                    if (c.bottles == 0) {
                        Text("没有欠瓶", fontSize = 12.sp, color = Sub)
                    } else {
                        Text(
                            types.mapNotNull { t ->
                                (bottles[t.id] ?: 0).takeIf { it != 0 }?.let { "${t.name} $it 只" }
                            }.joinToString(" · "),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = Violet
                        )
                    }
                }
                Spacer(Modifier.height(11.dp))
                Divider()
                Spacer(Modifier.height(11.dp))
                androidx.compose.material3.Button(
                    onClick = { onNav(Route.Bill(customerId)) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("开单记账") }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = { repay = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("收款") }
                    androidx.compose.material3.OutlinedButton(
                        onClick = { takeBack = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("收回空瓶") }
                }
            }

            // ---- 三类记录：开单 / 收款 / 收瓶（客户把空瓶退回来），标签并列 + 日期检索 ----
            val paysAll = data.pays
            val retsAll = data.rets
            val todayStart = remember {
                java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.HOUR_OF_DAY, 0)
                    set(java.util.Calendar.MINUTE, 0)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                }.timeInMillis
            }
            val dStart = when (detDate) {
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
                "自定义" -> detFrom ?: 0L
                else -> 0L
            }
            val dEnd = when (detDate) {
                "今日" -> todayStart + 86400000L
                "昨天" -> todayStart
                "自定义" -> if (detTo != null) detTo!! + 86400000L else Long.MAX_VALUE
                else -> Long.MAX_VALUE
            }
            val billsIn = bills.filter { it.ts >= dStart && it.ts < dEnd }
            val paysIn = paysAll.filter { it.ts >= dStart && it.ts < dEnd }
            val retsIn = retsAll.filter { it.ts >= dStart && it.ts < dEnd }

            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                FilterChip("开单 ${billsIn.size}", -1, detTab == "开单") { detTab = "开单" }
                FilterChip("收款 ${paysIn.size}", -1, detTab == "收款") { detTab = "收款" }
                FilterChip("收瓶 ${retsIn.size}", -1, detTab == "退瓶") { detTab = "退瓶" }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                listOf("全部时间", "今日", "昨天", "近7天", "本月", "自定义").forEach { d ->
                    FilterChip(d, -1, detDate == d) {
                        if (d == "自定义") {
                            // 点「自定义」直接开日历，一个弹窗里单日/区间都能选
                            if (detFrom == null) detFrom = todayStart
                            if (detTo == null) detTo = todayStart
                            detDate = "自定义"
                            rangePick = true
                        } else {
                            detDate = d
                        }
                    }
                }
            }
            if (detDate == "自定义") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(rangeText(detFrom, detTo), -1, false) { rangePick = true }
                    FilterChip("清空", -1, false) {
                        detFrom = null
                        detTo = null
                        detDate = "全部时间"
                    }
                }
            }

            if (detTab == "开单") {
                // 换筛选、换日期都从头看，不要顺着上一类的"更多"位置续
                LaunchedEffect(detPaid, detDate) { billLimit = 40 }
                // 钱和瓶都算清才算「已结清」，跟报表「开单」标签里的口径一致；
                // 预售单（钱收了、气没送）这单还没落地，归在「未结清」里一起看，免得默认筛选下找不到
                val openBill = { b: BillRow -> !b.allSettled || !b.delivered }
                val paidIn = when (detPaid) {
                    "未结清" -> billsIn.filter { openBill(it) }
                    "已结清" -> billsIn.filter { !openBill(it) }
                    else -> billsIn
                }
                if (billsIn.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        FilterChip("全部 ${billsIn.size}", -1, detPaid == "全部") { detPaid = "全部" }
                        FilterChip(
                            "未结清 ${billsIn.count { openBill(it) }}",
                            -1,
                            detPaid == "未结清"
                        ) { detPaid = "未结清" }
                        FilterChip(
                            "已结清 ${billsIn.count { !openBill(it) }}",
                            -1,
                            detPaid == "已结清"
                        ) { detPaid = "已结清" }
                    }
                }
                if (billsIn.isEmpty()) {
                    Hint(
                        if (detDate == "全部时间") "还没有开过单，点上面的「开单记账」记第一笔。"
                        else "这段时间没有开单记录。"
                    )
                } else if (paidIn.isEmpty()) {
                    Hint("这段时间没有${detPaid}的单子。")
                } else {
                    val mix = remember(paidIn) {
                        Repo.billQtyMix(paidIn.filter { it.delivered }.map { it.id })
                    }
                    Text(
                        // 只数只算已送气的单：预售单的气还在店里，免得和上面的「总用气」对不上
                        "共 ${paidIn.size} 单　${paidIn.sumOf { if (it.delivered) it.qty else 0 }} 只" +
                            (if (mix.isNotBlank()) "（$mix）" else "") +
                            "　合计 ¥${money2(paidIn.sumOf { it.total })}" +
                            "　未结 ¥${money2(paidIn.sumOf { it.remain })}" +
                            if (paidIn.sumOf { it.dueQty } > 0)
                                "　欠瓶 ${paidIn.sumOf { it.dueQty }} 只" else "",
                        fontSize = 11.sp,
                        color = Sub
                    )
                }
                paidIn.take(billLimit).forEach { b ->
                    SwipeDelete(onDelete = { delBill = b.id }) {
                        CardBox(onClick = { onNav(Route.Bill(customerId, b.id)) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(dateTime(b.ts), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    if (!b.delivered) {
                                        // 预售单：钱收了、气还没送，点进去关掉开关就算确认出库
                                        Text("未送气 · 钱先收", fontSize = 10.5.sp, color = Warn)
                                    } else if (b.deliveredAt > 0 && !sameDay(b.deliveredAt, b.ts)) {
                                        // 隔天送气：这单的卖气和库存算在送气那天，标出来免得对着日期发懵
                                        Text(
                                            "${mdText(b.deliveredAt)} 送气 · 卖气算那天",
                                            fontSize = 10.5.sp,
                                            color = Blue
                                        )
                                    }
                                    Text(b.summary.ifBlank { "—" }, fontSize = 11.5.sp, color = Sub)
                                    if (b.extra > 0.001) {
                                        // 把当时写的名目带出来（装管阀 ¥20.00 · 上楼费 ¥10.00），别只写个"这类"
                                        Text(
                                            "另收 ¥${money2(b.extra)}" +
                                                if (b.extraText.isNotBlank()) "（${b.extraText}）" else "",
                                            fontSize = 10.5.sp, color = Violet, lineHeight = 15.sp
                                        )
                                    }
                                    if (b.deposit.isNotBlank()) {
                                        Text(b.deposit, fontSize = 10.5.sp, color = Violet)
                                    }
                                    if (b.note.isNotBlank()) {
                                        Text(b.note, fontSize = 11.sp, color = Ink2)
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("¥${money2(b.total)}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        when {
                                            // 实收比合计多，这单金额记歪了，标出来免得对不上账
                                            b.credit <= 0.001 && b.over > 0.001 ->
                                                "多收 ¥${money2(b.over)}"
                                            b.credit <= 0.001 -> "已现结"
                                            b.settled -> "已收清"
                                            else -> "还欠 ¥${money2(b.remain)}"
                                        },
                                        fontSize = 11.sp,
                                        color = if ((b.credit > 0.001 && !b.settled) || b.over > 0.001) Warn else Ok
                                    )
                                    // 钱结清了不等于瓶回来了：这单卖出去的空瓶还没收回时单独标一行，
                                    // 不然客户详情上面写着欠瓶、下面每单都「已现结」，看着自相矛盾
                                    if (b.dueQty > 0) {
                                        Text("欠瓶 ${b.dueQty} 只", fontSize = 10.5.sp, color = Warn)
                                    }
                                    if (b.repaid > 0.001) {
                                        Text(
                                            "后收 ¥${money2(b.repaid)}" +
                                                if (b.repaidAt > 0) " · ${dateTime(b.repaidAt)}" else "",
                                            fontSize = 10.sp,
                                            color = Sub,
                                            style = TNUM
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (paidIn.size > billLimit) {
                    MoreRow("还有 ${paidIn.size - billLimit} 单更早的") { billLimit += 40 }
                }
                if (billsIn.isNotEmpty()) {
                    Hint("点单子可以改，改完金额和欠款会重算；左滑删除整单。")
                }
            }

            if (detTab == "收款") {
                if (paysIn.isEmpty()) {
                    Hint(
                        if (detDate == "全部时间") "还没有收款记录，点上面的「收款」记一笔。"
                        else "这段时间没有收款记录。"
                    )
                } else {
                    Text(
                        "共 ${paysIn.size} 笔　合计 ¥${money2(paysIn.sumOf { it.amount })}",
                        fontSize = 11.sp,
                        color = Sub
                    )
                }
                paysIn.take(payLimit).forEach { p ->
                    SwipeDelete(onDelete = { delPay = p.id }) {
                        CardBox {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        (if (p.billTs != null) "销 ${dateTime(p.billTs)} 的单" else "冲总欠款") +
                                            if (p.way.isNotEmpty()) "　${p.way}" else "",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        dateTime(p.ts) + if (p.note.isNotBlank()) "　${p.note}" else "",
                                        fontSize = 10.5.sp,
                                        color = Sub
                                    )
                                }
                                Text(
                                    "¥${money2(p.amount)}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Ok
                                )
                            }
                        }
                    }
                }
                if (paysIn.size > payLimit) {
                    MoreRow("还有 ${paysIn.size - payLimit} 笔更早的") { payLimit += 40 }
                }
            }

            if (detTab == "退瓶") {
                if (retsIn.isEmpty()) {
                    Hint(
                        if (detDate == "全部时间") "还没有收瓶记录，点上面「收回空瓶」记一笔。"
                        else "这段时间没有收瓶记录。"
                    )
                } else {
                    val retMix = retsIn.groupBy { it.typeName }
                        .map { (n, l) -> "$n ${l.sumOf { it.qty }}" }
                        .joinToString(" · ")
                    Text(
                        "共 ${retsIn.size} 笔　${retsIn.sumOf { it.qty }} 只" +
                            (if (retMix.isNotBlank()) "（$retMix）" else ""),
                        fontSize = 11.sp,
                        color = Sub
                    )
                }
                retsIn.take(retLimit).forEach { r ->
                    SwipeDelete(onDelete = { delRet = r.id }) {
                        CardBox {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${r.typeName}　${r.qty} 只" +
                                            if (r.billTs != null) "　（${dateTime(r.billTs)} 那单收的）" else "",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(dateTime(r.ts), fontSize = 10.5.sp, color = Sub)
                                }
                                Text(
                                    "−${r.qty}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Violet
                                )
                            }
                        }
                    }
                }
                if (retsIn.size > retLimit) {
                    MoreRow("还有 ${retsIn.size - retLimit} 笔更早的") { retLimit += 40 }
                }
            }
            Spacer(Modifier.height(72.dp))
        }
        BackToTopButton(
            detailScroll,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
        )
        }
    }

    if (takeBack) {
        // 默认把客户手上欠的瓶全部当成这次收回来，多了少了再手改
        val owe = remember(DataRev.v) { Repo.customerBottles(customerId) }
        val allTypes = remember(DataRev.v) { Repo.types() }
        val got = remember {
            mutableStateMapOf<Long, Int>().apply {
                owe.forEach { (k, v) -> if (v > 0) put(k, v) }
            }
        }
        val totalGot = got.values.sum()
        AlertDialog(
            onDismissRequest = { takeBack = false },
            title = { Text("收回空瓶", fontSize = 16.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        if (c.bottles > 0) "现在欠瓶 ${c.bottles} 只，默认全收，多的少的改一下就行。"
                        else "现在没有欠瓶，要是客户真退了，这里照实填。",
                        fontSize = 11.5.sp,
                        color = Sub,
                        lineHeight = 17.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    allTypes.forEach { t ->
                        val oweN = owe[t.id] ?: 0
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(t.name, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    if (oweN > 0) "欠 $oweN 只" else "没有欠这个瓶",
                                    fontSize = 10.5.sp,
                                    color = if (oweN > 0) Violet else Sub
                                )
                            }
                            NumField(value = got[t.id] ?: 0, max = 99) { got[t.id] = it }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("这次收回 $totalGot 只", fontSize = 12.sp, color = Ink2)
                    Hint("收回的空瓶直接进店里空瓶，客户的欠瓶跟着减；填错了记完可以在收瓶记录里删。")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    Repo.saveEmptyReturns(customerId, got.map { it.key to it.value })
                    takeBack = false
                    rev++
                    onChanged()
                }) { Text("记一笔") }
            },
            dismissButton = { TextButton(onClick = { takeBack = false }) { Text("取消") } }
        )
    }

    val delRetId = delRet
    if (delRetId != null) {
        AlertDialog(
            onDismissRequest = { delRet = null },
            title = { Text("删掉这条收瓶记录？", fontSize = 16.sp) },
            text = {
                Text(
                    "删了这次收回的空瓶会退回成客户欠的瓶，店里空瓶也一起减回去，不能撤销。",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    Repo.deleteEmptyReturn(delRetId)
                    delRet = null
                    rev++
                    onChanged()
                }) { Text("确认删除", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { delRet = null }) { Text("不删") } }
        )
    }

    if (repay) {
        val open = remember(DataRev.v) { Repo.openBills(customerId) }
        // 有欠款就默认勾上最近的一单，金额也带出来；
        // 欠好几单时可以直接勾多张，一次收齐（金额跟着勾选的合计走）
        val newest = open.firstOrNull()
        var picks by remember { mutableStateOf(if (newest != null) setOf(newest.id) else emptySet()) }
        var amount by remember { mutableStateOf(newest?.let { money(it.remain) } ?: "") }
        var note by remember { mutableStateOf("") }
        var way by remember { mutableStateOf("现金") }
        // 勾选变了就把「这次收了」刷成选中单的欠额合计，最后还能手改
        val syncAmount: (Set<Long>) -> Unit = { sel ->
            val sum = open.filter { it.id in sel }.sumOf { it.remain }
            amount = if (sum > 0.001) money(sum) else ""
        }
        AlertDialog(
            onDismissRequest = { repay = false },
            title = { Text("收款 / 还款", fontSize = 16.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("当前欠 ¥${money2(c.debt)}", fontSize = 12.sp, color = Sub)
                    if (open.isEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text("这个客户没有挂账的单，收的钱直接冲总欠款。", fontSize = 11.5.sp, color = Sub)
                    } else {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (open.size > 1) "可以勾好几张一起收；只想先还总欠款就选最后那条"
                            else "默认销最近的一单，可以换成别的；只想先还总欠款就选最后那条",
                            fontSize = 11.5.sp,
                            color = Ink2
                        )
                        Spacer(Modifier.height(4.dp))
                        open.take(8).forEach { b ->
                            val on = b.id in picks
                            PayPick(
                                "${dateTime(b.ts)}　共 ¥${money2(b.total)}　还欠 ¥${money2(b.remain)}",
                                on
                            ) {
                                picks = if (on) picks - b.id else picks + b.id
                                syncAmount(picks)
                            }
                        }
                        PayPick("不指定单 / 冲总欠款", picks.isEmpty()) {
                            picks = emptySet()
                            amount = ""
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = amount,
                        onValueChange = { amount = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        keyboardOptions = kMoney,
                        label = { Text("这次收了", fontSize = 11.sp) },
                        placeholder = { Text("收款金额") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("收的什么钱", fontSize = 11.5.sp, color = Ink2)
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("现金", "微信", "支付宝").forEach { w ->
                            val on = way == w
                            Text(
                                w,
                                fontSize = 12.sp,
                                color = if (on) Color.White else Ink2,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (on) Blue else Color(0xFFF4F6FA))
                                    .clickable { way = w }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("备注（可不填）", fontSize = 11.sp) },
                        placeholder = { Text("微信收的 / 抹零…") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    amount.toDoubleOrNull()?.let {
                        if (it > 0) {
                            if (picks.isEmpty()) {
                                Repo.saveRepay(customerId, it, note.trim(), null, way)
                            } else {
                                // 勾了几张就一张张冲，一次记完
                                Repo.saveRepayMulti(customerId, it, note.trim(), way, picks.toList())
                            }
                        }
                    }
                    repay = false
                    rev++
                    onChanged()
                }) { Text("记一笔") }
            },
            dismissButton = { TextButton(onClick = { repay = false }) { Text("取消") } }
        )
    }

    val delBillId = delBill
    if (delBillId != null) {
        val target = bills.firstOrNull { it.id == delBillId }
        AlertDialog(
            onDismissRequest = { delBill = null },
            title = { Text("删掉这一单？", fontSize = 16.sp) },
            text = {
                Text(
                    buildString {
                        append("${target?.let { dateTime(it.ts) } ?: ""} 这一单")
                        if (target != null && target.total > 0) append("，共 ¥${money2(target.total)}")
                        append("。删了会从开单记录、欠款和欠瓶里一起扣掉，不能撤销。")
                    },
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    Repo.deleteBill(delBillId)
                    delBill = null
                    rev++
                    onChanged()
                }) { Text("确认删除", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { delBill = null }) { Text("不删") } }
        )
    }

    val delPayId = delPay
    if (delPayId != null) {
        AlertDialog(
            onDismissRequest = { delPay = null },
            title = { Text("删掉这条收款？", fontSize = 16.sp) },
            text = {
                Text("删了这笔收款会退回成他们欠的钱，客户欠款会重新算，不能撤销。", fontSize = 13.sp)
            },
            confirmButton = {
                TextButton(onClick = {
                    Repo.deleteRepay(delPayId)
                    delPay = null
                    rev++
                    onChanged()
                }) { Text("确认删除", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { delPay = null }) { Text("不删") } }
        )
    }

    if (rangePick) {
        DayRangePickDialog(
            title = "检索哪段时间",
            initFrom = detFrom,
            initTo = detTo,
            onPick = { f, t ->
                detFrom = f
                detTo = t
                detDate = "自定义"
                rangePick = false
            },
            onDismiss = { rangePick = false }
        )
    }
}
