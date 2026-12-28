package cn.zhangheng.shuqi.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import cn.zhangheng.shuqi.BuildConfig
import cn.zhangheng.shuqi.data.BillRow
import cn.zhangheng.shuqi.data.CallLogStat
import cn.zhangheng.shuqi.data.CashOut
import cn.zhangheng.shuqi.data.CustomerBrief
import cn.zhangheng.shuqi.data.DayReport
import cn.zhangheng.shuqi.data.FillRow
import cn.zhangheng.shuqi.data.RepayFlow
import cn.zhangheng.shuqi.data.Repo
import cn.zhangheng.shuqi.util.CallWatch
import kotlinx.coroutines.launch


/** 最近开单窗口：每行高度固定，窗口正好露出 5 行 */
private val RecentRowH = 62.dp
private val RecentRowGap = 6.dp
private val RecentListH = RecentRowH * 5 + RecentRowGap * 4

@Composable
fun HomeScreen(    onNav: (Route) -> Unit,
    ui: HomeUi = remember { HomeUi() },
    /** 点「今日要提醒」：切到客户页并直接落在未结算那一段 */
    onUnsettled: () -> Unit = { onNav(Route.Customers) }
) {
    val stock = remember(DataRev.v) { Repo.stock() }
    // 最近开单取一屏多几单，固定区域里滚动看；不再一次只查 3 条
    val recent = remember(DataRev.v) { Repo.bills(null, 20) }
    // 客户数只要一个数字，别再跑一遍整张客户列表的重查询（以前这里每帧都在查库）
    val custCount = remember(DataRev.v) { Repo.customerCount() }
    val ctx = LocalContext.current
    var stockDetail by remember { mutableStateOf(false) }
    // 统计看哪一天：默认今天，可往前翻或挑日历；只看当天 0 点到次日 0 点
    var statDay by remember { mutableStateOf(todayStart()) }
    var pickDay by remember { mutableStateOf(false) }
    val isToday = statDay == todayStart()
    // 标题跟着选中的日期走：今天写「今日统计」，别的日子直接写日期（12月24日统计，跨年带年份），
    // 不然翻到别的日子上面还写着「今日统计」，看着像数据串了
    val statDayText = if (isToday) "今天" else {
        val y = java.text.SimpleDateFormat("yyyy", java.util.Locale.CHINA)
        val d = java.util.Date(statDay)
        java.text.SimpleDateFormat(
            if (y.format(d) == y.format(java.util.Date())) "M月d日" else "yyyy年M月d日",
            java.util.Locale.CHINA
        ).format(d)
    }
    val statWord = if (isToday) "今日" else statDayText
    // 0 不弹；1 卖气、2 结余、3 挂账未结，点金额看它是由哪些单 / 哪几笔收来的
    var moneyKind by remember { mutableStateOf(0) }
    val rep = remember(DataRev.v, statDay) {
        Repo.report(statDay, statDay + 86400000L)
    }
    // 这天记的预售单（钱收了、气还没送）：卖气不算它，但要让人看见钱去哪了
    val prepaidDay = remember(DataRev.v, statDay) { Repo.prepaidOn(statDay) }
    val prepaidCnt = prepaidDay.first
    val prepaidSum = prepaidDay.second

    // 来电识别开关：只监听来电号码，不读通话内容；
    // 开/关都记在偏好里，重启后按上次的状态接着来
    var callOn by remember { mutableStateOf(CallWatch.isOn()) }
    val callPerms: () -> Array<String> = { CallWatch.perms() }
    val hasCallPerms: () -> Boolean = { CallWatch.hasPerms(ctx) }

    val callPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasCallPerms() && CallWatch.start(ctx)) {
            CallWatch.setWanted(ctx, true)
            callOn = true
            android.widget.Toast.makeText(ctx, "来电识别已开启", android.widget.Toast.LENGTH_SHORT).show()
        } else {
            CallWatch.setWanted(ctx, false)
            callOn = false
            android.widget.Toast.makeText(
                ctx, "没给权限，来电识别开不了（需要电话和通知权限）",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    // 进首页时把上次开着的那份监听接回来（Application 里已经试过一次，这里兜个底）
    LaunchedEffect(Unit) {
        if (CallWatch.wanted(ctx) && hasCallPerms() && !CallWatch.isOn()) {
            if (CallWatch.start(ctx)) callOn = true
        }
        callOn = CallWatch.isOn()
    }

    val homeScroll = ui.scroll
    // 结余 = 收进来的钱 + 瓶进出（押瓶卖瓶收钱、买瓶退瓶花钱）− 这天记的开销 − 付给气站的钱：
    // 只算卖气收的，气站、开销、买瓶一付就看不见了，手上到底剩多少没个数
    val cashIn = rep.cash + rep.wechat + rep.alipay + rep.repayTotal
    val bottleNet = rep.bottleFlow.net
    val cashSpent = rep.cashOut + rep.fillPaid
    val cashNet = cashIn + bottleNet - cashSpent
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(homeScroll)
    ) {
        // 来电识别：不再单独占一行，收进顶栏右侧那个「☎ 已开 / 未开」小胶囊
        val toggleCall: () -> Unit = {
            if (callOn) {
                CallWatch.stop(ctx)
                CallWatch.setWanted(ctx, false)
                callOn = false
                android.widget.Toast.makeText(
                    ctx, "来电识别已关闭", android.widget.Toast.LENGTH_SHORT
                ).show()
            } else if (hasCallPerms()) {
                if (CallWatch.start(ctx)) {
                    CallWatch.setWanted(ctx, true)
                    callOn = true
                    android.widget.Toast.makeText(
                        ctx, "来电识别已开启", android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            } else {
                callPerm.launch(callPerms())
            }
        }
        AppBar(
            title = "送气助手",
            subtitle = todayLabel(),
            action = "瓶种",
            onAction = { onNav(Route.Types) },
            action2 = if (callOn) "已开" else "未开",
            action2On = callOn,
            onAction2 = toggleCall
        )

        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {

            // 快捷入口：六个并成一排，只留图标+一行字，省下将近一百 dp
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                QuickBtn("＋", "开单", Blue, BlueSoft, Modifier.weight(1f)) { onNav(Route.Pick) }
                QuickBtn("气", "充气", Violet, VioletSoft, Modifier.weight(1f)) { onNav(Route.Fill) }
                QuickBtn("户", "客户", Ok, OkSoft, Modifier.weight(1f)) { onNav(Route.Customers) }
                QuickBtn("瓶", "库存", Warn, WarnSoft, Modifier.weight(1f)) { onNav(Route.Stock) }
                QuickBtn("账", "记账单", Ok, OkSoft, Modifier.weight(1f)) { onNav(Route.Cash) }
                QuickBtn("备", "备份", Ink2, Color(0xFFF1F3F7), Modifier.weight(1f)) { onNav(Route.Backup) }
            }
            // 欠款 / 欠瓶 提醒：放最上面，开门先看见
            if (rep.debtTotal > 0 || rep.atCustomer > 0) {
                CardBox(onClick = onUnsettled) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(WarnSoft),
                            contentAlignment = Alignment.Center
                        ) { Text("!", color = Warn, fontWeight = FontWeight.Bold, fontSize = 17.sp) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("今日要提醒", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = InkDark)
                            Text(
                                buildString {
                                    if (rep.debtTotal > 0) append("${rep.debtCount} 户欠款 ¥${money2(rep.debtTotal)}")
                                    if (rep.debtTotal > 0 && rep.atCustomer > 0) append("　·　")
                                    if (rep.atCustomer > 0) append("客户欠瓶 ${rep.atCustomer} 只")
                                },
                                fontSize = 12.sp,
                                color = Warn
                            )
                        }
                        Text("›", color = Sub, fontSize = 20.sp)
                    }
                }
            }

            // 今日统计（放在屏幕中间当主角）
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${statWord}统计",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark
                    )
                    Spacer(Modifier.width(6.dp))
                    // 前一天 / 选日期 / 后一天：都做成看得见的圆按钮，小箭头太难点
                    DayStepBtn("‹", enabled = true) { statDay -= 86400000L }
                    Spacer(Modifier.width(4.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color(0xFFF1F3F7))
                            .clickable { pickDay = true }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            "${dayShort(statDay)} ▾",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = Ink2
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    DayStepBtn("›", enabled = !isToday) { if (!isToday) statDay += 86400000L }
                    if (!isToday) {
                        Text(
                            "回今天",
                            fontSize = 10.sp,
                            color = Blue,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { statDay = todayStart() }
                                .padding(horizontal = 5.dp, vertical = 3.dp)
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "报表 ›",
                        fontSize = 12.sp,
                        color = Blue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onNav(Route.Report()) }
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
                Spacer(Modifier.height(11.dp))
                Row(Modifier.fillMaxWidth()) {
                    BigKV("卖气", "¥${money2(rep.saleTotal)}", InkDark, Modifier.weight(1f),
                        onClick = { moneyKind = 1 })
                    BigKV("结余", moneyNeg(cashNet),
                        if (cashNet < -0.001) Warn else Ok, Modifier.weight(1f), TextAlign.Center,
                        onClick = { moneyKind = 2 })
                    BigKV("挂账未结", "¥${money2(rep.debtTotal)}",
                        if (rep.debtTotal > 0.001) Warn else InkDark, Modifier.weight(1f),
                        TextAlign.End, onClick = { moneyKind = 3 })
                }
                if (cashSpent > 0.001 || bottleNet > 0.001 || bottleNet < -0.001) {
                    Spacer(Modifier.height(5.dp))
                    // 把加减写出来，不然「结余」跟卖气差一截，看着像算错了
                    Text(
                        "收进 ¥${money2(cashIn)}" +
                            (if (bottleNet > 0.001) " + 瓶进出 ¥${money2(bottleNet)}"
                            else if (bottleNet < -0.001) " − 瓶进出 ¥${money2(-bottleNet)}" else "") +
                            (if (rep.cashOut > 0.001) " − 开销 ¥${money2(rep.cashOut)}" else "") +
                            (if (rep.fillPaid > 0.001) " − 已付气站 ¥${money2(rep.fillPaid)}" else ""),
                        fontSize = 10.sp,
                        color = Sub,
                        lineHeight = 14.sp,
                        style = TNUM
                    )
                }
                Spacer(Modifier.height(7.dp))
                Text(
                    // 各收款方式在下面「今日收款构成」里已经有明细，这行只说单量、卖出去的瓶数和瓶种
                    "${rep.billCount} 单 · 卖出 ${rep.soldQty} 只" +
                        if (rep.soldMix.isNotBlank()) "（${rep.soldMix}）" else "",
                    fontSize = 11.sp,
                    color = Sub,
                    lineHeight = 16.sp
                )
                // 预售单只收了钱、气还没送：钱进了抽屉但不算卖气，这里单独说一句
                if (prepaidCnt > 0) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "另有 $prepaidCnt 单预售 ¥${money2(prepaidSum)} 已收款（这笔钱已算进上面的结余），气还没送，不计卖气",
                        fontSize = 10.sp,
                        color = Warn,
                        lineHeight = 14.sp
                    )
                }
                if (!isToday) {
                    Spacer(Modifier.height(3.dp))
                    // 卖气/结余/充气都是那一天的，库存和欠款余额没有历史快照，只能是现在的数
                    Text(
                        "卖气和结余是这天的；库存、欠瓶、挂账未结显示的是现在的数。",
                        fontSize = 9.5.sp,
                        color = Sub.copy(alpha = 0.85f),
                        lineHeight = 14.sp
                    )
                }
                Spacer(Modifier.height(10.dp))
                Divider()
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    SmallKV("满瓶库存", "${rep.fullLeft}", Blue, Modifier.weight(1f))
                    SmallKV("空瓶待充", "${rep.emptyLeft}", InkDark, Modifier.weight(1f), TextAlign.Center)
                    SmallKV("客户欠瓶", "${rep.atCustomer}", InkDark, Modifier.weight(1f), TextAlign.Center)
                    Text(
                        "结存 ›",
                        fontSize = 11.5.sp,
                        color = Blue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onNav(Route.Stock) }
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
                if (stock.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { stockDetail = true }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            stock.joinToString("　") {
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
                        StockDetailDialog(stock) { stockDetail = false }
                    }
                }
                if (rep.fillAmount > 0 || rep.fillCredit > 0) {
                    Spacer(Modifier.height(10.dp))
                    Divider()
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        SmallKV("充气费", "¥${money2(rep.fillAmount)}", Violet,
                            onClick = { moneyKind = 4 })
                        SmallKV("已付气站", "¥${money2(rep.fillPaid)}", Ok,
                            onClick = { moneyKind = 5 })
                        SmallKV("欠气站", "¥${money2(rep.fillCredit)}",
                            if (rep.fillCredit > 0) Warn else InkDark,
                            onClick = { moneyKind = 6 })
                    }
                }

                // 今天的瓶进出：买/退 加库存花钱，押/卖 减库存收钱
                val flow = rep.bottleFlow
                if (!flow.isEmpty) {
                    Spacer(Modifier.height(10.dp))
                    Divider()
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("瓶进出", fontSize = 11.5.sp, color = Sub)
                        Spacer(Modifier.weight(1f))
                        Text(
                            "净 ${if (flow.net >= 0) "+" else "−"}¥${money2(kotlin.math.abs(flow.net))}",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = when {
                                flow.net > 0.001 -> Ok
                                flow.net < -0.001 -> Warn
                                else -> Sub
                            },
                            style = TNUM
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    // 按瓶种分开写，大瓶一行、小瓶一行，免得看不出动的是哪种
                    if (flow.types.isEmpty()) {
                        Text(
                            bottleFlowText(flow),
                            fontSize = 11.sp,
                            color = Ink2,
                            lineHeight = 16.sp,
                            style = TNUM
                        )
                    } else {
                        flow.types.forEach { ft ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    ft.typeName,
                                    fontSize = 11.sp,
                                    color = Sub,
                                    lineHeight = 16.sp,
                                    modifier = Modifier.width(34.dp)
                                )
                                Text(
                                    bottleFlowText(ft),
                                    fontSize = 11.sp,
                                    color = Ink2,
                                    lineHeight = 16.sp,
                                    style = TNUM,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text("瓶的钱也进结余：买瓶退瓶是花出去，押瓶卖断是收进来", fontSize = 10.sp, color = Sub)
                }
            }

            // 收款构成：开单现收按方式拆开，收回欠款单列一格；
            // 这两块加起来才是「收进」，别把收回的旧账再并进现金/微信里算两遍
            PayMixCard(
                cash = rep.cash,
                wechat = rep.wechat,
                alipay = rep.alipay,
                repay = rep.repayTotal,
                title = "${statWord}收款构成",
                dayWord = statDayText,
                // 结余扣了开销和气站，这里的合计是毛收，别让人以为两边对不上
                hint = if (cashSpent > 0.001) "这里按收到的钱算（毛收）；上面「结余」再扣掉开销和付给气站的。" else ""
            )

            if (recent.isNotEmpty()) {
                SectionTitle("最近开单", "全部 ›", onRight = { onNav(Route.Report("开单")) })
                // 固定一块区域内部滚动：默认露出最近 5 单，往上翻看更早的；
                // 这块的滚动位置不往组合外面存，从别的页面退回工作台时自动回到最上面，
                // 先看到最新那几单，不用再手动滑回去
                val recentState = remember { LazyListState(0, 0) }
                LazyColumn(
                    state = recentState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(RecentListH),
                    verticalArrangement = Arrangement.spacedBy(RecentRowGap)
                ) {
                    items(recent, key = { it.id }) { b ->
                        // 行高固定成两行字，正好 5 行塞满这块窗口；额外收费挤到第二行末尾，
                        // 行高就不会一会儿高一会儿低，窗口里也不会露出半行
                        CardBox(
                            pad = 12.dp,
                            modifier = Modifier.height(RecentRowH),
                            onClick = { onNav(Route.Detail(b.customerId)) }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        b.customerName,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${dayTime(b.ts)}　${if (b.delivered) "" else "未送气 · "}${b.summary}" +
                                            if (b.extra > 0.001) {
                                                "　另收 ¥${money2(b.extra)}" +
                                                    if (b.extraText.isNotBlank()) "（${b.extraText}）" else ""
                                            } else "",
                                        fontSize = 11.5.sp,
                                        color = Sub,
                                        lineHeight = 16.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("¥${money2(b.total)}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    when {
                                        b.credit <= 0.001 && b.over > 0.001 -> Text(
                                            "多收 ¥${money2(b.over)}",
                                            fontSize = 11.sp,
                                            color = Warn
                                        )
                                        b.credit <= 0.001 -> Text("已现结", fontSize = 11.sp, color = Ok)
                                        b.settled -> Text("已收清", fontSize = 11.sp, color = Ok)
                                        else -> Text(
                                            "还欠 ¥${money2(b.remain)}",
                                            fontSize = 11.sp,
                                            color = Warn
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // 来电记录：每通来电的号码和当时欠款都留在这，点进去看全部。
            // 卡片常驻（开关没开、还没记录也留一行），不然关着的时候找不到查询入口
            val callStat = query(DataRev.v, CallWatch.rev) { Repo.callLogStat() }
                ?: CallLogStat(0, 0, 0)
            val callRecent = query(DataRev.v, CallWatch.rev) { Repo.callLogs("", 0, 2) }
            run {
                SectionTitle(
                    "来电记录",
                    if (callStat.today > 0) "今天 ${callStat.today} 通 · 全部 ›" else "全部 ›",
                    onRight = { onNav(Route.CallLog) }
                )
                CardBox(onClick = { onNav(Route.CallLog) }) {
                    val rows = callRecent.orEmpty()
                    if (rows.isEmpty()) {
                        Text(
                            if (callOn) "还没有来电。客户打进来会自动记下号码和当时的欠款、欠瓶。"
                            else "来电识别没开，暂时不会记。点右上角的「☎」可以打开。",
                            fontSize = 11.5.sp,
                            color = Sub,
                            lineHeight = 16.sp
                        )
                    } else {
                        rows.forEachIndexed { i, r ->
                            if (i > 0) Spacer(Modifier.height(8.dp))
                            // 老客户那一行点一下直接进他的客户页，陌生号码点了进记录页看全部
                            val cid = r.customerId
                            val direct = r.known && cid != null && cid > 0L
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        if (direct) onNav(Route.Detail(cid))
                                        else onNav(Route.CallLog)
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (r.known && r.name.isNotBlank()) r.name else r.number,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        color = if (r.known) InkDark else Ink2
                                    )
                                    Text(
                                        buildString {
                                            if (r.known && r.number.isNotBlank()) {
                                                append(r.number)
                                                append("　")
                                            }
                                            append(dayTime(r.ts))
                                        },
                                        fontSize = 11.sp,
                                        color = Sub,
                                        maxLines = 1
                                    )
                                }
                                Text(
                                    when {
                                        !r.known -> "陌生号码"
                                        r.debt > 0.001 -> "欠 ¥${money2(r.debt)}"
                                        r.bottles > 0 -> "欠瓶 ${r.bottles} 只"
                                        else -> "已结清"
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = if (r.known) FontWeight.Bold else FontWeight.Normal,
                                    color = when {
                                        !r.known -> Sub
                                        r.debt > 0.001 -> Warn
                                        r.bottles > 0 -> Violet
                                        else -> Ok
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Text(
                "数据都存在本机，换手机前记得导出备份 ›",
                fontSize = 10.5.sp,
                color = Sub,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onNav(Route.Backup) }
                    .padding(top = 6.dp, bottom = 2.dp),
                textAlign = TextAlign.Center
            )
            Text(
                "作者：星曦向荣　zhangheng_0805@163.com　v${BuildConfig.VERSION_NAME}",
                fontSize = 10.sp,
                color = Sub.copy(alpha = 0.75f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 6.dp),
                textAlign = TextAlign.Center
            )
        }
    }
        if (moneyKind != 0) {
            MoneySourceDialog(moneyKind, rep, statDay, isToday) { moneyKind = 0 }
        }
        if (pickDay) {
            DayPickDialog(
                title = "看哪一天的统计",
                init = statDay,
                onPick = { statDay = it; pickDay = false }
            ) { pickDay = false }
        }
        BackToTopButton(
            homeScroll,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
        )
    }
}

/** 直接跳到系统拨号界面，把号码带过去（不自动拨出，避免通话权限）。 */
internal fun dial(ctx: android.content.Context, number: String) {
    try {
        val uri = android.net.Uri.parse("tel:" + android.net.Uri.encode(number.trim()))
        ctx.startActivity(
            android.content.Intent(android.content.Intent.ACTION_DIAL, uri)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: Exception) {
        android.widget.Toast.makeText(ctx, "这台机器没有拨号界面", android.widget.Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun QuickBtn(
    icon: String,
    title: String,
    color: Color,
    bg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .border(0.9.dp, CardLine, RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(bg),
            contentAlignment = Alignment.Center
        ) {
            Text(icon, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = color)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            title,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            color = InkDark,
            maxLines = 1
        )
    }
}

/** 统计头部的前一天 / 后一天小圆钮，点击区域 26dp，手指好按 */
@Composable
private fun DayStepBtn(txt: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(26.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(Color(0xFFF1F3F7))
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            txt,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = if (enabled) Blue else Sub.copy(alpha = 0.3f)
        )
    }
}

@Composable
private fun BigKV(
    key: String,
    value: String,
    valueColor: Color = InkDark,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Start,
    /** 给了就整格可点，标题后面带一个蓝色小箭头，看得出能点开看来源 */
    onClick: (() -> Unit)? = null
) {
    val hAlign = when (align) {
        TextAlign.End -> Alignment.End
        TextAlign.Center -> Alignment.CenterHorizontally
        else -> Alignment.Start
    }
    Column(
        modifier
            .then(
                if (onClick == null) Modifier
                else Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onClick() }
            ),
        horizontalAlignment = hAlign
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(key, fontSize = 11.sp, color = Sub)
            if (onClick != null) Text(" ›", fontSize = 11.sp, color = Blue)
        }
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            style = TNUM,
            maxLines = 1
        )
    }
}

@Composable
private fun SmallKV(
    key: String,
    value: String,
    valueColor: Color = InkDark,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Start,
    /** 给了就整格可点，跟上面的大金额一样带小箭头 */
    onClick: (() -> Unit)? = null
) {
    Column(
        modifier
            .then(
                if (onClick == null) Modifier
                else Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onClick() }
            ),
        horizontalAlignment = when (align) {
            TextAlign.End -> Alignment.End
            TextAlign.Center -> Alignment.CenterHorizontally
            else -> Alignment.Start
        }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(key, fontSize = 10.5.sp, color = Sub, maxLines = 1)
            if (onClick != null) Text(" ›", fontSize = 10.5.sp, color = Blue)
        }
        Spacer(Modifier.height(1.dp))
        Text(
            value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            style = TNUM,
            maxLines = 1
        )
    }
}

/** 首页金额点开后的来源数据：卖气看单、结余看收款笔、未结看欠款客户、充气看气站记录 */
private data class MoneySource(
    val bills: List<BillRow> = emptyList(),
    /** 卖气明细里额外列一笔：这天收钱、但还没送气的预售单（按收款日算，跟上面按送气日查的主列表分开） */
    val prepaid: List<BillRow> = emptyList(),
    val repays: List<RepayFlow> = emptyList(),
    val debtors: List<CustomerBrief> = emptyList(),
    val fills: List<FillRow> = emptyList(),
    /** 记账单里这天记的开销，结余明细里逐笔列出来 */
    val cashOuts: List<CashOut> = emptyList()
)

/** kind：1 卖气、2 结余、3 挂账未结；day 是统计的那天 0 点，isToday 只影响几句措辞 */
@Composable
private fun MoneySourceDialog(
    kind: Int,
    rep: DayReport,
    day: Long,
    isToday: Boolean,
    onDismiss: () -> Unit
) {
    val start = remember(day) { day }
    val dayEnd = start + 86400000L
    // 明细可能上百行，放 IO 线程查，弹窗先出「查一下…」，点开不卡
    val d = query(DataRev.v, kind, start) {
        when (kind) {
            3 -> MoneySource(debtors = Repo.customers("").filter { it.debt > 0.001 })
            4, 5, 6 -> MoneySource(fills = Repo.fills(200, start, dayEnd))
            else -> MoneySource(
                // 卖气看的是「这天送出去几只」，所以按送气日查；结余那档要的是钱，按收款日查
                bills = Repo.bills(null, 300, start, dayEnd, byDelivery = kind == 1),
                prepaid = if (kind == 1) Repo.bills(null, 100, start, dayEnd)
                    .filter { !it.delivered } else emptyList(),
                repays = Repo.repaysBetween(start, dayEnd),
                // 结余要扣开销和付气站的钱，明细一起带出来，省得点开再等一次
                fills = Repo.fills(200, start, dayEnd),
                cashOuts = Repo.cashOutsBetween(start, dayEnd)
            )
        }
    }
    val title = when (kind) {
        1 -> "卖气"
        2 -> "结余"
        3 -> "挂账未结"
        4 -> "充气费"
        5 -> "已付气站"
        else -> "欠气站"
    }
    val total = when (kind) {
        1 -> rep.saleTotal
        // 结余是净额：收进来的减掉开销和付给气站的，标题跟首页那个数保持一致
        2 -> rep.cash + rep.wechat + rep.alipay + rep.repayTotal + rep.bottleFlow.net -
            rep.cashOut - rep.fillPaid
        3 -> rep.debtTotal
        4 -> rep.fillAmount
        5 -> rep.fillPaid
        else -> rep.fillCredit
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            // 结余可能是负数（这天付气站多、卖得少），写成 −¥500.00 更顺眼
            Text(
                if (kind == 2) "$title ${moneyNeg(total)}" else "$title ¥${money2(total)}",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            val data = d
            if (data == null) {
                Text("查一下…", fontSize = 12.sp, color = Sub)
            } else {
                Column(
                    Modifier
                        .heightIn(max = 430.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    when (kind) {
                        1 -> SaleSourceBody(data, rep, isToday)
                        2 -> CashSourceBody(data, rep, isToday)
                        3 -> DebtSourceBody(data, rep, isToday)
                        else -> ChargeSourceBody(data, kind, isToday)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } }
    )
}

/** 弹窗顶部的小统计：标签小字、金额加粗，一行塞三个 */
@Composable
private fun SumCell(label: String, value: String, tint: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, fontSize = 10.sp, color = Sub)
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = tint, style = TNUM)
    }
}

@Composable
private fun SaleSourceBody(d: MoneySource, rep: DayReport, isToday: Boolean) {    // 应收 = 这天送出去的气合计（按送气日算，预售单隔天补送的算在送气那天）；
    // 未结 = 这些单现在还欠着的钱；实收按「应收 − 未结」算，
    // 这样三栏一定对得上，也把「开单时挂账、后来在收款里补收」的单算进去。
    // 预售单（这天收了钱、气还没送）不算卖气，单独在下面点一下，别让它把三栏搅乱
    val sold = d.bills.filter { it.delivered }
    val pre = d.prepaid.ifEmpty { d.bills.filter { !it.delivered } }
    val sum = rep.saleTotal
    val open = sold.filter { !it.settled }.sumOf { it.remain }
    val got = (sum - open).coerceAtLeast(0.0)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SumCell("应收", "¥${money2(sum)}", InkDark, Modifier.weight(1f))
        SumCell("实收", "¥${money2(got)}", Ok, Modifier.weight(1f))
        SumCell("未结", "¥${money2(open)}", if (open > 0.001) Warn else InkDark, Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
    Divider()
    Spacer(Modifier.height(8.dp))
    Text(
        (if (isToday) "今天" else "这天") +
            " 送气 ${sold.size} 单，按单把总额加起来；额外收费、押瓶押金都算在里面。" +
            "隔天才补送的预售单算在送气那天。",
        fontSize = 11.sp,
        color = Sub,
        lineHeight = 16.sp
    )
    if (pre.isNotEmpty()) {
        Text(
            "另有 ${pre.size} 单预售 ¥${money2(pre.sumOf { it.total })} 这天只收了钱、气还没送，" +
                "不计卖气（送气那天再算进去）；钱已经算在这天的结余里。",
            fontSize = 10.5.sp,
            color = Warn,
            lineHeight = 15.sp
        )
    }
    Text(
        "「现结」是开单当场付的；「已收清」是开单时挂账、后来在收款里收掉的，下面会带上后收的金额。",
        fontSize = 10.5.sp,
        color = Sub,
        lineHeight = 15.sp
    )
    sold.take(60).forEach { b ->
        Spacer(Modifier.height(7.dp))
        Divider()
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(b.customerName, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                Text(
                    // 隔天补送的预售单，时间写送气那一刻的钟点，再看日期才不会以为记错天
                    "${timeOnly(if (b.deliveredAt > 0) b.deliveredAt else b.ts)}　" +
                        "${if (b.delivered) "" else "未送气 · "}${b.summary}" +
                        if (b.extra > 0.001) "　另收 ¥${money2(b.extra)}" else "",
                    fontSize = 10.5.sp,
                    color = if (b.delivered) Sub else Warn,
                    lineHeight = 15.sp
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("¥${money2(b.total)}", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                when {
                    // 实收比合计多：这单金额记歪了，比「现结」更要看得见
                    b.credit <= 0.001 && b.over > 0.001 -> Text(
                        "多收 ¥${money2(b.over)}",
                        fontSize = 10.5.sp,
                        color = Warn
                    )
                    b.credit <= 0.001 -> Text("现结", fontSize = 10.5.sp, color = Ok)
                    // 开单时挂账、后来在收款里收掉的，别只写「已结清」：
                    // 用户记得这张是挂账单，看到"结清"会以为记错了
                    b.settled -> {
                        Text("已收清", fontSize = 10.5.sp, color = Ok)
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
                    else -> Text("这单欠 ¥${money2(b.remain)}", fontSize = 10.5.sp, color = Warn)
                }
                // 钱清了不等于瓶回来了：这单还欠几只空瓶，跟单子一起标出来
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
    if (d.bills.size > 60) {
        Spacer(Modifier.height(8.dp))
        Text("只列最近 60 单，其余到报表里看。", fontSize = 10.5.sp, color = Sub)
    }
}

@Composable
private fun CashSourceBody(d: MoneySource, rep: DayReport, isToday: Boolean) {
    val saleIn = rep.cash + rep.wechat + rep.alipay
    val fl = rep.bottleFlow
    val inTotal = saleIn + rep.repayTotal + fl.takeIn
    val outTotal = rep.cashOut + rep.fillPaid + fl.payOut
    val net = inTotal - outTotal
    val word = if (isToday) "今天" else "这天"

    Text(
        "结余 = $word 收到的钱 − $word 花出去的钱；挂账的钱还没到手，不算在这里。",
        fontSize = 10.5.sp,
        color = Sub,
        lineHeight = 15.sp
    )
    // 预售单最容易被误会成「没算钱」：钱在开单那天就进了抽屉，送气那天只多卖气、不再收一次
    Text(
        "预售单（钱先收、气后送）收的钱记在开单这天的「开单现收」里；真送气那天只加卖气，不会再重复收一次钱。",
        fontSize = 10.5.sp,
        color = Sub,
        lineHeight = 15.sp,
        modifier = Modifier.padding(top = 4.dp)
    )

    // ① 收进来的：卖气现收、收回的旧账、押瓶卖瓶各一块
    LedgerGroup("收款", inTotal, Ok, OkSoft, negate = false) {
        LedgerHead(
            "开单现收",
            "现金 ¥${money2(rep.cash)}　微信 ¥${money2(rep.wechat)}　支付宝 ¥${money2(rep.alipay)}",
            saleIn, Ok
        )
        LedgerHead(
            "收回的旧账",
            "${d.repays.size} 笔 · 现金 ¥${money2(rep.repayCash)}　微信 ¥${money2(rep.repayWechat)}　" +
                "支付宝 ¥${money2(rep.repayAlipay)}",
            rep.repayTotal, Ok
        )
        d.repays.take(60).forEach { r ->
            LedgerItem(
                timeOnly(r.ts),
                r.customerName + "　" + (if (r.way.isBlank()) "没记方式" else r.way) +
                    if (r.billId > 0L) " · 销单" else " · 冲总欠款",
                r.amount, Ok
            )
        }
        if (fl.takeIn > 0.001) {
            LedgerHead("押瓶 / 卖瓶", "押金和卖断的钱", fl.takeIn, Ok)
            fl.types.filter { it.takeIn > 0.001 }.forEach { ft ->
                LedgerItem(
                    "",
                    ft.typeName + "　" + buildList {
                        if (ft.depositQty > 0) add("押 ${ft.depositQty} 只 ¥${money2(ft.depositAmount)}")
                        if (ft.sellQty > 0) add("卖 ${ft.sellQty} 只 ¥${money2(ft.sellAmount)}")
                    }.joinToString("　"),
                    ft.takeIn, Ok
                )
            }
        }
    }

    // ② 花出去的：记账单开销、付气站、买瓶退瓶
    if (outTotal > 0.001) {
        LedgerGroup("支出", outTotal, Warn, WarnSoft, negate = true) {
            if (rep.cashOut > 0.001) {
                LedgerHead("记账单开销", "买烟、加油、修车这类", rep.cashOut, Warn)
                d.cashOuts.take(60).forEach { o ->
                    LedgerItem(timeOnly(o.ts), o.note.ifBlank { "没写用途" }, o.amount, Warn)
                }
            }
            if (rep.fillPaid > 0.001) {
                LedgerHead("付给气站", "当场结掉的，欠气站的不算", rep.fillPaid, Warn)
                d.fills.filter { it.paid > 0.001 }.take(60).forEach { f ->
                    LedgerItem(
                        timeOnly(f.ts),
                        buildString {
                            append(f.station.ifBlank { "没记气站" })
                            if (f.items.isNotBlank()) append("　").append(f.items)
                            if (f.paid < f.amount - 0.001) {
                                append("　付 ${money2(f.paid)} / 共 ${money2(f.amount)}")
                            }
                        },
                        f.paid, Warn
                    )
                }
            }
            if (fl.payOut > 0.001) {
                LedgerHead("买瓶 / 退瓶", "钱花在瓶子上", fl.payOut, Warn)
                fl.types.filter { it.payOut > 0.001 }.forEach { ft ->
                    LedgerItem(
                        "",
                        ft.typeName + "　" + buildList {
                            if (ft.buyQty > 0) add("买 ${ft.buyQty} 只 ¥${money2(ft.buyAmount)}")
                            if (ft.backQty > 0) add("退 ${ft.backQty} 只 ¥${money2(ft.backAmount)}")
                        }.joinToString("　"),
                        ft.payOut, Warn
                    )
                }
            }
        }
    }

    // ③ 结论单独一条，别跟明细混在一起
    Spacer(Modifier.height(12.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (net < -0.001) DangerSoft else BlueSoft)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "收款 ¥${money2(inTotal)} − 支出 ¥${money2(outTotal)}",
                fontSize = 10.5.sp,
                color = Sub,
                style = TNUM
            )
            Text("$word 实际到手", fontSize = 10.sp, color = Sub)
        }
        Text(
            "结余 ${moneyNeg(net)}",
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = if (net < -0.001) Warn else Ok,
            style = TNUM
        )
    }
    Spacer(Modifier.height(8.dp))
    Text(
        "按单看每单当场收了多少：点「卖气」；要按天、按月看：报表 › 概览。",
        fontSize = 10.sp,
        color = Sub,
        lineHeight = 14.sp
    )
}

/** 弹窗里的一大块：带浅底色的标题行（含合计），下面接这一块的明细 */
@Composable
private fun LedgerGroup(
    title: String,
    total: Double,
    color: Color,
    soft: Color,
    negate: Boolean,
    content: @Composable () -> Unit
) {
    Spacer(Modifier.height(11.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(soft)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color)
        Spacer(Modifier.weight(1f))
        Text(
            (if (negate) "−¥" else "¥") + money2(total),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = color,
            style = TNUM
        )
    }
    Spacer(Modifier.height(3.dp))
    Column(Modifier.fillMaxWidth()) { content() }
}

/** 一块里的小标题：名目 + 一句说明 + 这一项的合计 */
@Composable
private fun LedgerHead(name: String, hint: String, amount: Double, color: Color) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = InkDark)
            if (hint.isNotBlank()) Text(hint, fontSize = 10.sp, color = Sub, lineHeight = 14.sp)
        }
        Text(
            "¥${money2(amount)}",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = color,
            style = TNUM
        )
    }
}

/** 小标题下面的一条明细：缩进一层，左边小圆点、时间，右边金额 */
@Composable
private fun LedgerItem(time: String, text: String, amount: Double, color: Color) {
    Row(
        Modifier.fillMaxWidth().padding(start = 6.dp, top = 3.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            Modifier
                .padding(top = 5.dp, end = 6.dp)
                .size(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color.copy(alpha = 0.45f))
        )
        if (time.isNotBlank()) {
            Text(time, fontSize = 10.sp, color = Sub, modifier = Modifier.width(38.dp), style = TNUM)
        }
        Text(text, fontSize = 10.5.sp, color = Ink2, lineHeight = 15.sp, modifier = Modifier.weight(1f))
        Text("¥${money2(amount)}", fontSize = 10.5.sp, color = color, style = TNUM)
    }
}

@Composable
private fun ChargeSourceBody(d: MoneySource, kind: Int, isToday: Boolean) {
    val sumAmount = d.fills.sumOf { it.amount }
    val sumPaid = d.fills.sumOf { it.paid }
    val sumCredit = d.fills.sumOf { it.credit }
    Text(
        (if (isToday) "今天" else "这天") + "充了 ${d.fills.size} 次气：" +
            "气站要 ¥${money2(sumAmount)}，当场付了 ¥${money2(sumPaid)}，" +
            "剩下 ¥${money2(sumCredit)} 挂在欠气站。",
        fontSize = 11.sp,
        color = Sub,
        lineHeight = 16.sp
    )
    if (d.fills.isEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text("这一天没去气站。", fontSize = 12.sp, color = Sub)
        return
    }
    d.fills.take(60).forEach { f ->
        Spacer(Modifier.height(7.dp))
        Divider()
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    f.station.ifBlank { "没写气站" },
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "${timeOnly(f.ts)}" +
                        (if (f.items.isNotBlank()) "　${f.items}" else "") +
                        (if (f.note.isNotBlank()) "　${f.note}" else ""),
                    fontSize = 10.5.sp,
                    color = Sub,
                    lineHeight = 15.sp
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                // 点哪一栏就突出哪一栏：充气费看总额，已付看现付，欠气站看还欠的
                val (v, c) = when (kind) {
                    4 -> f.amount to Violet
                    5 -> f.paid to Ok
                    else -> f.credit to if (f.credit > 0.001) Warn else InkDark
                }
                Text("¥${money2(v)}", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c)
                Text(
                    "已付 ¥${money(f.paid)} · 欠 ¥${money(f.credit)}",
                    fontSize = 9.5.sp,
                    color = Sub,
                    lineHeight = 13.sp
                )
            }
        }
    }
    if (d.fills.size > 60) {
        Spacer(Modifier.height(8.dp))
        Text("只列最近 60 次，其余到报表 › 充气里看。", fontSize = 10.5.sp, color = Sub)
    }
    Spacer(Modifier.height(10.dp))
    Text(
        "充气费是气站算的总价；已付是当场结给气站的；欠气站是还没付的那部分。",
        fontSize = 10.5.sp,
        color = Sub,
        lineHeight = 15.sp
    )
}

@Composable
private fun DebtSourceBody(d: MoneySource, rep: DayReport, isToday: Boolean) {
    Text(
        "这是所有客户手上还没结清的合计，不只看这一天；" +
            (if (isToday) "今天" else "这天") + "新挂账 ¥${money2(rep.newCredit)}。",
        fontSize = 11.sp,
        color = Sub,
        lineHeight = 16.sp
    )
    if (d.debtors.isEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text("没有欠款客户。", fontSize = 12.sp, color = Ok)
        return
    }
    Spacer(Modifier.height(4.dp))
    d.debtors.take(60).forEach { c ->
        Row(Modifier.fillMaxWidth().padding(top = 7.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(c.name, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                if (c.bottles > 0) {
                    Text("还欠 ${c.bottles} 只瓶", fontSize = 10.sp, color = Sub)
                }
            }
            Text(
                "¥${money2(c.debt)}",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = Warn,
                style = TNUM
            )
        }
    }
    if (d.debtors.size > 60) {
        Spacer(Modifier.height(8.dp))
        Text("只列欠得最多的 60 户，其余在客户页看。", fontSize = 10.5.sp, color = Sub)
    }
}
