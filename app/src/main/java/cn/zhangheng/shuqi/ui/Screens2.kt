package cn.zhangheng.shuqi.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import cn.zhangheng.shuqi.data.BillLine
import cn.zhangheng.shuqi.data.BillRow
import cn.zhangheng.shuqi.data.BottleType
import cn.zhangheng.shuqi.data.CustRank
import cn.zhangheng.shuqi.data.DayReport
import cn.zhangheng.shuqi.data.FillRow
import cn.zhangheng.shuqi.data.Repo
import cn.zhangheng.shuqi.data.StockAdj
import cn.zhangheng.shuqi.data.StockLine
import cn.zhangheng.shuqi.data.TrendPoint
import kotlinx.coroutines.launch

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
            old?.lines?.forEach { put(it.typeId, it.qty) }
        }
    }
    val price = remember {
        mutableStateMapOf<Long, String>().apply {
            old?.lines?.forEach { put(it.typeId, money(it.price)) }
        }
    }
    val ret = remember {
        mutableStateMapOf<Long, Int>().apply {
            old?.returns?.forEach { (k, v) -> put(k, v) }
        }
    }

    var cash by remember { mutableStateOf(dg(old?.cash ?: 0.0)) }
    var wechat by remember { mutableStateOf(dg(old?.wechat ?: 0.0)) }
    var alipay by remember { mutableStateOf(dg(old?.alipay ?: 0.0)) }
    var note by remember { mutableStateOf(old?.note ?: "") }

    fun p(t: BottleType): Double = price[t.id]?.toDoubleOrNull() ?: t.sellPrice

    val total = types.sumOf { t -> qty[t.id]?.let { it * p(t) } ?: 0.0 }
    val paid = (cash.toDoubleOrNull() ?: 0.0) + (wechat.toDoubleOrNull() ?: 0.0) +
        (alipay.toDoubleOrNull() ?: 0.0)
    val credit = (total - paid).coerceAtLeast(0.0)

    fun sig() = billSig(types, qty, price, ret, cash, wechat, alipay, note)
    val origSig = remember { sig() }
    var askExit by remember { mutableStateOf(false) }
    val dirty = sig() != origSig
    val requestExit: () -> Unit = { if (dirty) askExit = true else onBack() }
    BackHandler { requestExit() }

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
            types.forEach { t ->
                val q = qty[t.id] ?: 0
                val have = custBottles[t.id] ?: 0
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.name, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "客户欠瓶 $have 只",
                                fontSize = 11.sp,
                                color = if (have > 0) Violet else Sub
                            )
                        }
                        OutlinedTextField(
                            value = price[t.id] ?: money(t.sellPrice),
                            onValueChange = { price[t.id] = it.filter { c -> c.isDigit() || c == '.' } },
                            keyboardOptions = kMoney,
                            singleLine = true,
                            prefix = { Text("¥", fontSize = 13.sp) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.width(96.dp)
                        )
                        Spacer(Modifier.width(8.dp))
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
                    }
                    if (q > 0) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("收回空瓶", fontSize = 12.sp, color = Ink2)
                                Text(
                                    "欠瓶记录 $have 只",
                                    fontSize = 10.5.sp,
                                    color = if (have > 0) Violet else Sub
                                )
                            }
                            NumField(value = ret[t.id] ?: 0) { ret[t.id] = it }
                        }
                        val back = ret[t.id] ?: 0
                        if (have > 0 && back != have) {
                            Spacer(Modifier.height(6.dp))
                            SmallChip("欠 $have 只全收回") { ret[t.id] = have }
                        }
                        if (back > have) {
                            Spacer(Modifier.height(6.dp))
                            Hint(
                                "比欠瓶记录的 $have 只多收了 ${back - have} 只，按实际填的记账，" +
                                    "多出的会进店里空瓶。",
                                Warn, WarnSoft
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "小计 ¥${money2(q * p(t))}",
                            fontSize = 12.sp,
                            color = Blue,
                            textAlign = TextAlign.End,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            CardBox {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("合计", "¥${money2(total)}", Blue)
                    KV("已收", "¥${money2(paid)}", Ok)
                    KV("挂账", "¥${money2(credit)}", if (credit > 0) Warn else InkDark)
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
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(4.dp))
        }
        // 回顶按钮只贴滚动区，别混进底部按钮那一行
        BackToTopButton(
            billScroll,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
        )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .background(Color.White)
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(onClick = requestExit, shape = RoundedCornerShape(12.dp)) { Text("取消") }
            Button(
                onClick = {
                    val lines = types.mapNotNull { t ->
                        val q = qty[t.id] ?: 0
                        if (q > 0) BillLine(t.id, q, p(t)) else null
                    }
                    if (lines.isEmpty()) return@Button
                    if (isEdit && billId != null) {
                        Repo.updateBill(
                            billId, lines,
                            cash.toDoubleOrNull() ?: 0.0,
                            wechat.toDoubleOrNull() ?: 0.0,
                            alipay.toDoubleOrNull() ?: 0.0,
                            ret.filter { it.value > 0 },
                            note.trim()
                        )
                    } else {
                        Repo.saveBill(
                            customerId, lines,
                            cash.toDoubleOrNull() ?: 0.0,
                            wechat.toDoubleOrNull() ?: 0.0,
                            alipay.toDoubleOrNull() ?: 0.0,
                            ret.filter { it.value > 0 },
                            note.trim()
                        )
                    }
                    onSaved()
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            ) { Text(if (isEdit) "保存修改" else "保存这一单") }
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
}

private fun billSig(
    types: List<BottleType>,
    qty: Map<Long, Int>,
    price: Map<Long, String>,
    ret: Map<Long, Int>,
    cash: String,
    wechat: String,
    alipay: String,
    note: String
): String {
    val body = types.joinToString(";") { t ->
        "${t.id}:${qty[t.id] ?: 0}:${price[t.id] ?: ""}:${ret[t.id] ?: 0}"
    }
    return "$body|$cash|$wechat|$alipay|$note"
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
        modifier = modifier
    )
}

