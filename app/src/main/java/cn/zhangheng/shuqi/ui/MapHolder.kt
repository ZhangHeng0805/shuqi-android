package cn.zhangheng.shuqi.ui

import android.content.Context
import com.amap.api.maps.MapView
import com.amap.api.maps.MapsInitializer
import com.amap.api.services.core.ServiceSettings

/**
 * 全进程只留一个 MapView。
 *
 * 高德 9.8.3 的 native 层在这台 Android 16 机器上销毁地图引擎会直接 abort：
 * `GLMapEngine.destroyAMapEngine` → `Pointer tag for 0x... was truncated`，SIGABRT on GLThread。
 * 所以退出选点页只做 onPause + 从容器里摘下来，不调用 onDestroy（进程结束时系统自然回收）。
 */
internal object MapHolder {

    private var mapView: MapView? = null

    fun obtain(ctx: Context): MapView {
        mapView?.let { return it }
        // 合规：创建地图前必须先声明隐私协议
        MapsInitializer.updatePrivacyShow(ctx, true, true)
        MapsInitializer.updatePrivacyAgree(ctx, true)
        ServiceSettings.updatePrivacyShow(ctx, true, true)
        ServiceSettings.updatePrivacyAgree(ctx, true)
        val v = MapView(ctx)
        v.onCreate(android.os.Bundle())
        mapView = v
        return v
    }
}
