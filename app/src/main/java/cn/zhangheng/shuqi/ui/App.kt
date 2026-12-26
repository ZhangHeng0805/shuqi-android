package cn.zhangheng.shuqi.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.zhangheng.shuqi.data.Repo

sealed interface Route {
    data object Home : Route
    data object Customers : Route
    data object Pick : Route
    /**
     * 新增 / 编辑客户。
     * prefill：从「选客户开单」的搜索框带过来的名字，省得再打一遍；
     * thenBill：客户建好直接进开单页，别先丢到客户详情再让用户点一次「开单记账」。
     * phone：从「来电记录」的陌生号码带进来的号码；
     * callLogId：建好之后把那条来电记录认领给新客户。
     */
    data class Edit(
        val id: Long?,
        val prefill: String = "",
        val thenBill: Boolean = false,
        val phone: String = "",
        val callLogId: Long = 0L
    ) : Route
    data class Detail(val id: Long) : Route
    data class Bill(val customerId: Long, val billId: Long? = null) : Route
    data object Fill : Route
    data object Stock : Route
    /** tab 不为空时，进报表直接落到那一页（比如工作台「最近开单 · 全部」） */
    data class Report(val tab: String? = null) : Route
    data object Types : Route
    data object Backup : Route
    data object Cash : Route
    data object Sync : Route
    /** 来电记录：来电识别留下的号码和当时的欠款快照 */
    data object CallLog : Route
    data class Nav(val lat: Double, val lng: Double, val name: String) : Route
}

/**
 * 路由 ↔ 字符串。栈要交给 rememberSaveable 存，Route 不是 Parcelable，
 * 就编成 "detail|12" 这种短串，进程被系统杀掉再回来还能停在原来那一页。
 */
private fun Route.savedKey(): String = when (this) {
    Route.Home -> "home"
    Route.Customers -> "customers"
    Route.Pick -> "pick"
    Route.Fill -> "fill"
    Route.Stock -> "stock"
    Route.Types -> "types"
    Route.Backup -> "backup"
    Route.Cash -> "cash"
    Route.Sync -> "sync"
    Route.CallLog -> "calllog"
    is Route.Edit -> "edit|${id ?: -1}|${phone}|$callLogId"
    is Route.Detail -> "detail|$id"
    is Route.Bill -> "bill|$customerId|${billId ?: -1}"
    is Route.Report -> "report|${tab.orEmpty()}"
    // 导航页带着高德地图实例，恢复回来也是空白，一律回工作台
    is Route.Nav -> "home"
}

private fun routeFromKey(k: String): Route {
    val p = k.split("|")
    return when (p[0]) {
        "customers" -> Route.Customers
        "pick" -> Route.Pick
        "fill" -> Route.Fill
        "stock" -> Route.Stock
        "types" -> Route.Types
        "backup" -> Route.Backup
        "cash" -> Route.Cash
        "sync" -> Route.Sync
        "calllog" -> Route.CallLog
        "edit" -> Route.Edit(
            p.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0 },
            phone = p.getOrNull(2).orEmpty(),
            callLogId = p.getOrNull(3)?.toLongOrNull() ?: 0L
        )
        "detail" -> p.getOrNull(1)?.toLongOrNull()?.let { Route.Detail(it) } ?: Route.Home
        "bill" -> p.getOrNull(1)?.toLongOrNull()?.let {
            Route.Bill(it, p.getOrNull(2)?.toLongOrNull()?.takeIf { b -> b > 0 })
        } ?: Route.Home
        "report" -> Route.Report(p.getOrNull(1)?.takeIf { it.isNotBlank() })
        else -> Route.Home
    }
}

private val RouteStackSaver: Saver<SnapshotStateList<Route>, Any> = Saver(
    save = { s -> ArrayList(s.map { it.savedKey() }) },
    restore = { v ->
        @Suppress("UNCHECKED_CAST")
        val keys = v as List<String>
        mutableStateListOf<Route>().apply {
            keys.forEach { add(routeFromKey(it)) }
            if (isEmpty()) add(Route.Home)
        }
    }
)

