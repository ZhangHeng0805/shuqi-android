package cn.zhangheng.shuqi.util

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * 定位相关：取当前坐标、把坐标翻成中文地址、唤起地图导航。
 */
object Loc {

    fun hasPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun isLocationOn(ctx: Context): Boolean {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return try {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (e: Exception) {
            false
        }
    }

    /** 手上已知的最后一个位置（GCJ02），不管多旧。地图页先用它把镜头挪过去，别让人干等。 */
    fun lastKnown(ctx: Context): Pair<Double, Double>? {
        if (!hasPermission(ctx)) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val l = bestLastKnown(lm) ?: return null
        return Coord.wgsToGcj(l.latitude, l.longitude)
    }

    /**
     * 取当前定位。为了快：
     * 1. 3 分钟内的已知位置立刻回调，不等卫星（同时后台再精修一次，明显移动了才通过 onUpdate 通知）；
     * 2. 没有近期位置时，GPS 和网络两个 provider 同时要，谁先给就用谁，最多等 7 秒；
     * 3. 还是没有就用 30 分钟内的旧位置兜底，再没有才报失败。
     */
    fun current(
        ctx: Context,
        onOk: (Double, Double) -> Unit,
        onFail: (String) -> Unit,
        onUpdate: ((Double, Double) -> Unit)? = null
    ) {
        if (!hasPermission(ctx)) {
            onFail("没有定位权限")
            return
        }
        if (!isLocationOn(ctx)) {
            onFail("手机的定位开关没打开")
            return
        }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: run {
            onFail("这个手机不支持定位")
            return
        }

        val main = Handler(Looper.getMainLooper())
        val last = bestLastKnown(lm)
        val age = if (last != null) System.currentTimeMillis() - last.time else Long.MAX_VALUE

        // 手上有近 3 分钟的位置：马上给，别让人看转圈
        if (last != null && age < 3 * 60_000L) {
            val (a, b) = Coord.wgsToGcj(last.latitude, last.longitude)
            onOk(a, b)
            if (onUpdate != null) refine(lm, main, last, onUpdate)
            return
        }

        var done = false
        var best: Location? = null
        var finishLoc: ((Location?) -> Unit)? = null

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (done) return
                if (best == null || location.time > (best?.time ?: 0L)) best = location
                finishLoc?.invoke(location)
            }

            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("deprecated")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        }

        fun finish(loc: Location?) {
            if (done) return
            done = true
            main.post {
                try {
                    lm.removeUpdates(listener)
                } catch (e: Exception) {
                }
                val pick = loc ?: best ?: last
                when {
                    pick != null && (loc != null || System.currentTimeMillis() - pick.time < 30 * 60_000L) -> {
                        val (a, b) = Coord.wgsToGcj(pick.latitude, pick.longitude)
                        onOk(a, b)
                        if (loc == null && pick === last && onUpdate != null) {
                            refine(lm, main, pick, onUpdate)
                        }
                    }
                    else -> onFail("没有取到当前定位，请到室外或窗边再点一次")
                }
            }
        }
        finishLoc = { loc -> finish(loc) }

