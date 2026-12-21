package cn.zhangheng.shuqi

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import cn.zhangheng.shuqi.ui.App
import cn.zhangheng.shuqi.ui.ShuqiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        takeCustomer(intent)
        enableEdgeToEdge()
        setContent {
            ShuqiTheme {
                App()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeCustomer(intent)
    }

    private fun takeCustomer(i: Intent?) {
        val id = i?.getLongExtra("customerId", 0L) ?: 0L
        if (id > 0L) {
            cn.zhangheng.shuqi.util.CallWatch.openCustomerId = id
            // 从通知点进来就直达客户，别再弹一次来电提示
            cn.zhangheng.shuqi.util.CallWatch.hit = null
        }
    }
}
