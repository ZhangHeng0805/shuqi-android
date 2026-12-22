package cn.zhangheng.shuqi.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import cn.zhangheng.shuqi.BuildConfig
import cn.zhangheng.shuqi.data.AddrInput
import cn.zhangheng.shuqi.data.BillRow
import cn.zhangheng.shuqi.data.BottleType
import cn.zhangheng.shuqi.data.CustStats
import cn.zhangheng.shuqi.data.CustomerBrief
import cn.zhangheng.shuqi.data.CustomerDetail
import cn.zhangheng.shuqi.data.RepayRow
import cn.zhangheng.shuqi.data.Repo
import cn.zhangheng.shuqi.data.ReturnRow
import cn.zhangheng.shuqi.util.CallWatch
import cn.zhangheng.shuqi.util.Contacts
import cn.zhangheng.shuqi.util.Loc
import cn.zhangheng.shuqi.util.Pinyin
import kotlinx.coroutines.launch
import java.text.Collator
import java.util.Locale

/**
 * 工作台和客户列表的滚动位置、客户搜索词放在组合外面。
 * 这样点进客户详情、开单页再退回来，还停在刚才那一页，不会跳回顶部。
 */
class HomeUi {
    val scroll = ScrollState(0)
}

class CustomersUi {
    val q = mutableStateOf("")
    val listState = LazyListState(0, 0)
}