        try {
            providers(lm).forEach { p ->
                try {
                    lm.requestLocationUpdates(p, 1_000L, 0f, listener, Looper.getMainLooper())
                } catch (e: SecurityException) {
                } catch (e: Exception) {
                }
            }
        } catch (e: SecurityException) {
            onFail("定位权限被拒绝了")
            return
        }
        main.postDelayed({ finish(null) }, 7_000)
    }

    /** 后台再精修一次：拿到更准的点、且离旧点超过 40 米才回调。 */
    private fun refine(
        lm: LocationManager,
        main: Handler,
        base: Location,
        onUpdate: (Double, Double) -> Unit
    ) {
        var fired = false
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (fired) return
                fired = true
                try {
                    lm.removeUpdates(this)
                } catch (e: Exception) {
                }
                if (location.time < base.time) return
                if (location.distanceTo(base) > 40f) {
                    val (a, b) = Coord.wgsToGcj(location.latitude, location.longitude)
                    main.post { onUpdate(a, b) }
                }
            }

            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("deprecated")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        }
        try {
            providers(lm).forEach { p ->
                try {
                    lm.requestLocationUpdates(p, 1_000L, 0f, listener, Looper.getMainLooper())
                } catch (e: Exception) {
                }
            }
            main.postDelayed({
                if (!fired) {
                    fired = true
                    try {
                        lm.removeUpdates(listener)
                    } catch (e: Exception) {
                    }
                }
            }, 5_000)
        } catch (e: Exception) {
        }
    }

    private fun providers(lm: LocationManager): List<String> {
        val out = mutableListOf<String>()
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                if (lm.isProviderEnabled(p)) out += p
            } catch (e: Exception) {
            }
        }
        if (out.isEmpty()) {
            try {
                lm.allProviders.forEach { if (it != LocationManager.PASSIVE_PROVIDER) out += it }
            } catch (e: Exception) {
            }
        }
        return out
    }

    private fun bestLastKnown(lm: LocationManager): Location? = try {
        listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        ).mapNotNull { p ->
            try {
                lm.getLastKnownLocation(p)
            } catch (e: Exception) {
                null
            }
        }.maxByOrNull { it.time }
    } catch (e: Exception) {
        null
    }

    private fun fallback(lm: LocationManager, onOk: (Double, Double) -> Unit, onFail: (String) -> Unit) {
        val best = try {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .mapNotNull { p ->
                    try {
                        lm.getLastKnownLocation(p)
                    } catch (e: SecurityException) {
                        null
                    }
                }
                .maxByOrNull { it.time }
        } catch (e: Exception) {
            null
        }
        if (best != null) {
            // 超过 10 分钟的旧位置就别用了
            if (System.currentTimeMillis() - best.time > 10 * 60 * 1000) {
                onFail("没有取到当前定位，请到室外或窗边再点一次")
            } else {
                val (gLat, gLng) = Coord.wgsToGcj(best.latitude, best.longitude)
                onOk(gLat, gLng)
            }
        } else {
            onFail("没有取到当前定位，请到室外或窗边再点一次")
        }
    }

    /**
     * 坐标 → 中文地址。取不到（无网络/无地理编码服务）就返回 null，交给调用方用坐标兜底。
     */
    fun addressOf(ctx: Context, lat: Double, lng: Double, onResult: (String?) -> Unit) {
        Thread {
            val text = try {
                @Suppress("DEPRECATION")
                val list = Geocoder(ctx, Locale.CHINA).getFromLocation(lat, lng, 1)
                list?.firstOrNull()?.let { a ->
                    val parts = listOfNotNull(
                        a.locality ?: a.adminArea,
                        a.subLocality,
                        a.thoroughfare,
                        a.subThoroughfare,
                        a.featureName?.takeIf { it != a.thoroughfare }
                    )
                    parts.distinct().joinToString("") { it.trim() }
                }
            } catch (e: Exception) {
                null
            }
            Handler(Looper.getMainLooper()).post { onResult(text?.ifBlank { null }) }
        }.start()
    }

    fun coordText(lat: Double, lng: Double): String =
        String.format(Locale.CHINA, "%.6f, %.6f", lat, lng)

    /**
     * 在地图上把这个点标出来，路线/导航方式交给用户自己在地图软件里选。
     * （不要用 navi / direction 这类接口，那会直接开始规划或播报导航）
     * @return true 已交给外部地图软件；false 一个都没装，调用方该走内置地图
     */
    fun showOnMap(ctx: Context, lat: Double, lng: Double, name: String): Boolean {
        val label = Uri.encode(name.ifBlank { "客户" })
        // 库里存的是 GCJ02：高德直接用，百度要转 BD09
        val (bLat, bLng) = Coord.gcjToBd(lat, lng)
        // 高德：打开地图并把点标出来，用户自己点「路线」
        val amap = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("androidamap://viewMap?sourceApplication=shuqi&poiname=$label&lat=$lat&lon=$lng&dev=0")
        ).setPackage("com.autonavi.minimap")
        // 百度：打点，不指定出行方式
        val baidu = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("baidumap://map/marker?location=$bLat,$bLng&title=$label&coord_type=gcj02&src=android.shuqi.gas")
        ).setPackage("com.baidu.BaiduMap")
        // 兜底：系统地图看这个点
        val geo = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("geo:$lat,$lng?q=$lat,$lng($label)")
        )
        for (i in listOf(amap, baidu, geo)) {
            try {
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (e: Exception) {
                // 没装这个地图，试下一个
            }
        }
        return false
    }
}
