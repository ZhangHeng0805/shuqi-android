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
