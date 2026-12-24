package cn.zhangheng.shuqi

import android.app.Application
import cn.zhangheng.shuqi.data.Repo

/**
 * 进程入口。
 *
 * 以前 Repo 是在 App() 的 composition 里 init 的，正常路径没问题，
 * 但来电广播这类系统回调有可能抢在首帧之前用到 Repo，那时 helper 还是 null 会直接崩。
 * 放到 Application 里最稳，Composable 里再调一次也无害（init 是幂等的）。
 */
class ShuqiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Repo.init(this)
        // 上次开着来电识别的，新进程一起来就接回去，不用再进首页点一次
        cn.zhangheng.shuqi.util.CallWatch.autoStart(this)
    }
}