@Composable
fun App() {
    val ctx = LocalContext.current
    Repo.init(ctx)

    val stack = rememberSaveable(saver = RouteStackSaver) {
        mutableStateListOf<Route>(Route.Home)
    }
    // 报表页的标签和筛选放这一层，退出去再进来还是原来那一页
    val reportUi = rememberSaveable(saver = ReportUiSaver) { ReportUi() }
    // 工作台 / 客户列表的滚动位置也放这一层，点进详情再返回不跳回顶部
    val homeUi = rememberSaveable(saver = HomeUiSaver) { HomeUi() }
    val customersUi = rememberSaveable(saver = CustomersUiSaver) { CustomersUi() }
    // 进来挑客户开单时是另一条链路，单独记自己的滚动位置
    val pickUi = rememberSaveable(saver = CustomersUiSaver) { CustomersUi() }

    // 换页 / 返回 / 切标签之前统一收键盘：不然刚填完一半跳走，键盘还挂在新页面上，
    // 新页面被顶上去半屏，看着像"跳错了地方"
    val focusMgr = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val hideKeys: () -> Unit = {
        focusMgr.clearFocus()
        keyboard?.hide()
    }

    val go: (Route) -> Unit = { r -> hideKeys(); stack.add(r) }
    val back: () -> Unit = {
        hideKeys()
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }
    val tab: (Route) -> Unit = { r ->
        hideKeys()
        stack.clear()
        stack.add(r)
    }
    // 写库之后调它：页面把 DataRev.v 当查询 key，自己会重新取数，不再销毁整棵界面
    // Repo 那层的聚合结果也一并作废，别让下一屏读到旧数
    val refresh: () -> Unit = {
        Repo.invalidate()
        DataRev.bump()
    }

    val route = stack.last()
    val showTabs = route is Route.Home || route is Route.Customers ||
        route is Route.Fill || route is Route.Report

    // 通知点进来：直接打开对应客户
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val id = cn.zhangheng.shuqi.util.CallWatch.openCustomerId
        if (id > 0L) {
            cn.zhangheng.shuqi.util.CallWatch.openCustomerId = 0L
            stack.clear()
            stack.add(Route.Home)
            stack.add(Route.Detail(id))
        }
    }

    // 汇总表兜底：老库升级、或哪次导入没算全，启动时补一次（检查便宜，缺了才重建）
    // 顺手把 WAL 日志并回主库：日常写单都记在 -wal 里，长期不合并会白占几十 MB
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { Repo.ensureStats() }
            runCatching {
                Repo.db().rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
        }
    }

    // 每天第一次打开自动留一份整库快照（只留最近 5 份），
    // 手滑删客户、换手机没备份时还能从应用私有目录捞回来
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val prefs = ctx.getSharedPreferences("backup", android.content.Context.MODE_PRIVATE)
        val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA)
            .format(java.util.Date())
        if (prefs.getString("autoSnapDay", "") == day) return@LaunchedEffect
        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { cn.zhangheng.shuqi.data.Backup.snapshot("每日") }.getOrNull() ?: ""
        }
        if (ok.isNotBlank()) prefs.edit().putString("autoSnapDay", day).apply()
    }

    // 昨天库要是坏过（断电写坏之类），今天第一次打开要明确告诉用户，别让人以为数据凭空没了
    var dbRepaired by remember {
        mutableStateOf(
            ctx.getSharedPreferences("backup", android.content.Context.MODE_PRIVATE)
                .getLong("dbRepairedAt", 0L) > 0L
        )
    }
    if (dbRepaired) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { },
            title = { Text("数据库修过一次", fontSize = 16.sp) },
            text = {
                Text(
                    "上次数据文件被写坏了（多半是断电或存储出问题），" +
                        "已经把坏文件改名留底、重建了一个空库。\n\n" +
                        "「备份与同步」页里有每天自动存的快照，点「恢复现场」就能把数据捞回来。",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    dbRepaired = false
                    ctx.getSharedPreferences("backup", android.content.Context.MODE_PRIVATE)
                        .edit().remove("dbRepairedAt").apply()
                    stack.clear()
                    stack.add(Route.Home)
                    stack.add(Route.Backup)
                }) { Text("去恢复") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = {
                    dbRepaired = false
                    ctx.getSharedPreferences("backup", android.content.Context.MODE_PRIVATE)
                        .edit().remove("dbRepairedAt").apply()
                }) { Text("先这样") }
            }
        )
    }

    // 老客户来电：弹窗提示欠款 / 欠瓶
    cn.zhangheng.shuqi.util.CallWatch.hit?.let { h ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { cn.zhangheng.shuqi.util.CallWatch.hit = null },
            title = { Text("${h.name} 来电话了", fontSize = 16.sp) },
            text = {
                Column {
                    Text(
                        buildString {
                            append("号码 ${h.number}")
                            if (h.debt > 0.001) append("　欠款 ¥${"%.2f".format(h.debt)}")
                            if (h.bottles > 0) append("　欠瓶 ${h.bottles} 只")
                        },
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "上次开单",
                        fontSize = 11.sp,
                        color = Sub
                    )
                    Text(h.lastText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("接完可以顺手记一笔收款或开单。", fontSize = 11.5.sp, color = Sub)
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    cn.zhangheng.shuqi.util.CallWatch.hit = null
                    stack.clear()
                    stack.add(Route.Home)
                    stack.add(Route.Detail(h.customerId))
                }) { Text("看客户") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = {
                    cn.zhangheng.shuqi.util.CallWatch.hit = null
                }) { Text("知道了") }
            }
        )
    }

    val activity = ctx as? android.app.Activity
    var lastBackAt by remember { mutableLongStateOf(0L) }

    // 系统返回键：先回上一页 → 再回到工作台 → 首页连按两次才退出
    BackHandler {
        when {
            stack.size > 1 -> back()
            route != Route.Home -> tab(Route.Home)
            else -> {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastBackAt < 2000) {
                    activity?.finish()
                } else {
                    lastBackAt = now
                    toast(ctx, "再按一次退出送气助手")
                }
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(BgColor)
            .statusBarsPadding()
            // 点空白处把键盘收掉：填完表单直接点别的地方就能收起，不用去按返回键
            .hideKeyboardOnBlankTap()
    ) {
        // 有底部标签栏的页面由 BottomBar 自己让开系统手势区；
        // 压栈进来的页面（开单、编辑、客户详情、库存、记账单、备份、同步、选点地图…）
        // 没有标签栏，原来内容会一直画到屏幕最底下，按钮和列表最后一行被导航栏挡住、点不到，
        // 这里统一补一次底部间距，各页面就不用自己算了
        Box(
            Modifier
                .weight(1f)
                // 开了 edge-to-edge 之后软键盘不会自动把内容顶上去，
                // 开单页最下面的备注框会被键盘挡住；在这里统一让位。
                // 让位只作用在内容区：底部标签栏别再被键盘顶上来、压在候选词上面，
                // 键盘弹着的时候它就留在键盘底下，看不见也不误触
                .imePadding()
                // 键盘弹出来的时候键盘已经盖住导航栏了，这时候别再叠一层导航栏间距，
                // 不然键盘上方会多出一条莫名其妙的缝
                .then(
                    if (showTabs) Modifier
                    else Modifier.windowInsetsPadding(
                        WindowInsets.navigationBars.exclude(WindowInsets.ime)
                    )
                )
        ) {
            // 换页给一层淡入淡出，别硬切。只动透明度，不做位移/缩放：
            // 各页都有自己的滚动位置和输入焦点，位移动画会让人误以为内容错位。
            // 只按路由重建页面：以前 rev 也在 key 里，保存一次就把整页连输入、滚动、
            // 地图实例全拆了重建，点一下就是一次明显掉帧
            AnimatedContent(
                targetState = route,
                transitionSpec = {
                    fadeIn(animationSpec = tween(180, delayMillis = 30)) togetherWith
                        fadeOut(animationSpec = tween(140))
                },
                label = "page",
                modifier = Modifier.fillMaxSize()
            ) { target ->
                key(target) {
                    when (val r = target) {
                        is Route.Home -> HomeScreen(
                            onNav = go,
                            ui = homeUi,
                            onUnsettled = {
                                // 从工作台看的是「全部未结算」，先把上次的搜索词清掉，
                                // 再让客户页把列表拉回未结算那一段
                                customersUi.q.value = ""
                                customersUi.seekOpen.value = true
                                tab(Route.Customers)
                            }
                        )

                    is Route.Customers -> CustomersScreen(
                        pickMode = false,
                        onOpen = { go(Route.Detail(it)) },
                        // 搜索框里已经打过的名字顺手带到新增页，名字不用输第二遍
                        onNew = { go(Route.Edit(null, customersUi.q.value.trim())) },
                        onPick = { go(Route.Bill(it)) },
                        onBack = { back() },
                        ui = customersUi
                    )

                    is Route.Pick -> CustomersScreen(
                        pickMode = true,
                        onOpen = { go(Route.Bill(it)) },
                        onNew = { go(Route.Edit(null, pickUi.q.value.trim(), thenBill = true)) },
                        onPick = { go(Route.Bill(it)) },
                        onBack = { back() },
                        ui = pickUi
                    )

                    is Route.Edit -> CustomerEditScreen(
                        customerId = r.id,
                        prefillName = r.prefill,
                        prefillPhone = r.phone,
                        onSaved = { id ->
                            refresh()
                            // 从陌生号码建出来的客户，顺手把那条来电记录认领过去
                            if (r.callLogId > 0L) {
                                Repo.attachCallLogOwner(r.callLogId, id)
                                cn.zhangheng.shuqi.util.CallWatch.rev += 1
                            }
                            stack.removeLastOrNull()
                            // 从开单链路进来的，客户建好直接开始开单
                            if (r.thenBill) {
                                go(Route.Bill(id))
                            } else {
                                go(Route.Detail(id))
                            }
                        },
                        onBack = { back() }
                    )

                    is Route.Detail -> CustomerDetailScreen(
                        customerId = r.id,
                        onNav = go,
                        onChanged = refresh,
                        onBack = { back() }
                    )

                    is Route.Bill -> BillScreen(
                        customerId = r.customerId,
                        billId = r.billId,
                        onSaved = {
                            refresh()
                            toast(ctx, if (r.billId == null) "已保存这一单" else "已改好这一单")
                            back()
                            // 从「选客户」进来时，回到客户详情，别退到选客户页
                            val prev = stack.last()
                            if (prev is Route.Pick || prev is Route.Customers) {
                                stack.removeAt(stack.lastIndex)
                                go(Route.Detail(r.customerId))
                            }
                        },
                        onBack = { back() }
                    )

                    is Route.Fill -> FillScreen(
                        onSaved = {
                            refresh()
                            toast(ctx, "充气已记下")
                        },
                        onBack = { back() },
                        // 全部充气记录在报表里看，直接落在「充气」标签
                        onSeeAll = {
                            reportUi.tab.value = "充气"
                            go(Route.Report())
                        }
                    )

                    is Route.Stock -> StockScreen(onNav = go, onBack = { back() })

                    is Route.Cash -> CashScreen(onBack = { back() })

                    is Route.Report -> {
                        val wantTab = r.tab
                        if (wantTab != null) {
                            androidx.compose.runtime.LaunchedEffect(wantTab) {
                                reportUi.tab.value = wantTab
                            }
                        }
                        ReportScreen(onNav = go, onBack = { back() }, ui = reportUi)
                    }

                    is Route.Types -> TypesScreen(onBack = { back() })

                    is Route.Backup -> BackupScreen(
                        onChanged = refresh,
                        onSync = { go(Route.Sync) },
                        onBack = { back() }
                    )

                    is Route.Sync -> SyncScreen(onChanged = refresh, onBack = { back() })

                    is Route.CallLog -> CallLogScreen(
                        onOpenCustomer = { go(Route.Detail(it)) },
                        // 陌生号码一键建客户：号码带过去，建好回填这条记录
                        onNewCustomer = { logId, number ->
                            go(Route.Edit(null, phone = number, callLogId = logId))
                        },
                        onBack = { back() }
                    )

                    is Route.Nav -> NavScreen(
                        lat = r.lat,
                        lng = r.lng,
                        name = r.name,
                        onBack = { back() }
                    )
                }
            }
            }
        }
        if (showTabs) {
            BottomBar(route) { tab(it) }
        }
    }
}

