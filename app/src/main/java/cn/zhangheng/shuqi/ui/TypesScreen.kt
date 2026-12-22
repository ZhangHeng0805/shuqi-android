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
