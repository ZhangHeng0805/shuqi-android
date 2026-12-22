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
import androidx.compose.runtime.saveable.Saver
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
