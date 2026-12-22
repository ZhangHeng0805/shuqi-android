package cn.zhangheng.shuqi.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import cn.zhangheng.shuqi.BuildConfig
import cn.zhangheng.shuqi.data.AddrInput
import cn.zhangheng.shuqi.data.BillRow
import cn.zhangheng.shuqi.data.BottleType
import cn.zhangheng.shuqi.data.CustStats
import cn.zhangheng.shuqi.data.CustomerBrief
import cn.zhangheng.shuqi.data.CustomerDetail
import cn.zhangheng.shuqi.data.RepayRow
import cn.zhangheng.shuqi.data.Repo
import cn.zhangheng.shuqi.data.ReturnRow
import cn.zhangheng.shuqi.util.CallWatch
import cn.zhangheng.shuqi.util.Contacts
import cn.zhangheng.shuqi.util.Loc
import cn.zhangheng.shuqi.util.Pinyin
import kotlinx.coroutines.launch
import java.text.Collator
import java.util.Locale


/**
 * 工作台和客户列表的滚动位置、客户搜索词放在组合外面。
 * 这样点进客户详情、开单页再退回来，还停在刚才那一页，不会跳回顶部。
 */
class HomeUi(val scroll: ScrollState = ScrollState(0))

class CustomersUi(
    val q: MutableState<String> = mutableStateOf(""),
    val listState: LazyListState = LazyListState(0, 0)
)

/** 进程被系统回收后重建时，工作台还停在原来那一屏 */
val HomeUiSaver: Saver<HomeUi, Int> = Saver(
    save = { it.scroll.value },
    restore = { HomeUi(ScrollState(it)) }
)

/** 客户列表：搜索词 + 列表滚动位置一起存 */
val CustomersUiSaver: Saver<CustomersUi, Any> = Saver(
    save = {
        arrayListOf<Any>(
            it.q.value,
            it.listState.firstVisibleItemIndex,
            it.listState.firstVisibleItemScrollOffset
        )
    },
    restore = { v ->
        @Suppress("UNCHECKED_CAST")
        val a = v as List<Any>
        CustomersUi(
            mutableStateOf(a[0] as String),
            LazyListState(a[1] as Int, a[2] as Int)
        )
    }
)