@Composable
private fun SmallChip(text: String, onClick: () -> Unit) {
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

// ---------------- 记一笔充气 ----------------

@Composable
fun FillScreen(onSaved: () -> Unit, onBack: () -> Unit) {
    var rev by remember { mutableStateOf(0) }
    val types = remember(DataRev.v) { Repo.types() }
    val stock = remember(rev, DataRev.v) { Repo.stock().associateBy { it.type.id } }
    val qtyOut = remember { mutableStateMapOf<Long, Int>() }
    val qtyIn = remember { mutableStateMapOf<Long, Int>() }
    val price = remember { mutableStateMapOf<Long, String>() }
    var station by remember { mutableStateOf("") }
    var paid by remember { mutableStateOf("") }
    val history = remember(rev, DataRev.v) { Repo.fills(20) }
    var delFill by remember { mutableStateOf<Long?>(null) }

    fun p(t: BottleType): Double = price[t.id]?.toDoubleOrNull() ?: t.fillPrice
    val amount = types.sumOf { t -> (qtyIn[t.id] ?: 0) * p(t) }
    val paidV = paid.toDoubleOrNull() ?: 0.0
    val owe = (amount - paidV).coerceAtLeast(0.0)

    var askExit by remember { mutableStateOf(false) }
    val dirty = qtyIn.values.any { it > 0 } || qtyOut.values.any { it > 0 } || paid.isNotBlank()
    val requestExit: () -> Unit = { if (dirty) askExit = true else onBack() }
    BackHandler { requestExit() }

    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = "记一笔充气",
            subtitle = "空瓶拉去气站，换满瓶回来",
            // 充气是底部标签页，顶部返回箭头没意义，靠下面的「取消」和系统返回
            color = Violet
        )
        Box(Modifier.weight(1f)) {
        val fillScroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(fillScroll)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("气站", fontSize = 12.sp, color = Sub, modifier = Modifier.width(44.dp))
                    OutlinedTextField(
                        value = station,
                        onValueChange = { station = it },
                        placeholder = { Text("气站名字（可空）", fontSize = 13.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text("拉走空瓶 → 拉回满瓶，按拉回的瓶数算充气费。", fontSize = 11.sp, color = Sub)
            }

            types.forEach { t ->
                val s = stock[t.id]
                val empty = s?.empty ?: 0
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.name, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                            Text("库存空瓶 $empty 只　满瓶 ${s?.full ?: 0} 只", fontSize = 11.sp, color = Sub)
                        }
                        OutlinedTextField(
                            value = price[t.id] ?: money(t.fillPrice),
                            onValueChange = { price[t.id] = it.filter { c -> c.isDigit() || c == '.' } },
                            keyboardOptions = kMoney,
                            singleLine = true,
                            prefix = { Text("¥", fontSize = 13.sp) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.width(96.dp)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("拉走空瓶", fontSize = 12.sp, color = Ink2, modifier = Modifier.weight(1f))
                        Stepper(value = qtyOut[t.id] ?: 0, max = empty) { qtyOut[t.id] = it }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("拉回满瓶", fontSize = 12.sp, color = Ink2, modifier = Modifier.weight(1f))
                        Stepper(value = qtyIn[t.id] ?: 0) { nv ->
                            qtyIn[t.id] = nv
                            if ((qtyOut[t.id] ?: 0) != nv) qtyOut[t.id] = nv
                        }
                    }
                }
            }

            CardBox {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("充气费", "¥${money2(amount)}", Violet)
                    KV("已付", "¥${money2(paidV)}", Ok)
                    KV("欠气站", "¥${money2(owe)}", if (owe > 0) Warn else InkDark)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("已付", fontSize = 12.sp, color = Sub, modifier = Modifier.width(44.dp))
                    OutlinedTextField(
                        value = paid,
                        onValueChange = { paid = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        keyboardOptions = kMoney,
                        singleLine = true,
                        prefix = { Text("¥", fontSize = 13.sp) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    SmallChip("付清") { paid = if (amount > 0) money(amount) else "" }
                }
            }

            // 以往的充气都记在这里，记错了左滑能删
            if (history.isNotEmpty()) {
                SectionTitle("充气记录", "共 ${history.size} 条")
                history.forEach { f ->
                    SwipeDelete(onDelete = { delFill = f.id }) {
                        CardBox {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (f.station.isBlank()) "气站未记名" else f.station,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        dateTime(f.ts) +
                                            if (f.items.isNotBlank()) "　${f.items}" else "",
                                        fontSize = 10.5.sp,
                                        color = Sub
                                    )
                                    if (f.note.isNotBlank()) {
                                        Text(f.note, fontSize = 10.5.sp, color = Sub)
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        "¥${money2(f.amount)}",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Violet
                                    )
                                    Text(
                                        if (f.credit > 0.001) "欠气站 ¥${money2(f.credit)}" else "已付清",
                                        fontSize = 10.5.sp,
                                        color = if (f.credit > 0.001) Warn else Ok
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }

        BackToTopButton(
            fillScroll,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
        )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .background(Color.White)
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(onClick = requestExit, shape = RoundedCornerShape(12.dp)) { Text("取消") }
            Button(
                onClick = {
                    val items = types.mapNotNull { t ->
                        val i = qtyIn[t.id] ?: 0
                        val o = qtyOut[t.id] ?: 0
                        if (i > 0 || o > 0) Triple(t, i, o) else null
                    }
                    if (items.isEmpty()) return@Button
                    Repo.saveFill(station, items, paidV, "")
                    // 保存完把这一笔的输入清掉（以前是靠整页重建顺带重置的），
                    // 不清的话再点一次「保存充气」会重复记一笔
                    qtyIn.clear()
                    qtyOut.clear()
                    price.clear()
                    station = ""
                    paid = ""
                    rev++
                    onSaved()
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            ) { Text("保存充气") }
        }
    }

    if (askExit) {
        AlertDialog(
            onDismissRequest = { askExit = false },
            title = { Text("这次充气还没保存", fontSize = 16.sp) },
            text = { Text("返回后拉走/拉回的瓶数和付款都会丢掉。", fontSize = 13.sp) },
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

    val df = delFill
    if (df != null) {
        val target = history.firstOrNull { it.id == df }
        AlertDialog(
            onDismissRequest = { delFill = null },
            title = { Text("删掉这条充气记录？", fontSize = 16.sp) },
            text = {
                Text(
                    buildString {
                        if (target != null) {
                            append(dateTime(target.ts) + "　")
                            append("¥${money2(target.amount)}")
                            append("。")
                        }
                        append("删了拉走/拉回的瓶数会退回库存，欠气站的钱也一起减掉，不能撤销。")
                    },
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    Repo.deleteFill(df)
                    delFill = null
                    rev++
                }) { Text("确认删除", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { delFill = null }) { Text("不删") } }
        )
    }
}

// ---------------- 库存结存 ----------------

@Composable
fun StockScreen(onNav: (Route) -> Unit, onBack: () -> Unit) {
    var rev by remember { mutableStateOf(0) }
    val stock = remember(rev, DataRev.v) { Repo.stock() }
    var openingFor by remember { mutableStateOf<BottleType?>(null) }
    var adjFor by remember { mutableStateOf<Pair<BottleType, String>?>(null) }

    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = "库存结存",
            subtitle = "满瓶和空瓶分开算",
            back = true,
            onBack = onBack,
            action = "瓶种",
            onAction = { onNav(Route.Types) }
        )
        Box(Modifier.weight(1f)) {
        val stockScroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(stockScroll)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CardBox {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("满瓶合计", "${stock.sumOf { it.full }}", Blue)
                    KV("空瓶合计", "${stock.sumOf { it.empty }}", Ink2)
                    KV("客户欠瓶", "${stock.sumOf { it.atCustomer }}", Violet)
                }
            }

            stock.forEach { s ->
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(BlueSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                s.type.weight.toInt().toString(),
                                color = Blue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.type.name, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "卖 ¥${money(s.type.sellPrice)}　充 ¥${money(s.type.fillPrice)}　${money(s.type.weight)}kg",
                                fontSize = 11.sp,
                                color = Sub
                            )
                        }
                        Text(
                            "期初",
                            fontSize = 11.sp,
                            color = Blue,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(BlueSoft)
                                .clickable { openingFor = s.type }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "新增",
                            fontSize = 11.sp,
                            color = Ok,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(OkSoft)
                                .clickable { adjFor = s.type to "新增" }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "报废",
                            fontSize = 11.sp,
                            color = Danger,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(DangerSoft)
                                .clickable { adjFor = s.type to "报废" }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        KV("满瓶", "${s.full}", Blue)
                        KV("空瓶", "${s.empty}", Ink2)
                        KV("欠瓶", "${s.atCustomer}", Violet)
                        KV("总瓶", "${s.full + s.empty + s.atCustomer}", InkDark)
                    }
                }
            }
            val adjs = remember(rev, DataRev.v) { Repo.stockAdjusts(10) }
            if (adjs.isNotEmpty()) {
                SectionTitle("库存变动")
                adjs.forEach { a ->
                    SwipeDelete(
                        onDelete = {
                            Repo.deleteStockAdj(a.id)
                            rev++
                        }) {
                        CardBox {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    val sign = if (a.kind == "报废") "−" else "+"
                                    Text(
                                        "${a.typeName}　${a.kind}　满 ${sign}${kotlin.math.abs(a.fullDelta)}　" +
                                            "空 ${sign}${kotlin.math.abs(a.emptyDelta)}",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (a.kind == "报废") Danger else Ok
                                    )
                                    Text(
                                        dateTime(a.ts) + if (a.note.isNotBlank()) "　${a.note}" else "",
                                        fontSize = 10.5.sp,
                                        color = Sub
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Hint("满瓶＝库里有气的；空瓶＝在店里等着去气站充的；欠瓶＝客户家里还没收回的空瓶。三项加起来就是你的总瓶数。")
            Hint("「新增」是新买了瓶、「报废」是锈穿、检测不合格或丢了，两种都会直接改库存，记错了可以在下面删掉。")
            Spacer(Modifier.height(72.dp))
        }
        BackToTopButton(
            stockScroll,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
        )
        }
    }

    val adj = adjFor
    if (adj != null) {
        val type = adj.first
        val kind0 = adj.second
        val cur = stock.firstOrNull { it.type.id == type.id }
        var kind by remember(adj) { mutableStateOf(kind0) }
        var f by remember(adj) { mutableStateOf("") }
        var e by remember(adj) { mutableStateOf("") }
        var note by remember(adj) { mutableStateOf("") }
        val isScrap = kind == "报废"
        val fi = f.toIntOrNull() ?: 0
        val ei = e.toIntOrNull() ?: 0
        val over = isScrap && cur != null && (fi > cur.full || ei > cur.empty)
        AlertDialog(
            onDismissRequest = { adjFor = null },
            title = { Text("${type.name} 库存调整", fontSize = 16.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("新增", "报废").forEach { k ->
                            val on = kind == k
                            Text(
                                k,
                                fontSize = 12.sp,
                                color = if (on) Color.White else Ink2,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(
                                        when {
                                            !on -> Color(0xFFF4F6FA)
                                            k == "报废" -> Danger
                                            else -> Ok
                                        }
                                    )
                                    .clickable { kind = k }
                                    .padding(horizontal = 16.dp, vertical = 7.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (cur != null) "现在有 满 ${cur.full}　空 ${cur.empty}" else "",
                        fontSize = 11.5.sp,
                        color = Sub
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = f,
                            onValueChange = { s -> f = s.filter { it.isDigit() } },
                            keyboardOptions = kInt,
                            label = { Text("满瓶", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = e,
                            onValueChange = { s -> e = s.filter { it.isDigit() } },
                            keyboardOptions = kInt,
                            label = { Text("空瓶", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("备注（可不填）", fontSize = 11.sp) },
                        placeholder = { Text(if (isScrap) "锈穿 / 检测不合格 / 丢失" else "新买的瓶") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (over) {
                        Spacer(Modifier.height(6.dp))
                        Text("报废数超过现在的库存了，再核对一下。", fontSize = 11.5.sp, color = Danger)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (fi + ei > 0 && !over) {
                        val s = if (isScrap) -1 else 1
                        Repo.stockAdjust(type.id, s * fi, s * ei, kind, note.trim())
                        adjFor = null
                        rev++
                    }
                }) { Text("保存", color = if (over) Sub else Blue) }
            },
            dismissButton = { TextButton(onClick = { adjFor = null }) { Text("取消") } }
        )
    }

    val editing = openingFor
    if (editing != null) {
        val old = remember(editing.id) { Repo.opening(editing.id) }
        var f by remember(editing.id) { mutableStateOf(old.first.toString()) }
        var e by remember(editing.id) { mutableStateOf(old.second.toString()) }
        AlertDialog(
            onDismissRequest = { openingFor = null },
            title = { Text("${editing.name} 期初结存", fontSize = 16.sp) },
            text = {
                Column {
                    Text("刚开始用这个 App 时的库存，只填一次。", fontSize = 12.sp, color = Sub)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = f,
                            onValueChange = { s -> f = s.filter { it.isDigit() } },
                            keyboardOptions = kInt,
                            label = { Text("满瓶", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = e,
                            onValueChange = { s -> e = s.filter { it.isDigit() } },
                            keyboardOptions = kInt,
                            label = { Text("空瓶", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    Repo.setOpening(editing.id, f.toIntOrNull() ?: 0, e.toIntOrNull() ?: 0)
                    openingFor = null
                    rev++
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { openingFor = null }) { Text("取消") } }
        )
    }
}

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

    /** 每个标签各自记着自己的滚动位置，切走再回来不会跳回顶部 */
    private val scrolls = mutableMapOf<String, ScrollState>()
    fun scrollOf(tab: String): ScrollState = scrolls.getOrPut(tab) { ScrollState(0) }
}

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
    var pickWhich by remember { mutableStateOf(0) }
    var delBill by remember { mutableStateOf<Long?>(null) }
    var tab by ui.tab
    var rankDays by ui.rankDays
    var stockTab by ui.stockTab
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
        "未结清" -> dateList.filter { !it.allSettled }
        "已结清" -> dateList.filter { it.allSettled }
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
                .background(Color.White)
                .padding(horizontal = 8.dp, vertical = 6.dp),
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
                                if (dayFrom == null) dayFrom = todayStart
                                if (dayTo == null) dayTo = todayStart
                                dateFilter = "自定义"
                            } else {
                                dateFilter = d
                            }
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
            // 充气记录：按上面的日期筛，跟概览里的合计能对上
            SectionTitle("充气记录 · $dateFilter", "共 ${fillList.size} 条")
            if (fillList.isNotEmpty()) {
                Text(
                    "合计 ¥${money2(fillList.sumOf { it.amount })}　" +
                        "已付 ¥${money2(fillList.sumOf { it.paid })}　" +
                        "欠气站 ¥${money2(fillList.sumOf { it.credit })}",
                    fontSize = 11.sp,
                    color = Sub
                )
            }
            if (fillList.isEmpty()) {
                Hint("这段时间没有充气记录。", Ink2, Color(0xFFF1F3F7))
            }
            fillList.forEach { f ->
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
            CardBox {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    KV("满瓶合计", "${stockNow.sumOf { it.full }}", Blue)
                    KV("空瓶待充", "${stockNow.sumOf { it.empty }}", Ink2)
                    KV("客户欠瓶", "${stockNow.sumOf { it.atCustomer }}", Violet)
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
                }
            }
            } else {
            // 库存变更（新增 / 报废），同样按日期筛
            SectionTitle("库存变更 · $dateFilter", "共 ${adjList.size} 条")
            if (adjList.isNotEmpty()) {
                Text(
                    "新增 ${adjList.count { it.kind != "报废" }} 次　" +
                        "报废 ${adjList.count { it.kind == "报废" }} 次",
                    fontSize = 11.sp,
                    color = Sub
                )
            }
            if (adjList.isEmpty()) {
                Hint("这段时间没有新增或报废。", Ink2, Color(0xFFF1F3F7))
            }
            adjList.forEach { a ->
                CardBox(onClick = { onNav(Route.Stock) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val sign = if (a.kind == "报废") "−" else "+"
                            Text(
                                "${a.typeName}　${a.kind}　满 ${sign}${kotlin.math.abs(a.fullDelta)}　" +
                                    "空 ${sign}${kotlin.math.abs(a.emptyDelta)}",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (a.kind == "报废") Danger else Ok
                            )
                            Text(
                                dayTime(a.ts) + if (a.note.isNotBlank()) "　${a.note}" else "",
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
            SectionTitle("开单记录 · $dateFilter", "共 ${shown.size} 单")
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                FilterChip("全部", dateList.size, billFilter == "全部") { billFilter = "全部" }
                FilterChip(
                    "未结清",
                    dateList.count { !it.allSettled },
                    billFilter == "未结清"
                ) { billFilter = "未结清" }
                FilterChip(
                    "已结清",
                    dateList.count { it.allSettled },
                    billFilter == "已结清"
                ) { billFilter = "已结清" }
            }
            // 筛选后的统计：单数、瓶数（分瓶种）、金额、未结、未还瓶
            val shownQty = shown.sumOf { it.qty }
            val shownMix = remember(shown) { Repo.billQtyMix(shown.map { it.id }) }
            Text(
                "共 ${shown.size} 单　$shownQty 只" +
                    (if (shownMix.isNotBlank()) "（$shownMix）" else "") +
                    "　合计 ¥${money2(shownSum)}" +
                    if (shownOpen > 0.001) "　未结 ¥${money2(shownOpen)}" else "" +
                    if (shownDueQty > 0) "　欠瓶 $shownDueQty 只" else "",
                fontSize = 11.sp,
                color = Sub
            )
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
                                Text("${dateTime(b.ts)}　${b.summary}", fontSize = 11.sp, color = Sub)
                                if (b.note.isNotBlank()) {
                                    Text(b.note, fontSize = 10.5.sp, color = Ink2)
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("¥${money2(b.total)}", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    when {
                                        b.credit <= 0.001 -> "已现结"
                                        b.settled -> "已结清"
                                        else -> "还欠 ¥${money2(b.remain)}"
                                    },
                                    fontSize = 10.5.sp,
                                    color = if (b.credit > 0.001 && !b.settled) Warn else Ok
                                )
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

    if (pickWhich != 0) {
        val which = pickWhich
        DayPickDialog(
            title = if (which == 1) "检索开始日期" else "检索结束日期",
            init = if (which == 1) dayFrom else dayTo,
            onPick = { d ->
                if (which == 1) {
                    dayFrom = d
                    if (dayTo != null && dayTo!! < d) dayTo = d
                } else {
                    dayTo = d
                    if (dayFrom != null && dayFrom!! > d) dayFrom = d
                }
                pickWhich = 0
            },
            onDismiss = { pickWhich = 0 }
        )
    }
}

// ---------------- 气瓶种类 ----------------

@Composable
fun TypesScreen(onBack: () -> Unit) {
    var rev by remember { mutableStateOf(0) }
    val list = remember(rev, DataRev.v) { Repo.types(includeInactive = true) }
    var editing by remember { mutableStateOf<BottleType?>(null) }
    var creating by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        AppBar(
            title = "气瓶种类",
            subtitle = "重量、售价、充气价都能自己定",
            back = true,
            onBack = onBack,
            action = "＋新增",
            onAction = { creating = true }
        )
        Box(Modifier.weight(1f)) {
        val typeScroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(typeScroll)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            list.forEach { t ->
                val active = t.active
                CardBox(onClick = { editing = t }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(if (active) BlueSoft else Color(0xFFF1F3F7)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (t.weight > 0) "${t.weight.toInt()}" else "瓶",
                                color = if (active) Blue else Sub,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(t.name, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                                if (!active) {
                                    Spacer(Modifier.width(6.dp))
                                    Tag("已停用", Sub, Color(0xFFF1F3F7))
                                }
                            }
                            Text(
                                "${money(t.weight)}kg　卖 ¥${money(t.sellPrice)}　充 ¥${money(t.fillPrice)}",
                                fontSize = 11.5.sp,
                                color = Sub
                            )
                        }
                        Text("›", color = Sub, fontSize = 20.sp)
                    }
                }
            }
            Hint("停用只是不在开单页显示，历史单据和库存都还在。新增一种瓶，库存表会自动多一列。")
            Spacer(Modifier.height(72.dp))
        }
        BackToTopButton(
            typeScroll,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 18.dp)
        )
        }
    }

    if (creating || editing != null) {
        val t = editing
        var name by remember(t?.id, creating) { mutableStateOf(t?.name ?: "") }
        var weight by remember(t?.id, creating) {
            mutableStateOf(t?.let { money(it.weight) } ?: "")
        }
        var sell by remember(t?.id, creating) {
            mutableStateOf(t?.let { money(it.sellPrice) } ?: "")
        }
        var fill by remember(t?.id, creating) {
            mutableStateOf(t?.let { money(it.fillPrice) } ?: "")
        }
        var active by remember(t?.id, creating) { mutableStateOf(true) }

        AlertDialog(
            onDismissRequest = { creating = false; editing = null },
            title = { Text(if (t == null) "新增气瓶种类" else "编辑 ${t.name}", fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("名称（大瓶 / 小瓶 / 中瓶…）", fontSize = 11.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = weight,
                            onValueChange = { weight = it.filter { c -> c.isDigit() || c == '.' } },
                            keyboardOptions = kMoney,
                            label = { Text("重量 kg", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = sell,
                            onValueChange = { sell = it.filter { c -> c.isDigit() || c == '.' } },
                            keyboardOptions = kMoney,
                            label = { Text("售价 ¥", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = fill,
                            onValueChange = { fill = it.filter { c -> c.isDigit() || c == '.' } },
                            keyboardOptions = kMoney,
                            label = { Text("充气价 ¥", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("启用", fontSize = 11.sp, color = Sub)
                            Switch(checked = active, onCheckedChange = { active = it })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) {
                        Repo.saveType(
                            t?.id, name.trim(),
                            weight.toDoubleOrNull() ?: 0.0,
                            sell.toDoubleOrNull() ?: 0.0,
                            fill.toDoubleOrNull() ?: 0.0,
                            active
                        )
                        rev++
                    }
                    creating = false
                    editing = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { creating = false; editing = null }) { Text("取消") } }
        )
    }
}