@Composable
fun HomeScreen(onNav: (Route) -> Unit, ui: HomeUi = remember { HomeUi() }) {
    val rep = remember(DataRev.v) { Repo.report() }
    val stock = remember(DataRev.v) { Repo.stock() }
    val recent = remember(DataRev.v) { Repo.bills(null, 3) }
    // 客户数只要一个数字，别再跑一遍整张客户列表的重查询（以前这里每帧都在查库）
    val custCount = remember(DataRev.v) { Repo.customerCount() }
    val ctx = LocalContext.current
    var stockDetail by remember { mutableStateOf(false) }

    // 来电识别开关：只监听来电号码，不读通话内容
    var callOn by remember { mutableStateOf(CallWatch.isOn()) }
    fun callPerms(): Array<String> {
        val l = mutableListOf(
            android.Manifest.permission.READ_PHONE_STATE,
            android.Manifest.permission.READ_CALL_LOG
        )
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            l += android.Manifest.permission.POST_NOTIFICATIONS
        }
        return l.toTypedArray()
    }

    fun hasCallPerms(): Boolean = callPerms().all {
        ContextCompat.checkSelfPermission(ctx, it) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    val callPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasCallPerms() && CallWatch.start(ctx)) {
            callOn = true
            android.widget.Toast.makeText(ctx, "来电识别已开启", android.widget.Toast.LENGTH_SHORT).show()
        } else {
            callOn = false
            android.widget.Toast.makeText(
                ctx, "没给权限，来电识别开不了（需要电话和通知权限）",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    // 进首页时权限都在就自动接着监听
    LaunchedEffect(Unit) {
        if (hasCallPerms() && !CallWatch.isOn()) {
            if (CallWatch.start(ctx)) callOn = true
        }
    }

    val homeScroll = ui.scroll
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(homeScroll)
    ) {
        AppBar(
            title = "送气助手",
            subtitle = todayLabel(),
            action = "瓶种",
            onAction = { onNav(Route.Types) }
        )

        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {

            // 快捷入口：收在最上面一排，不再占着屏幕中间
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                QuickBtn("＋", "开单", "记账", Blue, BlueSoft, Modifier.weight(1f)) {
                    onNav(Route.Pick)
                }
                QuickBtn("气", "充气", "去气站", Violet, VioletSoft, Modifier.weight(1f)) {
                    onNav(Route.Fill)
                }
                QuickBtn(
                    "户", "客户", "${custCount} 户", Ok, OkSoft, Modifier.weight(1f)
                ) { onNav(Route.Customers) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                QuickBtn("瓶", "库存", "${stock.size} 种", Warn, WarnSoft, Modifier.weight(1f)) {
                    onNav(Route.Stock)
                }
                QuickBtn("账", "记账单", "手里·开销", Ok, OkSoft, Modifier.weight(1f)) {
                    onNav(Route.Cash)
                }
                QuickBtn("备", "备份", "与同步", Ink2, Color(0xFFF1F3F7), Modifier.weight(1f)) {
                    onNav(Route.Backup)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                QuickBtn(
                    if (callOn) "✓" else "☎",
                    "来电识别",
                    if (callOn) "已开启" else "未开启",
                    if (callOn) Ok else Ink2,
                    if (callOn) OkSoft else Color(0xFFF1F3F7),
                    Modifier.weight(1f)
                ) {
                    if (callOn) {
                        CallWatch.stop(ctx)
                        callOn = false
                        android.widget.Toast.makeText(
                            ctx, "来电识别已关闭", android.widget.Toast.LENGTH_SHORT
                        ).show()
                    } else if (hasCallPerms()) {
                        if (CallWatch.start(ctx)) {
                            callOn = true
                            android.widget.Toast.makeText(
                                ctx, "来电识别已开启", android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        callPerm.launch(callPerms())
                    }
                }
            }

            // 欠款 / 欠瓶 提醒：放最上面，开门先看见
            if (rep.debtTotal > 0 || rep.atCustomer > 0) {
                CardBox(onClick = { onNav(Route.Customers) }) {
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
                    Text("今日统计", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = InkDark)
                    Spacer(Modifier.width(6.dp))
                    Text(todayLabel(), fontSize = 10.5.sp, color = Sub)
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
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    BigKV("卖气", "¥${money2(rep.saleTotal)}", InkDark)
                    BigKV(
                        "实收",
                        "¥${money2(rep.cash + rep.wechat + rep.alipay + rep.repayTotal)}",
                        Ok
                    )
                    BigKV(
                        "挂账未结",
                        "¥${money2(rep.debtTotal)}",
                        if (rep.debtTotal > 0.001) Warn else InkDark
                    )
                }
                Spacer(Modifier.height(7.dp))
                Text(
                    "${rep.billCount} 单 · 卖出 ${rep.soldQty} 只 · 收回欠款 ¥${money2(rep.repayTotal)}",
                    fontSize = 11.sp,
                    color = Sub
                )
                Spacer(Modifier.height(10.dp))
                Divider()
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SmallKV("现金", "¥${money2(rep.cash)}")
                    SmallKV("微信", "¥${money2(rep.wechat)}")
                    SmallKV("支付宝", "¥${money2(rep.alipay)}")
                    SmallKV("收回", "¥${money2(rep.repayTotal)}", Ok)
                }
                Spacer(Modifier.height(10.dp))
                Divider()
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    SmallKV("满瓶库存", "${rep.fullLeft}", Blue)
                    SmallKV("空瓶待充", "${rep.emptyLeft}")
                    SmallKV("客户欠瓶", "${rep.atCustomer}")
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
                        SmallKV("充气费", "¥${money2(rep.fillAmount)}", Violet)
                        SmallKV("已付气站", "¥${money2(rep.fillPaid)}", Ok)
                        SmallKV("欠气站", "¥${money2(rep.fillCredit)}", if (rep.fillCredit > 0) Warn else InkDark)
                    }
                }
            }

            // 收款构成：今天钱从哪个口子进来的（7 天趋势图挪到报表页了）
            PayMixCard(
                cash = rep.cash + rep.repayCash,
                wechat = rep.wechat + rep.repayWechat,
                alipay = rep.alipay + rep.repayAlipay,
                repay = rep.repayTotal
            )

            if (recent.isNotEmpty()) {
                SectionTitle("最近开单", "全部 ›", onRight = { onNav(Route.Report("开单")) })
                recent.forEach { b ->
                    CardBox(onClick = { onNav(Route.Detail(b.customerId)) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(b.customerName, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "${dayTime(b.ts)}　${b.summary}",
                                    fontSize = 11.5.sp,
                                    color = Sub
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("¥${money2(b.total)}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                when {
                                    b.credit <= 0.001 -> Text("已现结", fontSize = 11.sp, color = Ok)
                                    b.settled -> Text("已结清", fontSize = 11.sp, color = Ok)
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
        BackToTopButton(
            homeScroll,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
        )
    }
}

/** 直接跳到系统拨号界面，把号码带过去（不自动拨出，避免通话权限）。 */
private fun dial(ctx: android.content.Context, number: String) {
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
    sub: String,
    color: Color,
    bg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .clickable { onClick() }
            .padding(vertical = 9.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(bg),
            contentAlignment = Alignment.Center
        ) {
            Text(icon, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = color)
        }
        Spacer(Modifier.height(5.dp))
        Text(
            title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = InkDark,
            maxLines = 1
        )
        Text(sub, fontSize = 9.5.sp, color = Sub, maxLines = 1)
    }
}

@Composable
private fun BigKV(key: String, value: String, valueColor: Color = InkDark) {
    Column {
        Text(key, fontSize = 11.sp, color = Sub)
        Spacer(Modifier.height(2.dp))
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = valueColor)
    }
}

@Composable
private fun SmallKV(key: String, value: String, valueColor: Color = InkDark) {
    Column {
        Text(key, fontSize = 10.5.sp, color = Sub, maxLines = 1)
        Spacer(Modifier.height(1.dp))
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = valueColor)
    }
}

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
    val openDebt = remember(list) { list.filter { it.debt > 0.001 || it.bottles != 0 } }
    val settled = remember(list) { list.filter { !(it.debt > 0.001 || it.bottles != 0) } }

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
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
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
                            "${openDebt.size} 户 · 共欠 ¥${money2(openDebt.sumOf { it.debt })}"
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
                        Hint("没找到客户，点右上角「＋新增」建一个。", Ink2, Color(0xFFF1F3F7))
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
        CardBox(onClick = { if (pickMode) onPick(c.id) else onOpen(c.id) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(BlueSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        c.name.take(1),
                        color = Blue,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (c.phone.isBlank()) "无电话" else c.phone,
                        fontSize = 11.5.sp,
                        color = Sub
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    if (c.debt > 0) {
                        Text("欠 ¥${money2(c.debt)}", fontSize = 12.sp, color = Warn, fontWeight = FontWeight.Bold)
                    } else {
                        Text("不欠款", fontSize = 11.5.sp, color = Sub)
                    }
                    if (c.bottles != 0) {
                        Text("欠瓶 ${c.bottles} 只", fontSize = 11.sp, color = Violet)
                    }
                }
            }
        }
    }
}

// ---------------- 客户新增 / 编辑 ----------------

@Composable
fun CustomerEditScreen(customerId: Long?, onSaved: (Long) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val existing = remember { customerId?.let { Repo.customer(it) } }
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    val phones = remember {
        mutableStateListOf<Pair<String, String>>().apply {
            existing?.phones?.forEach { add(it.phone to it.label) }
            if (isEmpty()) add("" to "本人")
        }
    }
    val addrs = remember {
        mutableStateListOf<AddrInput>().apply {
            existing?.addrs?.forEach { add(AddrInput(it.addr, it.label, it.lat, it.lng)) }
            if (isEmpty()) add(AddrInput("", "家"))
        }
    }
    var askExit by remember { mutableStateOf(false) }

    val startPhones = existing?.phones?.map { it.phone to it.label } ?: emptyList()
    val startAddrs = existing?.addrs?.map { AddrInput(it.addr, it.label, it.lat, it.lng) } ?: emptyList()
    val dirty = name != (existing?.name ?: "") ||
        note != (existing?.note ?: "") ||
        phones.filter { it.first.isNotBlank() } != startPhones ||
        addrs.filter { it.addr.isNotBlank() } != startAddrs
    val requestExit: () -> Unit = { if (dirty) askExit = true else onBack() }
    BackHandler { requestExit() }

    var mapFor by remember { mutableStateOf(-1) }

    // 通讯录选号：系统联系人选择器返回 uri，再读出这个人所有号码
    var contactTarget by remember { mutableStateOf(-1) }
    var contactNums by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var contactNoNum by remember { mutableStateOf(false) }
    var contactNoPerm by remember { mutableStateOf(false) }
    val contactLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickContact()
    ) { uri ->
        val idx = contactTarget
        if (uri != null && idx >= 0 && idx < phones.size) {
            val nums = Contacts.numbersOf(ctx, uri)
            when {
                nums.isEmpty() -> contactNoNum = true
                nums.size == 1 -> {
                    val (num, kind) = nums.first()
                    val curLabel = phones[idx].second
                    phones[idx] = num to (if (curLabel.isBlank()) kind else curLabel)
                    contactTarget = -1
                }
                else -> contactNums = nums
            }
        } else {
            contactTarget = -1
        }
    }
    // 没给通讯录权限时，先把权限要到手再开选择器，否则读回来一定是空的
    val contactPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) contactLauncher.launch(null) else {
            contactNoPerm = true
            contactTarget = -1
        }
    }

    if (mapFor >= 0) {
        val idx = mapFor
        val cur = addrs.getOrNull(idx)
        MapPickerScreen(
            initLat = cur?.lat,
            initLng = cur?.lng,
            initAddr = cur?.addr ?: "",
            onPick = { lat, lng, addr ->
                val old = addrs.getOrNull(idx)
                if (old != null) addrs[idx] = old.copy(addr = addr, lat = lat, lng = lng)
                mapFor = -1
            },
            onBack = { mapFor = -1 }
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = if (customerId == null) "新增客户" else "编辑客户",
            subtitle = "电话、地址都可以多条",
            back = true,
            onBack = requestExit
        )
        Box(Modifier.weight(1f)) {
        val editScroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(editScroll)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CardBox {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("客户姓名 / 店名", fontSize = 12.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（楼层、门口朝向、用气习惯…）", fontSize = 12.sp) },
                    minLines = 2,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            CardBox {
                SectionTitle("电话", "＋ 加一条", onRight = { phones.add("" to "") })
                phones.forEachIndexed { index, p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LabelField(
                            value = p.second,
                            width = 60.dp,
                            placeholder = "标签",
                            onChange = { phones[index] = p.first to it }
                        )
                        Spacer(Modifier.width(6.dp))
                        OutlinedTextField(
                            value = p.first,
                            onValueChange = { phones[index] = it to p.second },
                            keyboardOptions = kPhone,
                            placeholder = { Text("手机号", fontSize = 13.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "通讯录",
                                color = Blue,
                                fontSize = 10.5.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(BlueSoft)
                                    .clickable {
                                        contactTarget = index
                                        if (Contacts.canRead(ctx)) contactLauncher.launch(null)
                                        else contactPermLauncher.launch(android.Manifest.permission.READ_CONTACTS)
                                    }
                                    .padding(horizontal = 7.dp, vertical = 5.dp)
                            )
                            Spacer(Modifier.height(5.dp))
                            Text(
                                "删",
                                color = Sub,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { if (phones.size > 1) phones.removeAt(index) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }

            CardBox {
                SectionTitle("送气地址", "＋ 加一条", onRight = { addrs.add(AddrInput("", "家")) })
                addrs.forEachIndexed { index, a ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LabelField(
                            value = a.label,
                            width = 56.dp,
                            placeholder = "标签",
                            onChange = { addrs[index] = a.copy(label = it) }
                        )
                        Spacer(Modifier.width(6.dp))
                        OutlinedTextField(
                            value = a.addr,
                            onValueChange = { v ->
                                // 手改了文字就断掉旧坐标，免得导航到错的点
                                addrs[index] = a.copy(addr = v, lat = null, lng = null)
                            },
                            placeholder = { Text("小区 / 楼栋 / 门牌", fontSize = 13.sp) },
                            minLines = 1,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        VStack1(
                            onMap = { mapFor = index },
                            onDelete = { if (addrs.size > 1) addrs.removeAt(index) }
                        )
                    }
                    if (a.lat != null && a.lng != null) {
                        Text(
                            "坐标 " + Loc.coordText(a.lat, a.lng),
                            fontSize = 10.5.sp,
                            color = Sub,
                            modifier = Modifier.padding(top = 3.dp, start = 2.dp)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Hint("地址可以手写；点「地图选点」既能搜地名，也能用「当前位置」一键取门口坐标，选完连地址一起带回来。")
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = requestExit, modifier = Modifier.weight(1f)) { Text("取消") }
                androidx.compose.material3.Button(
                    onClick = {
                        if (name.isBlank()) return@Button
                        val id = Repo.saveCustomer(customerId, name.trim(), note, phones, addrs)
                        onSaved(id)
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(2f)
                ) { Text(if (customerId == null) "保存客户" else "保存修改") }
            }
            Spacer(Modifier.height(72.dp))
        }
        BackToTopButton(
            editScroll,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
        )
        }
    }

    if (askExit) {
        AlertDialog(
            onDismissRequest = { askExit = false },
            title = { Text("还没保存", fontSize = 16.sp) },
            text = { Text("刚才改的名字、电话、地址都会丢掉。", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = { askExit = false }) { Text("继续填") }
            },
            dismissButton = {
                TextButton(onClick = {
                    askExit = false
                    onBack()
                }) { Text("放弃返回") }
            }
        )
    }

    val nums = contactNums
    if (nums != null) {
        AlertDialog(
            onDismissRequest = { contactNums = null; contactTarget = -1 },
            title = { Text("选一个号码", fontSize = 16.sp) },
            text = {
                Column {
                    nums.forEach { (num, kind) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .clickable {
                                    val idx = contactTarget
                                    if (idx >= 0 && idx < phones.size) {
                                        val cur = phones[idx].second
                                        phones[idx] = num to (if (cur.isBlank()) kind else cur)
                                    }
                                    contactNums = null
                                    contactTarget = -1
                                }
                                .padding(horizontal = 8.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(num, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.width(8.dp))
                            Text(kind, fontSize = 10.5.sp, color = Sub)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { contactNums = null; contactTarget = -1 }) { Text("取消") }
            }
        )
    }

    if (contactNoNum) {
        AlertDialog(
            onDismissRequest = { contactNoNum = false; contactTarget = -1 },
            title = { Text("这个联系人没存号码", fontSize = 16.sp) },
            text = { Text("换一个联系人，或者直接手打号码。", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = { contactNoNum = false; contactTarget = -1 }) { Text("知道了") }
            }
        )
    }

    if (contactNoPerm) {
        AlertDialog(
            onDismissRequest = { contactNoPerm = false },
            title = { Text("没给通讯录权限", fontSize = 16.sp) },
            text = { Text("读号码需要通讯录权限。可以在系统设置里给「送气助手」打开，也可以直接手打号码。", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = { contactNoPerm = false }) { Text("知道了") }
            }
        )
    }
}

@Composable
private fun PayPick(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) BlueSoft else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(14.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (selected) Blue else Color(0xFFDDE2EA))
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text,
            fontSize = 11.5.sp,
            color = if (selected) Blue else Ink2,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}

@Composable
private fun LabelField(
    value: String,
    width: Dp,
    placeholder: String,
    onChange: (String) -> Unit
) {
    Box(
        Modifier
            .width(width)
            .height(50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFF4F6FA))
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        if (value.isEmpty()) {
            Text(placeholder, fontSize = 11.5.sp, color = Sub)
        }
        BasicTextField(
            value = value,
            onValueChange = { if (it.length <= 4) onChange(it) },
            singleLine = true,
            textStyle = TextStyle(fontSize = 12.sp, color = Ink2, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(Blue),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun VStack1(onMap: () -> Unit, onDelete: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "地图选点",
            color = Blue,
            fontSize = 10.5.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(BlueSoft)
                .clickable { onMap() }
                .padding(horizontal = 7.dp, vertical = 5.dp)
        )
        Spacer(Modifier.height(5.dp))
        Text(
            "删",
            color = Sub,
            fontSize = 11.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { onDelete() }
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}


// ---------------- 客户详情 ----------------

/** 客户详情页的记录标签和日期筛选放在外面，进客户再返回还停在原处 */
class CustDetailUi {
    val tab = mutableStateOf("开单")
    val dateFilter = mutableStateOf("全部时间")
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
    // 老客户可能积几百单，一次性全组合出来会把「点进详情」的第一帧拖慢，
    // 先各渲染最近 40 条，还想往前看再点一次
    var billLimit by remember { mutableStateOf(40) }
    var payLimit by remember { mutableStateOf(40) }
    var retLimit by remember { mutableStateOf(40) }
    var detFrom by custDetailUi.dayFrom
    var detTo by custDetailUi.dayTo
    var pickWhich by remember { mutableStateOf(0) }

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
                                        val opened = Loc.showOnMap(ctx, a.lat!!, a.lng!!, title)
                                        if (!opened) {
                                            onNav(Route.Nav(a.lat!!, a.lng!!, title))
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

            CardBox {
                SectionTitle(
                    "客户欠瓶（待收）",
                    if (c.bottles != 0) "共 ${c.bottles} 只" else "没有欠瓶"
                )
                if (c.bottles == 0) {
                    Text("客户手上没有我们的空瓶。", fontSize = 11.5.sp, color = Sub)
                } else {
                    types.forEach { t ->
                        val n = bottles[t.id] ?: 0
                        if (n != 0) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(t.name, fontSize = 13.sp)
                                Text("$n 只", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Violet)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                androidx.compose.material3.OutlinedButton(
                    onClick = { takeBack = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("收回空瓶") }
            }

            // 收款按钮上方先亮一下欠多少，点之前心里有数
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (c.debt > 0.001) "还欠 ¥${money2(c.debt)}" else "没有欠款",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (c.debt > 0.001) Warn else Ok
                )
                if (c.debt > 0.001) {
                    Text("点「收款」记一笔", fontSize = 11.sp, color = Sub)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.Button(
                    onClick = { onNav(Route.Bill(customerId)) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("开单记账") }
                androidx.compose.material3.OutlinedButton(
                    onClick = { repay = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("收款") }
            }

            // ---- 三类记录：开单 / 收款 / 退瓶，标签并列 + 日期检索 ----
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
                FilterChip("退瓶 ${retsIn.size}", -1, detTab == "退瓶") { detTab = "退瓶" }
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
                            if (detFrom == null) detFrom = todayStart
                            if (detTo == null) detTo = todayStart
                            detDate = "自定义"
                        } else {
                            detDate = d
                        }
                    }
                }
            }
            if (detDate == "自定义") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip("开始 ${mdText(detFrom)}", -1, false) { pickWhich = 1 }
                    FilterChip("结束 ${mdText(detTo)}", -1, false) { pickWhich = 2 }
                    FilterChip("清空", -1, false) {
                        detFrom = null
                        detTo = null
                        detDate = "全部时间"
                    }
                }
            }

            if (detTab == "开单") {
                if (billsIn.isEmpty()) {
                    Hint(
                        if (detDate == "全部时间") "还没有开过单，点上面的「开单记账」记第一笔。"
                        else "这段时间没有开单记录。"
                    )
                } else {
                    val mix = remember(billsIn) { Repo.billQtyMix(billsIn.map { it.id }) }
                    Text(
                        "共 ${billsIn.size} 单　${billsIn.sumOf { it.qty }} 只" +
                            (if (mix.isNotBlank()) "（$mix）" else "") +
                            "　合计 ¥${money2(billsIn.sumOf { it.total })}" +
                            "　未结 ¥${money2(billsIn.sumOf { it.remain })}",
                        fontSize = 11.sp,
                        color = Sub
                    )
                }
                billsIn.take(billLimit).forEach { b ->
                    SwipeDelete(onDelete = { delBill = b.id }) {
                        CardBox(onClick = { onNav(Route.Bill(customerId, b.id)) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(dateTime(b.ts), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Text(b.summary.ifBlank { "—" }, fontSize = 11.5.sp, color = Sub)
                                    if (b.note.isNotBlank()) {
                                        Text(b.note, fontSize = 11.sp, color = Ink2)
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("¥${money2(b.total)}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        when {
                                            b.credit <= 0.001 -> "已现结"
                                            b.settled -> "已结清"
                                            else -> "还欠 ¥${money2(b.remain)}"
                                        },
                                        fontSize = 11.sp,
                                        color = if (b.credit > 0.001 && !b.settled) Warn else Ok
                                    )
                                    if (b.repaid > 0.001) {
                                        Text("后收 ¥${money2(b.repaid)}", fontSize = 10.sp, color = Sub)
                                    }
                                }
                            }
                        }
                    }
                }
                if (billsIn.size > billLimit) {
                    MoreRow("还有 ${billsIn.size - billLimit} 单更早的") { billLimit += 40 }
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
                        if (detDate == "全部时间") "还没有退瓶记录，点上面「收回空瓶」记一笔。"
                        else "这段时间没有退瓶记录。"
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
                                            if (r.billTs != null) "　（${dateTime(r.billTs)} 的单退的）" else "",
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
                    Hint("收回的空瓶直接进店里空瓶，客户的欠瓶跟着减；填错了记完可以在退瓶记录里删。")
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
            title = { Text("删掉这条退瓶记录？", fontSize = 16.sp) },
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
        var pick by remember { mutableStateOf<Long?>(null) }
        var amount by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("") }
        var way by remember { mutableStateOf("现金") }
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
                        Text("挑一单销账（不挑就冲总欠款）", fontSize = 11.5.sp, color = Ink2)
                        Spacer(Modifier.height(4.dp))
                        PayPick("不指定单 / 冲总欠款", pick == null) {
                            pick = null
                        }
                        open.take(8).forEach { b ->
                            PayPick(
                                "${dateTime(b.ts)}　共 ¥${money2(b.total)}　还欠 ¥${money2(b.remain)}",
                                pick == b.id
                            ) {
                                pick = b.id
                                amount = money(b.remain)
                            }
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
                        modifier = Modifier.fillMaxWidth()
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
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    amount.toDoubleOrNull()?.let {
                        if (it > 0) Repo.saveRepay(customerId, it, note.trim(), pick, way)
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

    if (pickWhich != 0) {
        val which = pickWhich
        DayPickDialog(
            title = if (which == 1) "检索开始日期" else "检索结束日期",
            init = if (which == 1) detFrom else detTo,
            onPick = { d ->
                if (which == 1) {
                    detFrom = d
                    if (detTo != null && detTo!! < d) detTo = d
                } else {
                    detTo = d
                    if (detFrom != null && detFrom!! > d) detFrom = d
                }
                pickWhich = 0
            },
            onDismiss = { pickWhich = 0 }
        )
    }
}
