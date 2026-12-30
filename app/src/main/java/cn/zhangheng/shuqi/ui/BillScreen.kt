package cn.zhangheng.shuqi.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.zhangheng.shuqi.data.BillBottle
import cn.zhangheng.shuqi.data.BillExtra
import cn.zhangheng.shuqi.data.BillLine
import cn.zhangheng.shuqi.data.BottleType
import cn.zhangheng.shuqi.data.Repo

// ---------------- 开单记账 ----------------

@Composable
fun BillScreen(
    customerId: Long,
    billId: Long? = null,
    onSaved: () -> Unit,
    onBack: () -> Unit
) {
    val c = remember(DataRev.v) { Repo.customer(customerId) }
    val old = remember { billId?.let { Repo.bill(it) } }
    val isEdit = old != null
    // 改单时把这一单用过的瓶种也带上，免得瓶种停用后这一行被悄悄丢掉
    val types = remember {
        val all = Repo.types(includeInactive = true)
        val used = old?.lines?.map { it.typeId }?.toSet() ?: emptySet()
        all.filter { it.active || it.id in used }
    }
    val custBottles = remember(DataRev.v) { Repo.customerBottles(customerId) }

    fun dg(v: Double) = if (v > 0) money(v) else ""

    val qty = remember {
        mutableStateMapOf<Long, Int>().apply {
            // 库里的 qty 含押/卖断的只数，界面上这两块是分开填的，先减回去
            old?.lines?.forEach { l ->
                val loose = old.bottles.filter { it.typeId == l.typeId }.sumOf { it.qty }
                put(l.typeId, (l.qty - loose).coerceAtLeast(0))
            }
        }
    }
    val price = remember {
        mutableStateMapOf<Long, String>().apply {
            if (old != null) {
                old.lines.forEach { put(it.typeId, money(it.price)) }
            } else {
                // 新开单默认带这个客户上次的成交价；他没买过的瓶种不预填，
                // 输入框自然显示瓶种里设的默认售价，省得每次开单都要改一遍价
                Repo.lastPrices(customerId).forEach { (tid, v) -> put(tid, money(v)) }
            }
        }
    }
    val ret = remember {
        mutableStateMapOf<Long, Int>().apply {
            old?.returns?.forEach { (k, v) -> put(k, v) }
        }
    }
    // 押瓶 / 卖瓶：这一单顺手押出去或卖断的满瓶，减店里库存，两种都不算客户欠瓶
    val depQty = remember {
        mutableStateMapOf<Long, Int>().apply {
            old?.bottles?.forEach { put(it.typeId, it.qty) }
        }
    }
    val depKind = remember {
        mutableStateMapOf<Long, String>().apply {
            old?.bottles?.forEach { put(it.typeId, it.kind) }
        }
    }
    // 押瓶价 / 卖瓶价：默认取瓶种里设的价，这里只在手填过的时候才盖掉
    val depPrice = remember {
        mutableStateMapOf<Long, String>().apply {
            // 价框统一不带小数：整元的写成 145、120，看着干净也好改
            old?.bottles?.forEach { if (it.unitPrice > 0) put(it.typeId, money(it.unitPrice)) }
        }
    }
    val stockFull = remember(DataRev.v) { Repo.stock().associate { it.type.id to it.full } }

    // 改单时要先把它原来对欠瓶的影响扣回来，不然「客户欠瓶」里已经含了这一单自己送出去的瓶
    val oldOut = remember {
        mutableMapOf<Long, Int>().apply {
            val b = old ?: return@apply
            if (!b.delivered) return@apply
            b.lines.forEach { l ->
                val loose = b.bottles.filter { it.typeId == l.typeId }.sumOf { it.qty }
                put(l.typeId, (get(l.typeId) ?: 0) + l.qty - loose)
            }
        }
    }
    val oldBack = remember {
        mutableMapOf<Long, Int>().apply {
            val b = old ?: return@apply
            if (!b.delivered) return@apply
            b.returns.forEach { (k, v) -> put(k, v) }
        }
    }

    var cash by remember { mutableStateOf(dg(old?.cash ?: 0.0)) }
    var wechat by remember { mutableStateOf(dg(old?.wechat ?: 0.0)) }
    var alipay by remember { mutableStateOf(dg(old?.alipay ?: 0.0)) }
    var note by remember { mutableStateOf(old?.note ?: "") }
    // 预售：客户先把气钱付了，气还没送、瓶也没收。这种单只记「收了多少钱」，
    // 满瓶库存不扣、客户欠瓶不算；真送气那天回来把这开关关掉，保存即确认出库
    var prepaid by remember { mutableStateOf(old?.let { !it.delivered } ?: false) }

    // 额外收费：装管阀、上楼费这类，名称自己写，一单可以挂好几条
    val extras = remember {
        mutableStateListOf<Pair<String, String>>().apply {
            old?.extras?.forEach { add(it.name to money(it.amount)) }
        }
    }

    fun p(t: BottleType): Double = price[t.id]?.toDoubleOrNull() ?: t.sellPrice

    // 押瓶价 / 卖瓶价：瓶种上设的那个价，开单时按只数自动算，不用再手写进额外收费
    fun depKindOf(t: BottleType) = depKind[t.id] ?: BillBottle.DEPOSIT
    fun typeDepPrice(t: BottleType): Double =
        if (depKindOf(t) == BillBottle.DEPOSIT) t.depositPrice else t.outPrice
    fun dp(t: BottleType): Double {
        val s = depPrice[t.id]
        if (!s.isNullOrBlank()) return s.toDoubleOrNull() ?: 0.0
        return typeDepPrice(t)
    }

    // 押/卖断的瓶把气也卖了，气钱按单价一起算进这一单；
    // 押金 / 瓶款按瓶种价另算一笔，也进这一单的合计
    val gasTotal = types.sumOf { t ->
        ((qty[t.id] ?: 0) + (depQty[t.id] ?: 0)) * p(t)
    }
    val bottleTotal = types.sumOf { t -> (depQty[t.id] ?: 0) * dp(t) }
    val extraTotal = extras.sumOf { it.second.toDoubleOrNull() ?: 0.0 }
    val total = gasTotal + extraTotal + bottleTotal
    val paid = (cash.toDoubleOrNull() ?: 0.0) + (wechat.toDoubleOrNull() ?: 0.0) +
        (alipay.toDoubleOrNull() ?: 0.0)
    val credit = (total - paid).coerceAtLeast(0.0)
    // 收的钱比合计还多：改价改低了、实收没跟着改就会出现这种「多收」
    val over = (paid - total).coerceAtLeast(0.0)

    fun sig() = billSig(
        types, qty, price, ret, cash, wechat, alipay, note, extras, depQty, depKind, depPrice
    )
    val origSig = remember { sig() }
    var askExit by remember { mutableStateOf(false) }
    // 改单时的原单金额：拿它比对，判断这次改动有没有让「合计」和「实收」错开
    val origTotal = remember {
        (old?.lines?.sumOf { it.amount } ?: 0.0) + (old?.extras?.sumOf { it.amount } ?: 0.0) +
            (old?.bottles?.sumOf { it.amount } ?: 0.0)
    }
    val origPaid = remember { (old?.cash ?: 0.0) + (old?.wechat ?: 0.0) + (old?.alipay ?: 0.0) }
    val origCredit = remember { (origTotal - origPaid).coerceAtLeast(0.0) }
    val origOver = remember { (origPaid - origTotal).coerceAtLeast(0.0) }
    var askMoney by remember { mutableStateOf(false) }
    // 同一客户当天已经开过的单：新开单保存前提醒一次，避免点重了重复记账
    val todayBills = remember(DataRev.v, customerId) {
        if (isEdit) emptyList() else Repo.bills(customerId, 30, todayStart())
    }
    var askDup by remember { mutableStateOf(false) }
    var askDeliver by remember { mutableStateOf(false) }
    val origDelivered = remember { old?.delivered ?: true }
    // 预售单改成「已送气」时问一句：一确认，这些瓶就从店里出库了
    val confirmDeliver = isEdit && !origDelivered && !prepaid
    val dirty = sig() != origSig || prepaid == origDelivered
    val requestExit: () -> Unit = { if (dirty) askExit = true else onBack() }
    BackHandler { requestExit() }

    // 保存逻辑抽出来：按钮挪到表单底部，别浮在屏幕下面挡内容
    val doSave: () -> Unit = save@{
        val lines = types.mapNotNull { t ->
            // 押/卖断的瓶也是从店里拿走的满瓶，气钱一样算在这张单上
            val q = (qty[t.id] ?: 0) + (depQty[t.id] ?: 0)
            if (q > 0) BillLine(t.id, q, p(t)) else null
        }
        // 金额没填或填 0 的额外项不落库，名字空着就给个通用名
        val ex = extras
            .map { (n, a) -> BillExtra(n.trim().ifBlank { "额外收费" }, a.toDoubleOrNull() ?: 0.0) }
            .filter { it.amount > 0 }
        // 押出去 / 卖断的瓶：qty 里已经含了它们的只数和气钱，
        // 这里再标一下「其中这几只不用还瓶」，押金 / 瓶款按瓶种价带上，一起进合计
        val btl = types.mapNotNull { t ->
            val n = depQty[t.id] ?: 0
            if (n > 0) BillBottle(t.id, depKindOf(t), n, dp(t)) else null
        }
        if (lines.isEmpty() && ex.isEmpty() && btl.isEmpty()) return@save
        // 预售单不带空瓶：气没送、瓶也没收，收了也不能算进店里
        val rets = if (prepaid) emptyMap() else ret.filter { it.value > 0 }
        if (isEdit && billId != null) {
            Repo.updateBill(
                billId, lines,
                cash.toDoubleOrNull() ?: 0.0,
                wechat.toDoubleOrNull() ?: 0.0,
                alipay.toDoubleOrNull() ?: 0.0,
                rets,
                note.trim(),
                ex,
                btl,
                delivered = !prepaid
            )
        } else {
            Repo.saveBill(
                customerId, lines,
                cash.toDoubleOrNull() ?: 0.0,
                wechat.toDoubleOrNull() ?: 0.0,
                alipay.toDoubleOrNull() ?: 0.0,
                rets,
                note.trim(),
                ex,
                btl,
                delivered = !prepaid
            )
        }
        onSaved()
    }

    // 改单最容易出的错：只改了气价、实收没跟着改，这一单的欠款或多收金额就被悄悄改了。
    // 两种情况都在保存前问一句：①还挂着账、挂账金额跟原单不一样；②收的钱比合计多（改价改低了实收没减）
    val creditDrift = credit > 0.005 && kotlin.math.abs(credit - origCredit) > 0.005
    val overDrift = over > 0.005 && kotlin.math.abs(over - origOver) > 0.005
    val moneyDrift = isEdit && (creditDrift || overDrift)
    // 新开单：这个客户今天已经记过单，先问一句「是不是重复开单」，确认了才落库
    val dupToday = !isEdit && todayBills.isNotEmpty()
    // 一瓶没填就点保存：以前是静默什么都不发生，看着像没反应，改成直接说明白
    val hasContent = types.any { (qty[it.id] ?: 0) + (depQty[it.id] ?: 0) > 0 } ||
        extras.any { (it.second.toDoubleOrNull() ?: 0.0) > 0 }
    var noLine by remember { mutableStateOf(false) }
    LaunchedEffect(hasContent) { if (hasContent) noLine = false }
    val requestSave: () -> Unit = {
        when {
            !hasContent -> noLine = true
            moneyDrift -> askMoney = true
            confirmDeliver -> askDeliver = true
            dupToday -> askDup = true
            else -> doSave()
        }
    }

    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = if (isEdit) "改单 · ${c?.name ?: ""}" else "开单 · ${c?.name ?: ""}",
            subtitle = if (isEdit) "改完总额、欠款、空瓶跟着重算" else "卖气、收空瓶一次记完",
            back = true,
            onBack = requestExit
        )
        Box(Modifier.weight(1f)) {
        val billScroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(billScroll)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 预售开关：钱先收、气后送的单子不能扣库存和欠瓶，开关直接放最上面
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (prepaid) "预售单 · 钱先收，气还没送" else "当场送气 · 按这一单出库",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (prepaid) Warn else Sub
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (prepaid) {
                                if (isEdit && !origDelivered) {
                                    "这单还没确认送气：满瓶库存没扣、也没算客户欠瓶。送气那天把开关关掉保存，就算确认出库"
                                } else {
                                    "只记这单收了多少钱：满瓶库存不扣、客户欠瓶不算；送气那天回来把开关关掉就出库"
                                }
                            } else {
                                "满瓶库存按这一单扣，客户欠瓶按这一单算"
                            },
                            fontSize = 11.sp,
                            color = Sub
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(checked = prepaid, onCheckedChange = { prepaid = it })
                }
            }
            // 表单顶部就先亮出来，别等点了保存才知道今天已经开过单
            if (dupToday) {
                val lastB = todayBills.first()
                CardBox {
                    Text(
                        "今天这客户已经开过 ${todayBills.size} 单",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Warn
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "最近一单 ${timeOnly(lastB.ts)}　${lastB.summary}　¥${money2(lastB.total)}",
                        fontSize = 11.sp,
                        color = Sub
                    )
                }
            }
            types.forEach { t ->
                val q = qty[t.id] ?: 0
                val have = custBottles[t.id] ?: 0
                val dep0 = depQty[t.id] ?: 0
                // 这一个瓶种的钱：气钱（送瓶 + 押/卖瓶的只数）和押金 / 瓶款
                val gasSub = (q + dep0) * p(t)
                val btlSub = dep0 * dp(t)
                val subTotal = gasSub + btlSub
                CardBox {
                    // 头部：瓶种、欠瓶、店里满瓶；右边这一种的气钱
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.name, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    "客户欠瓶 $have 只",
                                    fontSize = 11.sp,
                                    color = if (have > 0) Violet else Sub
                                )
                                Text(
                                    "店里满瓶 ${stockFull[t.id] ?: 0} 只",
                                    fontSize = 11.sp,
                                    color = Sub
                                )
                            }
                        }
                        // 这一行（这一个瓶种）的合计：送瓶 + 押/卖瓶的气钱，加上押金 / 瓶款
                        if (subTotal > 0.001) {
                            Column(horizontalAlignment = Alignment.End) {
                                Text("合计", fontSize = 10.5.sp, color = Sub)
                                Text(
                                    "¥${money2(subTotal)}",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Blue
                                )
                            }
                        }
                    }
                    // 合计怎么来的：气钱几只、押/卖瓶几只，并成一行横着写，不占几行高度
                    if (gasSub + btlSub > 0.001) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            buildString {
                                append("气钱 ${q + dep0}只 ¥${money2(gasSub)}")
                                if (btlSub > 0.001) {
                                    append("　＋　")
                                    append(if (depKindOf(t) == BillBottle.DEPOSIT) "押瓶" else "卖瓶")
                                    append(" ${dep0}只 ¥${money2(btlSub)}")
                                }
                            },
                            fontSize = 10.sp,
                            color = Sub,
                            textAlign = TextAlign.End,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    // 气价单独一行：可以逐单改，旁边写清瓶种默认价
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("气价", fontSize = 12.sp, color = Ink2)
                            Text(
                                "瓶种默认 ¥${money2(t.sellPrice)}/只",
                                fontSize = 10.5.sp,
                                color = Sub
                            )
                        }
                        OutlinedTextField(
                            value = price[t.id] ?: money(t.sellPrice),
                            onValueChange = { price[t.id] = it.filter { c -> c.isDigit() || c == '.' } },
                            keyboardOptions = kMoney,
                            singleLine = true,
                            prefix = { Text("¥", fontSize = 13.sp) },
                            suffix = { Text("/只", fontSize = 10.5.sp, color = Sub) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.width(118.dp),
                            colors = fieldColors()
                        )
                    }
                    // 送瓶数、收瓶数并成一行，省掉一行高度
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("送瓶", fontSize = 12.sp, color = Ink2)
                        Spacer(Modifier.width(6.dp))
                        Stepper(q) { nv ->
                            qty[t.id] = nv
                            // 只在没手填过时给个默认值，别把已经填好的空瓶数冲掉
                            val cur = ret[t.id] ?: 0
                            ret[t.id] = when {
                                nv <= 0 -> 0
                                cur > 0 -> cur
                                else -> minOf(have, nv)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Text("收瓶", fontSize = 12.sp, color = Ink2)
                        Spacer(Modifier.width(6.dp))
                        // 预售单气还没送、瓶也不会当场收，这里锁住，免得白记一笔空瓶回来
                        if (prepaid) {
                            Text("预售不计", fontSize = 11.sp, color = Sub)
                        } else {
                            NumField(value = ret[t.id] ?: 0) { ret[t.id] = it }
                        }
                    }
                    val back = if (prepaid) 0 else ret[t.id] ?: 0
                    // 这一单之前客户手上欠几只（改单时先把它自己上次送出去的扣回来），
                    // 记完这一单还剩几只 = 之前欠的 + 这次送的 − 这次收回的
                    val before = have - (oldOut[t.id] ?: 0) + (oldBack[t.id] ?: 0)
                    val after = before + q - back
                    if (!prepaid && (before > 0 || q > 0)) {
                        Spacer(Modifier.height(6.dp))
                        // 只差着没收回时才给一键补齐；收够了（哪怕收多了）就别再挂着这个按钮
                        if (before > back) {
                            SmallChip("还差 ${before - back} 只没收回") { ret[t.id] = before }
                            Spacer(Modifier.height(5.dp))
                        }
                        Text(
                            if (after > 0) "记完这一单，客户欠 $after 只瓶"
                            else "记完这一单，客户不欠瓶",
                            fontSize = 11.sp,
                            color = if (after > 0) Violet else Ok
                        )
                    }
                    // 收的比「原来欠的 + 这单刚送出去的」还多：多的那几只没处挂，会进店里空瓶
                    val owed = before + q
                    if (back > owed) {
                        Spacer(Modifier.height(6.dp))
                        Hint(
                            "这单送 $q 只、原来还欠 $before 只，一共 $owed 只；这次收了 $back 只，" +
                                "多出的 ${back - owed} 只按实际记，会进店里空瓶。",
                            Warn, WarnSoft
                        )
                    }
                    // 押 / 卖瓶：选项、只数同一行，不再单独占一行。
                    // 客户把满瓶带走，气钱算进这一单，押金 / 瓶款按瓶种里设的价自动算进合计
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("押/卖", fontSize = 12.sp, color = Ink2)
                        Spacer(Modifier.width(6.dp))
                        listOf(BillBottle.DEPOSIT, BillBottle.SOLD).forEach { k ->
                            val on = depKindOf(t) == k
                            // 选中的这种显示这一单实际用的价（可能被临时改过）
                            val up = if (on) dp(t) else if (k == BillBottle.DEPOSIT) t.depositPrice else t.outPrice
                            Text(
                                if (up > 0) "$k ¥${money(up)}" else "$k 未设价",
                                fontSize = 11.sp,
                                color = if (on) Color.White else Blue,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (on) Blue else BlueSoft)
                                    .clickable {
                                        depKind[t.id] = k
                                        // 换押/卖，价格跟着瓶种重新带一遍，别留着上一种的价
                                        depPrice.remove(t.id)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Spacer(Modifier.weight(1f))
                        NumField(value = dep0) { depQty[t.id] = it }
                    }
                    // 单价：押瓶用押瓶价，卖断用卖瓶价，默认取瓶种里设的价，
                    // 只改这一单不影响瓶种设置。没填只数时这一行不露出来，免得白占地方
                    val kind0 = depKindOf(t)
                    val unit0 = dp(t)
                    val type0 = if (kind0 == BillBottle.DEPOSIT) t.depositPrice else t.outPrice
                    if (dep0 > 0) {
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (kind0 == BillBottle.DEPOSIT) "押瓶价" else "卖瓶价",
                                fontSize = 11.sp,
                                color = Ink2
                            )
                            Text(
                                if (type0 > 0) "瓶种默认 ¥${money2(type0)}/只，这一单可改"
                                else "瓶种还没设价，这里填了先按这个算",
                                fontSize = 10.sp,
                                color = if (type0 > 0) Sub else Warn
                            )
                        }
                        OutlinedTextField(
                            value = depPrice[t.id] ?: money(unit0),
                            onValueChange = { s ->
                                depPrice[t.id] = s.filter { c -> c.isDigit() || c == '.' }
                            },
                            keyboardOptions = kMoney,
                            singleLine = true,
                            prefix = { Text("¥", fontSize = 13.sp) },
                            suffix = { Text("/只", fontSize = 10.5.sp, color = Sub) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.width(118.dp),
                            colors = fieldColors()
                        )
                    }
                        val full0 = stockFull[t.id] ?: 0
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${dep0} 只 × ¥${money2(unit0)} = " +
                                "${if (kind0 == BillBottle.DEPOSIT) "押金" else "瓶款"} " +
                                "¥${money2(dep0 * unit0)}，已算进这一行合计（这几只的气钱也在上面）",
                            fontSize = 11.5.sp,
                            color = Blue,
                            textAlign = TextAlign.End,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(6.dp))
                        when {
                            unit0 <= 0 -> Hint(
                                "这个瓶种还没设${if (kind0 == BillBottle.DEPOSIT) "押瓶价" else "卖瓶价"}，" +
                                    "先在上面填个价，或者去「气瓶种类」里设好，以后开单就不用再填。",
                                Warn, WarnSoft
                            )
                            dep0 > full0 -> Hint(
                                "店里只剩 $full0 只满瓶，这次记 $dep0 只会记成负数，先核对一下数量。",
                                Warn, WarnSoft
                            )
                            else -> Hint(
                                "这次${kind0} $dep0 只：满瓶 $full0 → ${full0 - dep0}；气钱按 " +
                                    "¥${money2(p(t))}/只、${if (kind0 == BillBottle.DEPOSIT) "押金" else "瓶款"}按 " +
                                    "¥${money2(unit0)}/只 算进这一单，不记客户欠瓶。",
                                Ink2, Color(0xFFF4F6FA)
                            )
                        }
                    }
                }
            }

            // 额外收费：气费之外另收的钱（装管阀、上楼、换配件），算进这一单的总额
            CardBox {
                SectionTitle("额外收费", "＋加一项") { extras.add("" to "") }
                if (extras.isEmpty()) {
                    Hint(
                        "气费之外另收的钱：装管阀、上楼费、换配件这类，和气费一起算进这一单。" +
                            "押瓶的押金、卖断的瓶钱已经按瓶种价自动算，不用再记在这。不收就不管它。",
                        Ink2,
                        Color(0xFFF4F6FA)
                    )
                } else {
                    extras.forEachIndexed { i, item ->
                        if (i > 0) Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = item.first,
                                onValueChange = { extras[i] = it to extras[i].second },
                                placeholder = { Text("收费项", fontSize = 11.sp) },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                                colors = fieldColors()
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedTextField(
                                value = item.second,
                                onValueChange = { s ->
                                    extras[i] = extras[i].first to
                                        s.filter { ch -> ch.isDigit() || ch == '.' }
                                },
                                keyboardOptions = kMoney,
                                prefix = { Text("¥", fontSize = 13.sp) },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.width(104.dp),
                                colors = fieldColors()
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "✕",
                                fontSize = 12.sp,
                                color = Sub,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { extras.removeAt(i) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            CardBox {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("合计", "¥${money2(total)}", Blue)
                    KV("已收", "¥${money2(paid)}", Ok)
                    KV("挂账", "¥${money2(credit)}", if (credit > 0) Warn else InkDark)
                }
                if (extraTotal > 0.001 || bottleTotal > 0.001) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        buildString {
                            append("气费 ¥${money2(gasTotal)}")
                            if (bottleTotal > 0.001) append(" + 押/卖瓶 ¥${money2(bottleTotal)}")
                            if (extraTotal > 0.001) append(" + 额外 ¥${money2(extraTotal)}")
                        },
                        fontSize = 10.5.sp,
                        color = Sub
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PayField("现金", cash, { cash = it }, Modifier.weight(1f))
                    PayField("微信", wechat, { wechat = it }, Modifier.weight(1f))
                    PayField("支付宝", alipay, { alipay = it }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                // 常用收款方式：点一下就把全额记到对应渠道，省得手输
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallChip("全额收现") {
                        cash = if (total > 0) money(total) else ""
                        wechat = ""; alipay = ""
                    }
                    SmallChip("全额微信") {
                        cash = ""; alipay = ""
                        wechat = if (total > 0) money(total) else ""
                    }
                    SmallChip("全额支付宝") {
                        cash = ""; wechat = ""
                        alipay = if (total > 0) money(total) else ""
                    }
                    SmallChip("全部挂账") { cash = ""; wechat = ""; alipay = "" }
                }
                if (credit > 0) {
                    Spacer(Modifier.height(8.dp))
                    Hint("这一单会挂账 ¥${money2(credit)}，客户欠款里能看到，后面在客户页收款。")
                }
                if (over > 0.005) {
                    Spacer(Modifier.height(8.dp))
                    Hint("这一单比合计多收了 ¥${money2(over)}，统计里会算成多收，记得核一下是不是改价没改实收。")
                }
            }

            // 备注：可留空，写点这一单才说得清的事（几楼、谁收的、下次带什么）
            CardBox {
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（可不填）", fontSize = 11.sp) },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors()
                )
            }
            Spacer(Modifier.height(2.dp))
            if (noLine) {
                Hint("这一单还没填瓶数：先把送出去的瓶数写上，再点保存。")
                Spacer(Modifier.height(6.dp))
            }
            // 保存 / 取消跟着表单走，滚到最后才出现，不再浮在底部挡内容
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = requestExit,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("取消") }
                Button(
                    onClick = requestSave,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1.8f)
                ) { Text(if (isEdit) "保存修改" else "保存这一单") }
            }
            Spacer(Modifier.height(10.dp))
        }
        // 回顶按钮只贴滚动区，别混进底部按钮那一行
        BackToTopButton(
            billScroll,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
        )
        }
    }

    if (askExit) {
        AlertDialog(
            onDismissRequest = { askExit = false },
            title = { Text(if (isEdit) "改动还没保存" else "这一单还没保存", fontSize = 16.sp) },
            text = {
                Text(
                    if (isEdit) "返回后刚才的改动都会丢掉，原来的单子不变。"
                    else "返回后填的瓶数、收回的空瓶、收款和备注都会丢掉。",
                    fontSize = 13.sp
                )
            },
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

    // 改单时合计和实收错开的提醒：写清楚差多少、原单差多少，别让人糊里糊涂把欠款改错
    if (askMoney) {
        AlertDialog(
            onDismissRequest = { askMoney = false },
            title = { Text("实收和合计对不上", fontSize = 16.sp) },
            text = {
                Column {
                    Text("改完这一单：合计 ¥${money2(total)}，实收 ¥${money2(paid)}", fontSize = 13.sp)
                    if (credit > 0.005) {
                        Text(
                            "会挂账 ¥${money2(credit)}" +
                                if (origCredit > 0.005) "（原单挂账 ¥${money2(origCredit)}）" else "（原单是结清的）",
                            fontSize = 13.sp,
                            color = Warn
                        )
                    } else if (over > 0.005) {
                        Text(
                            "比合计多收 ¥${money2(over)}" +
                                if (origOver > 0.005) "（原单多收 ¥${money2(origOver)}）" else "（原单是收平了的）",
                            fontSize = 13.sp,
                            color = Warn
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "如果是改了气价、实收忘了跟着改，欠款和多收金额就会被记错。确认就这样保存吗？",
                        fontSize = 12.sp,
                        color = Sub
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    askMoney = false
                    doSave()
                }) { Text("就这样保存") }
            },
            dismissButton = {
                TextButton(onClick = { askMoney = false }) { Text("回去改实收") }
            }
        )
    }

    // 预售单确认送气：一保存库存就出库、客户才算欠瓶，先问清是不是真送了
    if (askDeliver) {
        val outQty = types.sumOf { t -> (qty[t.id] ?: 0) + (depQty[t.id] ?: 0) }
        val turnQty = ret.filter { it.value > 0 }.values.sum()
        AlertDialog(
            onDismissRequest = { askDeliver = false },
            title = { Text("确认这批气已经送了？", fontSize = 16.sp) },
            text = {
                Column {
                    Text(
                        "这单原来是预售（只收了钱），确认后满瓶库存扣 $outQty 只" +
                            if (turnQty > 0) "，收回空瓶 $turnQty 只" else "",
                        fontSize = 13.sp
                    )
                    Text(
                        "客户欠瓶也会跟着算上；要是还没送，就先别关这个开关。",
                        fontSize = 12.sp,
                        color = Sub
                    )
                    Spacer(Modifier.height(4.dp))
                    // 钱和货不在同一天了，说清楚这单会落到哪一天，免得回去翻账找不到
                    Text(
                        "送气时间记成今天（${mdText(System.currentTimeMillis())}），" +
                            "这只气算今天卖的；钱还是算开单那天收的。",
                        fontSize = 12.sp,
                        color = Blue
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    askDeliver = false
                    doSave()
                }) { Text("已经送了") }
            },
            dismissButton = {
                TextButton(onClick = { askDeliver = false }) { Text("还没送") }
            }
        )
    }

    // 同一客户当天重复开单的提醒：把这客户今天的单列出来，让人一眼能判断是不是点重了
    if (askDup) {
        AlertDialog(
            onDismissRequest = { askDup = false },
            title = { Text("今天已经给「${c?.name ?: "这个客户"}」开过 ${todayBills.size} 单", fontSize = 16.sp) },
            text = {
                Column {
                    Text(
                        "今天合计 ¥${money2(todayBills.sumOf { it.total })}，最近 3 单：",
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    todayBills.take(3).forEach { b ->
                        Text(
                            "${timeOnly(b.ts)}　${b.summary}　¥${money2(b.total)}" +
                                if (b.remain > 0.005) "　还欠 ¥${money2(b.remain)}" else "",
                            fontSize = 12.sp,
                            color = Sub
                        )
                    }
                    if (todayBills.size > 3) {
                        Text("……还有 ${todayBills.size - 3} 单", fontSize = 12.sp, color = Sub)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "是不是刚才那一单已经记过了？再存一次就会重复记账。",
                        fontSize = 12.sp,
                        color = Warn
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    askDup = false
                    doSave()
                }) { Text("确实还要再开一单") }
            },
            dismissButton = {
                TextButton(onClick = { askDup = false }) { Text("回去核对") }
            }
        )
    }
}

private fun billSig(
    types: List<BottleType>,
    qty: Map<Long, Int>,
    price: Map<Long, String>,
    ret: Map<Long, Int>,
    cash: String,
    wechat: String,
    alipay: String,
    note: String,
    extras: List<Pair<String, String>>,
    deposits: Map<Long, Int>,
    depositKinds: Map<Long, String>,
    depositPrices: Map<Long, String> = emptyMap()
): String {
    val body = types.joinToString(";") { t ->
        "${t.id}:${qty[t.id] ?: 0}:${price[t.id] ?: ""}:${ret[t.id] ?: 0}"
    }
    val ex = extras.joinToString(";") { "${it.first}:${it.second}" }
    val dp = types.joinToString(";") { t ->
        "${t.id}:${deposits[t.id] ?: 0}:${depositKinds[t.id] ?: ""}:${depositPrices[t.id] ?: ""}"
    }
    return "$body|$cash|$wechat|$alipay|$note|$ex|$dp"
}

@Composable
private fun PayField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { s -> onChange(s.filter { it.isDigit() || it == '.' }) },
        label = { Text(label, fontSize = 11.sp) },
        singleLine = true,
        shape = RoundedCornerShape(10.dp),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
        colors = fieldColors()
    )
}

@Composable
internal fun SmallChip(text: String, onClick: () -> Unit) {
    Text(
        text,
        fontSize = 11.5.sp,
        color = Blue,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(BlueSoft)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}
