package cn.zhangheng.shuqi.ui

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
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
import cn.zhangheng.shuqi.data.StockAdj

// ---------------- 库存结存 ----------------

@Composable
fun StockScreen(onNav: (Route) -> Unit, onBack: () -> Unit) {
    var rev by remember { mutableStateOf(0) }
    val stock = remember(rev, DataRev.v) { Repo.stock() }
    var openingFor by remember { mutableStateOf<BottleType?>(null) }
    var adjFor by remember { mutableStateOf<Pair<BottleType, String>?>(null) }
    // 买瓶 / 退瓶 / 押瓶 / 卖瓶 的录入弹窗，null 表示没打开
    var moveKind by remember { mutableStateOf<String?>(null) }
    // 左滑删掉的候选，点了「删除」先问一句再真删
    var delAdj by remember { mutableStateOf<StockAdj?>(null) }
    // 点卡片进去改金额 / 数量 / 备注
    var editAdj by remember { mutableStateOf<StockAdj?>(null) }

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

            // 瓶进出：买瓶、退瓶进来，押瓶、卖瓶出去，都能顺手记一笔钱
            CardBox {
                Text("瓶进出", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = InkDark)
                Spacer(Modifier.height(3.dp))
                Text(
                    "买瓶、退瓶让库存变多；押瓶、卖瓶让库存变少。钱可以不填，填了就记在今日统计里。",
                    fontSize = 11.sp,
                    color = Sub
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MoveButton("买瓶", Ok, OkSoft, Modifier.weight(1f)) {
                        moveKind = "买瓶"
                    }
                    MoveButton("退瓶", Blue, BlueSoft, Modifier.weight(1f)) {
                        moveKind = "退瓶"
                    }
                    MoveButton("押瓶", Violet, VioletSoft, Modifier.weight(1f)) {
                        moveKind = "押瓶"
                    }
                    MoveButton("卖瓶", Warn, WarnSoft, Modifier.weight(1f)) {
                        moveKind = "卖瓶"
                    }
                }
                Spacer(Modifier.height(8.dp))
                val flow = remember(rev, DataRev.v) { Repo.bottleFlow(todayStart(), Long.MAX_VALUE) }
                if (flow.isEmpty) {
                    Text("今天还没有瓶进出", fontSize = 11.sp, color = Sub)
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("今天", fontSize = 11.sp, color = Sub)
                        Spacer(Modifier.weight(1f))
                        Text(
                            "净 ${if (flow.net >= 0) "+" else "−"}¥${money2(kotlin.math.abs(flow.net))}",
                            fontSize = 11.sp,
                            color = if (flow.net >= 0) Ok else Warn,
                            style = TNUM
                        )
                    }
                    // 按瓶种拆开，大瓶小瓶各一行
                    if (flow.types.isEmpty()) {
                        Text(bottleFlowText(flow), fontSize = 11.sp, color = Ink2, lineHeight = 16.sp, style = TNUM)
                    } else {
                        flow.types.forEach { ft ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(ft.typeName, fontSize = 11.sp, color = Sub, lineHeight = 16.sp, modifier = Modifier.width(34.dp))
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
                    // 从账单上来的（押瓶 / 卖瓶）不给左滑删：撤它得回那张单上改，
                    // 单删一条展示记录库存会来回跳。
                    if (a.billId > 0L) {
                        AdjCard(a)
                    } else {
                        SwipeDelete(
                            onDelete = { delAdj = a }) {
                            AdjCard(a, onEdit = { editAdj = a })
                        }
                    }
                }
            }

            Hint("满瓶＝库里有气的；空瓶＝在店里等着去气站充的；欠瓶＝客户家里还没收回的空瓶。三项加起来就是你的总瓶数。")
            Hint("「瓶进出」记买瓶、退瓶、押瓶、卖瓶，库存和钱一起动；「报废」是锈穿、检测不合格或丢了，只动库存。记错了在下面那条上左滑删掉。")
            Hint("开单时顺手押出去、卖断的瓶也列在上面，后面跟着客户名；这种要从原单上改，左滑删不了。")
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

    // 删库存变动：库存和当天汇总会一起回滚，动手前问一句
    val da = delAdj
    if (da != null) {
        AlertDialog(
            onDismissRequest = { delAdj = null },
            title = { Text("删掉这条库存变动？", fontSize = 16.sp) },
            text = {
                Column {
                    Text(
                        "${da.typeName}　${da.kind}　" + buildString {
                            if (da.fullDelta != 0) append("满 ${if (da.fullDelta > 0) "+" else "−"}${kotlin.math.abs(da.fullDelta)}")
                            if (da.emptyDelta != 0) {
                                if (isNotEmpty()) append("　")
                                append("空 ${if (da.emptyDelta > 0) "+" else "−"}${kotlin.math.abs(da.emptyDelta)}")
                            }
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        buildString {
                            append(dateTime(da.ts))
                            if (da.amount > 0.001) append("　¥${money2(da.amount)}")
                            if (da.note.isNotBlank()) append("　${da.note}")
                        },
                        fontSize = 11.5.sp,
                        color = Sub,
                        lineHeight = 17.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Hint("删了库存会按这条反着算回去，当天汇总也一起重算，不能撤销。", Danger, DangerSoft)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = da.id
                    delAdj = null
                    Repo.deleteStockAdj(id)
                    rev++
                }) { Text("确认删除", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { delAdj = null }) { Text("不删") }
            }
        )
    }

    // 改一条手记的库存变动：金额当时忘填、数量记错，都从这里补/改
    val ea = editAdj
    if (ea != null) {
        val kinds = listOf("买瓶", "退瓶", "押瓶", "卖瓶", "报废")
        var kind by remember(ea) { mutableStateOf(ea.kind.ifBlank { "买瓶" }) }
        var typeId by remember(ea) {
            mutableStateOf(
                stock.firstOrNull { it.type.name == ea.typeName }?.type?.id
                    ?: stock.firstOrNull()?.type?.id ?: 0L
            )
        }
        var onFull by remember(ea) { mutableStateOf(ea.fullDelta != 0 || ea.emptyDelta == 0) }
        var qty by remember(ea) {
            mutableStateOf(
                kotlin.math.abs(if (ea.fullDelta != 0) ea.fullDelta else ea.emptyDelta).toString()
            )
        }
        var amt by remember(ea) {
            mutableStateOf(
                when {
                    ea.amount <= 0.0 -> ""
                    ea.amount % 1.0 == 0.0 -> ea.amount.toInt().toString()
                    else -> ea.amount.toString()
                }
            )
        }
        var note by remember(ea) { mutableStateOf(ea.note) }
        val q = qty.toIntOrNull() ?: 0
        val amtVal = amt.toDoubleOrNull() ?: 0.0
        val inStock = kind == "买瓶" || kind == "退瓶"
        val noMoney = kind == "报废"
        val sign = if (inStock) 1 else -1
        val fullD = if (q <= 0 || !onFull) 0 else sign * q
        val emptyD = if (q <= 0 || onFull) 0 else sign * q
        val cur = stock.firstOrNull { it.type.id == typeId }
        val afterFull = (cur?.full ?: 0) + fullD
        val afterEmpty = (cur?.empty ?: 0) + emptyD
        val bad = q <= 0 || afterFull < 0 || afterEmpty < 0
        AlertDialog(
            onDismissRequest = { editAdj = null },
            title = { Text("改这条库存变动", fontSize = 16.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "${dateTime(ea.ts)} 记的，改完库存和当天汇总会一起重算。",
                        fontSize = 11.5.sp,
                        color = Sub
                    )
                    Spacer(Modifier.height(8.dp))
                    // 瓶种
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        stock.forEach { s ->
                            val on = typeId == s.type.id
                            Text(
                                s.type.name,
                                fontSize = 12.sp,
                                color = if (on) Color.White else Ink2,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (on) Blue else Color(0xFFF4F6FA))
                                    .clickable { typeId = s.type.id }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    // 动作：决定库存是加还是减、钱是收还是付
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        kinds.forEach { k ->
                            val on = k == kind
                            Text(
                                k,
                                fontSize = 11.5.sp,
                                color = if (on) Color.White else Ink2,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (on) Blue else Color(0xFFF4F6FA))
                                    .clickable { kind = k }
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("动的是", fontSize = 11.sp, color = Sub)
                        Spacer(Modifier.width(8.dp))
                        listOf(true, false).forEach { f ->
                            val on = f == onFull
                            Text(
                                if (f) "满瓶" else "空瓶",
                                fontSize = 12.sp,
                                color = if (on) Color.White else Ink2,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (on) Blue else Color(0xFFF4F6FA))
                                    .clickable { onFull = f }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = qty,
                            onValueChange = { s -> qty = s.filter { it.isDigit() }.take(4) },
                            keyboardOptions = kInt,
                            label = { Text("数量（只）", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
                        )
                        OutlinedTextField(
                            value = amt,
                            onValueChange = { s -> amt = s.filter { ch -> ch.isDigit() || ch == '.' } },
                            keyboardOptions = kMoney,
                            enabled = !noMoney,
                            label = {
                                Text(
                                    when {
                                        noMoney -> "报废不记钱"
                                        inStock -> "花了多少"
                                        else -> "收了多少"
                                    },
                                    fontSize = 11.sp
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("备注（可不填）", fontSize = 11.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )
                    if (cur != null && q > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            buildString {
                                if (onFull) append("满瓶 ${cur.full} → $afterFull")
                                else append("空瓶 ${cur.empty} → $afterEmpty")
                            },
                            fontSize = 11.5.sp,
                            color = if (bad) Danger else Ink2
                        )
                    }
                    if (bad) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (q <= 0) "数量要大于 0。" else "这么改库存会变成负数，先核对一下数量。",
                            fontSize = 11.5.sp,
                            color = Danger
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (!bad) {
                        Repo.updateStockAdj(
                            id = ea.id,
                            typeId = typeId,
                            fullDelta = fullD,
                            emptyDelta = emptyD,
                            kind = kind,
                            note = note.trim(),
                            amount = if (noMoney) 0.0 else amtVal
                        )
                        editAdj = null
                        rev++
                    }
                }) { Text("保存", color = if (bad) Sub else Blue) }
            },
            dismissButton = { TextButton(onClick = { editAdj = null }) { Text("取消") } }
        )
    }

    val adj = adjFor
    if (adj != null) {
        val type = adj.first
        val cur = stock.firstOrNull { it.type.id == type.id }
        var f by remember(adj) { mutableStateOf("") }
        var e by remember(adj) { mutableStateOf("") }
        var note by remember(adj) { mutableStateOf("") }
        val fi = f.toIntOrNull() ?: 0
        val ei = e.toIntOrNull() ?: 0
        val over = cur != null && (fi > cur.full || ei > cur.empty)
        AlertDialog(
            onDismissRequest = { adjFor = null },
            title = { Text("${type.name} 报废", fontSize = 16.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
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
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
                        )
                        OutlinedTextField(
                            value = e,
                            onValueChange = { s -> e = s.filter { it.isDigit() } },
                            keyboardOptions = kInt,
                            label = { Text("空瓶", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("备注（可不填）", fontSize = 11.sp) },
                        placeholder = { Text("锈穿 / 检测不合格 / 丢失") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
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
                        Repo.stockAdjust(type.id, -fi, -ei, "报废", note.trim())
                        adjFor = null
                        rev++
                    }
                }) { Text("保存", color = if (over) Sub else Blue) }
            },
            dismissButton = { TextButton(onClick = { adjFor = null }) { Text("取消") } }
        )
    }

    val mk = moveKind
    if (mk != null) {
        var type by remember(mk) { mutableStateOf(stock.firstOrNull()?.type) }
        // 动的是满瓶还是空瓶：买瓶默认满瓶，退瓶默认空瓶，押瓶/卖瓶默认满瓶，都能改
        var onFull by remember(mk) { mutableStateOf(mk != "退瓶") }
        var qty by remember(mk) { mutableStateOf("") }
        var amt by remember(mk) { mutableStateOf("") }
        var note by remember(mk) { mutableStateOf("") }
        val q = qty.toIntOrNull() ?: 0
        val a = amt.toDoubleOrNull() ?: 0.0
        val inStock = mk == "买瓶" || mk == "退瓶"
        val cur = stock.firstOrNull { it.type.id == type?.id }
        // 扣库存时只能扣到现有的那一类：满瓶扣空瓶、空瓶扣满瓶都会扣成负数
        val short = !inStock && cur != null && q > (if (onFull) cur.full else cur.empty)
        val fullD = if (q == 0 || !onFull) 0 else if (inStock) q else -q
        val emptyD = if (q == 0 || onFull) 0 else if (inStock) q else -q
        val afterFull = (cur?.full ?: 0) + fullD
        val afterEmpty = (cur?.empty ?: 0) + emptyD
        AlertDialog(
            onDismissRequest = { moveKind = null },
            title = { Text(mk, fontSize = 16.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        run {
                            val kindWord = if (onFull) "满瓶" else "空瓶"
                            val moveWord = if (inStock) "加上去" else "减下去"
                            val moneyWord = if (inStock) "钱花出去" else "钱收进来"
                            val scene = when (mk) {
                                "买瓶" -> "从气站买瓶回来"
                                "退瓶" -> "客户把瓶退回来，或者退给气站"
                                "押瓶" -> "客户押钱拿走瓶"
                                else -> "客户直接买走瓶"
                            }
                            "$scene。这次动的是$kindWord，${kindWord}库存$moveWord，$moneyWord。"
                        },
                        fontSize = 11.5.sp,
                        color = Sub
                    )
                    Spacer(Modifier.height(8.dp))
                    // 瓶种
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        stock.forEach { s ->
                            val on = type?.id == s.type.id
                            Text(
                                s.type.name,
                                fontSize = 12.sp,
                                color = if (on) Color.White else Ink2,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (on) Blue else Color(0xFFF4F6FA))
                                    .clickable { type = s.type }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    // 满瓶还是空瓶：默认按各动作的常规走法，想改就点一下
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("动的是", fontSize = 11.sp, color = Sub)
                        Spacer(Modifier.width(8.dp))
                        listOf(true, false).forEach { f ->
                            val on = f == onFull
                            Text(
                                if (f) "满瓶" else "空瓶",
                                fontSize = 12.sp,
                                color = if (on) Color.White else Ink2,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (on) Blue else Color(0xFFF4F6FA))
                                    .clickable { onFull = f }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("库存按这个增减", fontSize = 10.5.sp, color = Sub)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = qty,
                            onValueChange = { s -> qty = s.filter { it.isDigit() }.take(4) },
                            keyboardOptions = kInt,
                            label = { Text("数量（只）", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
                        )
                        OutlinedTextField(
                            value = amt,
                            onValueChange = { s -> amt = s.filter { ch -> ch.isDigit() || ch == '.' } },
                            keyboardOptions = kMoney,
                            label = { Text(if (inStock) "花了多少（可不填）" else "收了多少（可不填）", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("备注（可不填）", fontSize = 11.sp) },
                        placeholder = { Text("哪个客户 / 哪个气站") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )
                    if (cur != null && q > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (onFull) "满瓶 ${cur.full} → $afterFull" else "空瓶 ${cur.empty} → $afterEmpty",
                            fontSize = 11.5.sp,
                            color = if (short) Danger else Ink2
                        )
                    }
                    if (short) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (onFull) "满瓶不够扣，先核对一下数量。" else "空瓶不够扣，先核对一下数量。",
                            fontSize = 11.5.sp,
                            color = Danger
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val t = type
                    if (t != null && q > 0 && !short) {
                        Repo.stockAdjust(t.id, fullD, emptyD, mk, note.trim(), a)
                        moveKind = null
                        rev++
                    }
                }) { Text("保存", color = if (short || q <= 0) Sub else Blue) }
            },
            dismissButton = { TextButton(onClick = { moveKind = null }) { Text("取消") } }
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
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
                        )
                        OutlinedTextField(
                            value = e,
                            onValueChange = { s -> e = s.filter { it.isDigit() } },
                            keyboardOptions = kInt,
                            label = { Text("空瓶", fontSize = 11.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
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

/** 瓶进出那四个小按钮：浅底彩字，一行四个等宽 */
@Composable
private fun MoveButton(
    text: String,
    fg: Color,
    bg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = fg)
    }
}

/** 「库存变动」里的一行：手记的调整和开单押/卖瓶共用这一张卡片 */
@Composable
private fun AdjCard(a: StockAdj, onEdit: (() -> Unit)? = null) {
    CardBox(onClick = onEdit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val down = a.kind == "报废" || a.kind == "押瓶" || a.kind == "卖瓶"
                fun sign(v: Int) = if (v > 0) "+" else "−"
                val cnt = buildString {
                    if (a.fullDelta != 0) append("满 ${sign(a.fullDelta)}${kotlin.math.abs(a.fullDelta)}")
                    if (a.emptyDelta != 0) {
                        if (isNotEmpty()) append("　")
                        append("空 ${sign(a.emptyDelta)}${kotlin.math.abs(a.emptyDelta)}")
                    }
                }
                Text(
                    "${a.typeName}　${a.kind}　$cnt",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = when {
                        a.kind == "报废" -> Danger
                        a.kind == "押瓶" || a.kind == "卖瓶" -> Violet
                        else -> Ok
                    }
                )
                val tail = buildString {
                    // 买瓶、退瓶是花出去，押瓶、卖瓶是收进来
                    if (a.amount > 0) {
                        append(if (down) "　收 ¥${money(a.amount)}" else "　花 ¥${money(a.amount)}")
                    }
                    if (a.note.isNotBlank()) {
                        // 账单上来的那条 note 存的是客户名，标一下免得看着像随手写的备注
                        append(if (a.billId > 0L) "　客户 ${a.note}" else "　${a.note}")
                    }
                }
                Text(
                    dateTime(a.ts) + tail,
                    fontSize = 10.5.sp,
                    color = Sub
                )
            }
            // 手记的那几条点开能改金额 / 数量 / 备注；账单上来的要回原单改
            if (onEdit != null) {
                Text("改 ›", fontSize = 11.sp, color = Blue)
            }
        }
    }
}
