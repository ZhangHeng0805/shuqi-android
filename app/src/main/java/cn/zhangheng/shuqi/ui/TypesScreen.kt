package cn.zhangheng.shuqi.ui

import androidx.compose.foundation.background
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.zhangheng.shuqi.data.BottleType
import cn.zhangheng.shuqi.data.Repo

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
            subtitle = "重量、售价、充气价、押/卖瓶价都能自己定",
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
                            Text(
                                "押瓶 ¥${money(t.depositPrice)}/只　卖瓶 ¥${money(t.outPrice)}/只",
                                fontSize = 11.sp,
                                color = if (t.depositPrice > 0 || t.outPrice > 0) Sub else Warn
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
        // 押瓶价 / 卖瓶价：客户押一只满瓶退多少、直接买断一只多少钱，开单时自动带出来
        var deposit by remember(t?.id, creating) {
            mutableStateOf(t?.let { if (it.depositPrice > 0) money(it.depositPrice) else "" } ?: "")
        }
        var out by remember(t?.id, creating) {
            mutableStateOf(t?.let { if (it.outPrice > 0) money(it.outPrice) else "" } ?: "")
        }

        AlertDialog(
            onDismissRequest = { creating = false; editing = null },
            title = { Text(if (t == null) "新增气瓶种类" else "编辑 ${t.name}", fontSize = 16.sp) },
            text = {
                // 输入法一弹出来，弹窗高度被压，固定高度的输入框会被挤扁、字看不见，
                // 所以这里让它整块可滚：每行保持原高度，装不下就滚动
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("名称（大瓶 / 小瓶 / 中瓶…）", fontSize = 11.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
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
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
                        )
                        OutlinedTextField(
                            value = sell,
                            onValueChange = { sell = it.filter { c -> c.isDigit() || c == '.' } },
                            keyboardOptions = kMoney,
                            label = { Text("售价 ¥", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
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
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
                        )
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("启用", fontSize = 11.sp, color = Sub)
                            Switch(checked = active, onCheckedChange = { active = it })
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = deposit,
                            onValueChange = { deposit = it.filter { c -> c.isDigit() || c == '.' } },
                            keyboardOptions = kMoney,
                            label = { Text("押瓶价 ¥/只", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
                        )
                        OutlinedTextField(
                            value = out,
                            onValueChange = { out = it.filter { c -> c.isDigit() || c == '.' } },
                            keyboardOptions = kMoney,
                            label = { Text("卖瓶价 ¥/只", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "押瓶 = 客户押一只满瓶交的押金；卖瓶 = 直接把瓶买断的瓶钱。" +
                            "留空按 0 算，开单时押/卖瓶会自动按这个价算进合计。",
                        fontSize = 10.5.sp,
                        color = Sub
                    )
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
                            active,
                            deposit.toDoubleOrNull() ?: 0.0,
                            out.toDoubleOrNull() ?: 0.0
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
