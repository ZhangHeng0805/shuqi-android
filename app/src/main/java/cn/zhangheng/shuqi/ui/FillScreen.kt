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
