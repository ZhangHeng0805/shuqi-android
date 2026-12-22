package cn.zhangheng.shuqi.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.Saver


/**
 * 工作台和客户列表的滚动位置、客户搜索词放在组合外面。
 * 这样点进客户详情、开单页再退回来，还停在刚才那一页，不会跳回顶部。
 */
class HomeUi(val scroll: ScrollState = ScrollState(0))

class CustomersUi(
    val q: MutableState<String> = mutableStateOf(""),
    val listState: LazyListState = LazyListState(0, 0),
    /**
     * 下一次进客户列表时要不要直接跳到「未结算」那一段。
     * 工作台「今日要提醒」点进来用：平时列表会恢复上次的滚动位置，
     * 从工作台点进来却停在 S 段就白点了。用完即清，不影响正常返回。
     */
    val seekOpen: MutableState<Boolean> = mutableStateOf(false)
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