private fun MutableList<Route>.removeLastOrNull() {
    if (isNotEmpty()) removeAt(lastIndex)
}

private fun toast(ctx: android.content.Context, msg: String) {
    android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
}

@Composable
private fun BottomBar(route: Route, onTab: (Route) -> Unit) {
    val items = listOf(
        Triple("工作台", "◉", Route.Home),
        Triple("客户", "☰", Route.Customers),
        Triple("充气", "◍", Route.Fill),
        Triple("报表", "▤", Route.Report())
    )

    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(LineColor)
        )
        Row(
            Modifier
                .fillMaxWidth()
                .background(Color.White)
                .navigationBarsPadding()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { (label, icon, r) ->
                // 按页面类型比，不比参数：报表会带标签（Report("开单") 从「最近开单 · 全部」跳过来），
                // 用 == 比参数会不相等，底部这一格就不亮，看着像没跳过去
                val sel = r::class == route::class
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        // 选中项垫一层淡蓝底，比只换个字色更容易一眼看到在哪个页
                        .then(if (sel) Modifier.background(BlueSoft) else Modifier)
                        .clickable { onTab(r) }
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                ) {
                    Text(
                        icon,
                        fontSize = 14.sp,
                        color = if (sel) Blue else Sub,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        label,
                        fontSize = 10.5.sp,
                        color = if (sel) Blue else Sub,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}
