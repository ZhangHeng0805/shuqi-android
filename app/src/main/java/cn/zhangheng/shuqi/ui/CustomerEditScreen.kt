package cn.zhangheng.shuqi.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.zhangheng.shuqi.data.AddrInput
import cn.zhangheng.shuqi.data.Repo
import cn.zhangheng.shuqi.util.Contacts
import cn.zhangheng.shuqi.util.Loc
import kotlinx.coroutines.launch


// ---------------- 客户新增 / 编辑 ----------------

@Composable
fun CustomerEditScreen(
    customerId: Long?,
    onSaved: (Long) -> Unit,
    onBack: () -> Unit,
    // 从「选客户开单」的搜索框过来时，把刚搜的名字带进来，不用再打一遍
    prefillName: String = ""
) {
    val ctx = LocalContext.current
    val existing = remember { customerId?.let { Repo.customer(it) } }
    var name by remember { mutableStateOf(existing?.name ?: prefillName) }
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

    // 从「开单」链路进来新建客户时，光标直接落在姓名栏上，进来就能打字；
    // 名字已经带过来的就不再抢焦点（那多半是接着补电话）
    val nameFocus = androidx.compose.ui.focus.FocusRequester()
    LaunchedEffect(Unit) {
        if (customerId == null && prefillName.isBlank()) {
            kotlinx.coroutines.delay(260)
            runCatching { nameFocus.requestFocus() }
        }
    }

    val startPhones = existing?.phones?.map { it.phone to it.label } ?: emptyList()
    val startAddrs = existing?.addrs?.map { AddrInput(it.addr, it.label, it.lat, it.lng) } ?: emptyList()
    // 带进来的名字算「原本就有的」，别一进页面就被当成没保存的改动、点取消还弹一次确认
    val startName = existing?.name ?: prefillName
    val dirty = name != startName ||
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
    // 选了多个号码时要等用户挑一个，先把联系人 uri 留着，挑完再拿名字
    var contactUri by remember { mutableStateOf<android.net.Uri?>(null) }

    // 姓名还空着就用通讯录里这个联系人的名字填上；已经手打过名字的不覆盖
    val fillNameFromContact: (android.net.Uri) -> Unit = { u ->
        if (name.isBlank()) {
            val n = Contacts.displayName(ctx, u).trim()
            if (n.isNotEmpty()) name = n
        }
    }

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
                    fillNameFromContact(uri)
                    contactTarget = -1
                }
                else -> {
                    contactUri = uri
                    contactNums = nums
                }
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(nameFocus),
                    colors = fieldColors()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（楼层、门口朝向、用气习惯…）", fontSize = 12.sp) },
                    minLines = 2,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors()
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
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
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
                            modifier = Modifier.weight(1f),
                            colors = fieldColors()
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

            Spacer(Modifier.height(12.dp))
        }
        BackToTopButton(
            editScroll,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 78.dp)
        )
        }

        // 保存 / 取消常驻底部：客户表单填起来长，滚到哪都能直接保存
        Row(
            Modifier
                .fillMaxWidth()
                .background(Color.White)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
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
            onDismissRequest = { contactNums = null; contactUri = null; contactTarget = -1 },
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
                                    contactUri?.let { fillNameFromContact(it) }
                                    contactNums = null
                                    contactUri = null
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
                TextButton(onClick = { contactNums = null; contactUri = null; contactTarget = -1 }) { Text("取消") }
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
internal fun PayPick(text: String, selected: Boolean, onClick: () -> Unit) {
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
