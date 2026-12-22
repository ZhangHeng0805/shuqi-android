package cn.zhangheng.shuqi.ui

import android.widget.FrameLayout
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import com.amap.api.services.core.LatLonPoint
import com.amap.api.services.route.BusRouteResult
import com.amap.api.services.route.DriveRouteResult
import com.amap.api.services.route.RideRouteResult
import com.amap.api.services.route.RouteSearch
import com.amap.api.services.route.WalkRouteResult
import cn.zhangheng.shuqi.util.Loc
import java.util.Locale

/**
 * 没装地图软件时的兜底：App 里自己画一条路线。
 * 只做路线展示（起点、终点、里程、预计时间），不做语音播报和转向级导航。
 */
@Composable
fun NavScreen(lat: Double, lng: Double, name: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val mapView = remember { MapHolder.obtain(ctx) }
    val mapHost = remember { FrameLayout(ctx) }
    // 地图就绪后补一次镜头，见下方 AndroidView.update
    val cameraPlaced = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

    var mode by remember { mutableStateOf("驾车") }
    var start by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var distM by remember { mutableStateOf(0.0) }
    var durMin by remember { mutableStateOf(0) }
    var tip by remember { mutableStateOf("正在取当前位置…") }
    val overlays = remember { mutableListOf<Polyline>() }
    val markers = remember { mutableListOf<Marker>() }
    var startMarked by remember { mutableStateOf(false) }

    /** 在地图上扎一个点：起点蓝、终点红，点一下还能看到名字 */
    fun mark(sLat: Double, sLng: Double, title: String, snippet: String, blue: Boolean) {
        val amap = mapView.map ?: return
        try {
            val m = amap.addMarker(
                MarkerOptions()
                    .position(LatLng(sLat, sLng))
                    .title(title)
                    .snippet(snippet)
                    .anchor(0.5f, 0.5f)
                    .icon(
                        BitmapDescriptorFactory.defaultMarker(
                            if (blue) BitmapDescriptorFactory.HUE_AZURE
                            else BitmapDescriptorFactory.HUE_RED
                        )
                    )
            )
            markers += m
            if (!blue) {
                try {
                    m.showInfoWindow()
                } catch (e: Exception) {
                }
            }
        } catch (e: Exception) {
        }
    }

    fun markStart(sLat: Double, sLng: Double) {
        if (startMarked) return
        startMarked = true
        mark(sLat, sLng, "我的位置", "从这里出发", blue = true)
    }

    fun markDest() {
        if (markers.any { it.title == name.ifBlank { "目的地" } }) return
        mark(lat, lng, name.ifBlank { "目的地" }, "就是这里", blue = false)
    }

    fun draw(pts: List<LatLng>, color: Int, dashed: Boolean = false) {
        val amap = mapView.map ?: return
        overlays.forEach { it.remove() }
        overlays.clear()
        if (pts.size < 2) return
        val opts = PolylineOptions().addAll(pts).width(14f).color(color)
        if (dashed) {
            try {
                opts.setDottedLine(true)
            } catch (e: Exception) {
            }
        }
        overlays += amap.addPolyline(opts)
    }

    fun fit(pts: List<LatLng>) {
        val amap = mapView.map ?: return
        if (pts.isEmpty()) return
        val b = LatLngBounds.Builder()
        pts.forEach { b.include(it) }
        try {
            amap.animateCamera(CameraUpdateFactory.newLatLngBounds(b.build(), 120), 400, null)
        } catch (e: Exception) {
            amap.animateCamera(CameraUpdateFactory.newLatLngZoom(pts.first(), 15f), 300, null)
        }
    }

    fun straight(sLat: Double, sLng: Double) {
        tip = "路线没算出来，先给你看直线方向"
        distM = com.amap.api.maps.AMapUtils.calculateLineDistance(
            LatLng(sLat, sLng), LatLng(lat, lng)
        ).toDouble()
        durMin = 0
        val pts = listOf(LatLng(sLat, sLng), LatLng(lat, lng))
        draw(pts, 0xFF8A93A2.toInt(), dashed = true)
        fit(pts)
    }

    fun calc(sLat: Double, sLng: Double, m: String) {
        tip = "正在算${m}路线…"
        val from = LatLonPoint(sLat, sLng)
        val to = LatLonPoint(lat, lng)
        val rs = RouteSearch(ctx)
        rs.setRouteSearchListener(object : RouteSearch.OnRouteSearchListener {
            override fun onBusRouteSearched(result: BusRouteResult?, code: Int) {}

            override fun onDriveRouteSearched(result: DriveRouteResult?, code: Int) {
                if (m != "驾车") return
                val path = result?.paths?.firstOrNull()
                if (code != 1000 || path == null) {
                    straight(sLat, sLng)
                    return
                }
                val pts = path.steps.flatMap { st ->
                    st.polyline?.map { LatLng(it.latitude, it.longitude) } ?: emptyList()
                }
                if (pts.size < 2) {
                    straight(sLat, sLng)
                    return
                }
                distM = path.distance.toDouble()
                durMin = (path.duration / 60f).toInt().coerceAtLeast(1)
                tip = ""
                draw(pts, 0xFF2563EB.toInt())
                fit(pts)
            }

            override fun onWalkRouteSearched(result: WalkRouteResult?, code: Int) {
                if (m != "步行") return
                val path = result?.paths?.firstOrNull()
                if (code != 1000 || path == null) {
                    straight(sLat, sLng)
                    return
                }
                val pts = path.steps.flatMap { st ->
                    st.polyline?.map { LatLng(it.latitude, it.longitude) } ?: emptyList()
                }
                if (pts.size < 2) {
                    straight(sLat, sLng)
                    return
                }
                distM = path.distance.toDouble()
                durMin = (path.duration / 60f).toInt().coerceAtLeast(1)
                tip = ""
                draw(pts, 0xFF0E9F6E.toInt())
                fit(pts)
            }

            override fun onRideRouteSearched(result: RideRouteResult?, code: Int) {
                if (m != "骑行") return
                val path = result?.paths?.firstOrNull()
                if (code != 1000 || path == null) {
                    straight(sLat, sLng)
                    return
                }
                val pts = path.steps.flatMap { st ->
                    st.polyline?.map { LatLng(it.latitude, it.longitude) } ?: emptyList()
                }
                if (pts.size < 2) {
                    straight(sLat, sLng)
                    return
                }
                distM = path.distance.toDouble()
                durMin = (path.duration / 60f).toInt().coerceAtLeast(1)
                tip = ""
                draw(pts, 0xFF6D28D9.toInt())
                fit(pts)
            }
        })
        try {
            when (m) {
                "步行" -> rs.calculateWalkRouteAsyn(
                    RouteSearch.WalkRouteQuery(RouteSearch.FromAndTo(from, to))
                )
                "骑行" -> rs.calculateRideRouteAsyn(
                    RouteSearch.RideRouteQuery(RouteSearch.FromAndTo(from, to))
                )
                else -> rs.calculateDriveRouteAsyn(
                    RouteSearch.DriveRouteQuery(
                        RouteSearch.FromAndTo(from, to),
                        RouteSearch.DRIVING_SINGLE_DEFAULT, null, null, null
                    )
                )
            }
        } catch (e: Exception) {
            straight(sLat, sLng)
        }
    }

    // 地图是复用的：进来先清空
    LaunchedEffect(Unit) {
        mapView.map?.clear()
        mapView.map?.uiSettings?.apply {
            isZoomControlsEnabled = false
            isScaleControlsEnabled = false
            isCompassEnabled = false
            isMyLocationButtonEnabled = false
            isTiltGesturesEnabled = false
        }
        mapView.map?.animateCamera(
            CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), 15f), 200, null
        )
        // 先把目的地标出来：就算定位失败，也知道送哪一户
        markers.clear()
        startMarked = false
        markDest()
        // 起点先用手上已有的位置：路线规划要联网，早 2 秒发出去就早 2 秒看到结果，
        // 不用等系统首定位（室外冷启动经常要好几秒）。精修到位了再按更准的点重算一次。
        Loc.lastKnown(ctx)?.let { (lat0, lng0) ->
            start = lat0 to lng0
            markStart(lat0, lng0)
            calc(lat0, lng0, mode)
        }
        Loc.current(ctx, onOk = { sLat, sLng ->
            val moved = start?.let { (a, b) ->
                kotlin.math.abs(a - sLat) > 1e-4 || kotlin.math.abs(b - sLng) > 1e-4
            } ?: true
            start = sLat to sLng
            markStart(sLat, sLng)
            if (moved) calc(sLat, sLng, mode)
        }, onFail = { m ->
            if (start == null) {
                tip = "$m（没有起点，先给你看终点）"
                mapView.map?.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), 15f), 300, null
                )
            }
        }, onUpdate = { sLat, sLng ->
            markStart(sLat, sLng)
            if (start == null) {
                start = sLat to sLng
                calc(sLat, sLng, mode)
            }
        })
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        mapView.onResume()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onPause()
            // 同样不 onDestroy（高德 native 销毁会崩）
            mapHost.removeAllViews()
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { mapHost },
            modifier = Modifier.fillMaxSize(),
            update = { host ->
                if (mapView.parent == null) {
                    (mapView.parent as? android.view.ViewGroup)?.removeView(mapView)
                    host.removeAllViews()
                    host.addView(
                        mapView,
                        FrameLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                }
                val amap = mapView.map ?: return@AndroidView
                amap.mapType = AMap.MAP_TYPE_NORMAL
                // 地图引擎就绪后补一次镜头：进页面那一刻 getMap() 可能还是 null，
                // LaunchedEffect 里的移动会落空，画面就会停在上一户或空白
                if (cameraPlaced.compareAndSet(false, true)) {
                    amap.moveCamera(
                        CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), 15f)
                    )
                }
            }
        )

        Box(
            Modifier
                .statusBarsPadding()
                .padding(start = 12.dp, top = 12.dp)
                .size(42.dp)
                .shadow(8.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White)
                .clickable { onBack() },
            contentAlignment = Alignment.Center
        ) {
            Text("‹", fontSize = 26.sp, color = InkDark, fontWeight = FontWeight.Bold)
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(12.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White)
                .padding(14.dp)
        ) {
            Text(
                name.ifBlank { "目的地" },
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2
            )
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    tip.isNotEmpty() -> tip
                    distM <= 0.0 -> "路线准备中…"
                    durMin > 0 -> "${km(distM)}　约 $durMin 分钟"
                    else -> km(distM)
                },
                fontSize = 12.sp,
                color = if (tip.isNotEmpty()) Sub else Ink2
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("驾车", "骑行", "步行").forEach { m ->
                    val on = mode == m
                    Text(
                        m,
                        fontSize = 12.sp,
                        color = if (on) Color.White else Ink2,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (on) Blue else Color(0xFFF4F6FA))
                            .clickable {
                                if (!on) {
                                    mode = m
                                    val s = start
                                    if (s != null) calc(s.first, s.second, m)
                                    else tip = "还没拿到起点，到窗边再点一次「回到目的地」"
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "回终点",
                    fontSize = 12.sp,
                    color = Blue,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(BlueSoft)
                        .clickable {
                            markDest()
                            mapView.map?.animateCamera(
                                CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), 16f), 300, null
                            )
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "内置简易路线：只画线和算里程，不播报。手机装了高德/百度地图时，会直接用它们。",
                fontSize = 10.5.sp,
                color = Sub,
                lineHeight = 15.sp
            )
        }
    }
}

private fun km(m: Double): String = if (m < 1000) {
    "${m.toInt()} 米"
} else {
    String.format(Locale.CHINA, "%.1f 公里", m / 1000.0)
}
