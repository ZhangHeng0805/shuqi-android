package cn.zhangheng.shuqi.ui

import android.Manifest
import android.view.ViewGroup
import android.widget.FrameLayout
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.amap.api.maps.AMap
import com.amap.api.maps.AMapUtils
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.MapView
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.services.core.LatLonPoint
import com.amap.api.services.core.PoiItem
import com.amap.api.services.geocoder.GeocodeResult
import com.amap.api.services.geocoder.GeocodeSearch
import com.amap.api.services.geocoder.RegeocodeQuery
import com.amap.api.services.geocoder.RegeocodeResult
import com.amap.api.services.poisearch.PoiResult
import com.amap.api.services.poisearch.PoiSearch
import cn.zhangheng.shuqi.BuildConfig
import cn.zhangheng.shuqi.util.Loc

/** 两点直线距离（米），算不出来就给最大值排到最后。 */
private fun distanceOf(poi: PoiItem, lat: Double, lng: Double): Int {
    val p = poi.latLonPoint ?: return Int.MAX_VALUE
    return try {
        AMapUtils.calculateLineDistance(LatLng(lat, lng), LatLng(p.latitude, p.longitude)).toInt()
    } catch (e: Exception) {
        Int.MAX_VALUE
    }
}

private fun distText(m: Int): String = when {
    m == Int.MAX_VALUE -> ""
    m < 1000 -> "${m}m"
    else -> String.format(java.util.Locale.CHINA, "%.1fkm", m / 1000.0)
}

/**
 * 高德地图选点：搜地名，或在图上点一下，拿到坐标 + 地址。
 */@Composable
fun MapPickerScreen(
    initLat: Double?,
    initLng: Double?,
    initAddr: String,
    onPick: (Double, Double, String) -> Unit,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    BackHandler { onBack() }

    if (BuildConfig.AMAP_KEY.isBlank()) {
        Column(Modifier.fillMaxSize()) {
            AppBar(title = "地图选点", subtitle = "还没配置高德 Key", back = true, onBack = onBack)
            Column(Modifier.padding(16.dp)) {
                Hint(
                    "工程里还没填高德 Key，地图和搜索用不了。\n\n" +
                        "1. 去 lbs.amap.com 注册开放平台，创建应用，Key 类型选 Android；\n" +
                        "2. 包名填 cn.zhangheng.shuqi，SHA1 填你本机签名文件的指纹；\n" +
                        "3. 把拿到的 Key 写进本机 local.properties 的 AMAP_KEY=，重新编译即可。\n\n" +
                        "暂时可以先用「定位」按钮取当前坐标，地址手写。"
                )
            }
        }
        return
    }

    val mapView: MapView = remember { MapHolder.obtain(ctx) }
    val mapHost = remember { FrameLayout(ctx) }
    // 地图第一次就绪后补一次镜头，见下方 AndroidView.update
    val cameraPlaced = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

    var keyword by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<PoiItem>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var pickedLat by remember { mutableStateOf(initLat) }
    var pickedLng by remember { mutableStateOf(initLng) }
    var addrText by remember { mutableStateOf(initAddr) }
    var tip by remember { mutableStateOf<String?>(null) }
    var marker by remember { mutableStateOf<Marker?>(null) }

    var locating by remember { mutableStateOf(false) }
    var locTip by remember { mutableStateOf<String?>(null) }
    // 当前定位，用来给搜索结果按远近排序
    var curLat by remember { mutableStateOf<Double?>(null) }
    var curLng by remember { mutableStateOf<Double?>(null) }
    // 点的是现成的商铺/地名时，地址前面带上它的名字
    var pendingName by remember { mutableStateOf<String?>(null) }

    val geocode = remember {
        GeocodeSearch(ctx).apply {
            setOnGeocodeSearchListener(object : GeocodeSearch.OnGeocodeSearchListener {
                override fun onRegeocodeSearched(result: RegeocodeResult?, code: Int) {
                    val nm = pendingName
                    pendingName = null
                    if (code == 1000 && result != null) {
                        val a = result.regeocodeAddress
                        val text = a?.formatAddress?.takeIf { it.isNotBlank() }
                            ?: listOfNotNull(
                                a?.province, a?.city, a?.district, a?.township, a?.streetNumber?.street
                            ).joinToString("")
                        if (text.isNotBlank()) {
                            addrText = if (!nm.isNullOrBlank() && text != nm) "$nm（$text）" else text
                        } else if (!nm.isNullOrBlank()) {
                            addrText = nm
                        }
                    }
                }

                override fun onGeocodeSearched(result: GeocodeResult?, code: Int) {}
            })
        }
    }

    fun centerOn(amap: AMap, lat: Double, lng: Double) {
        marker?.remove()
        marker = amap.addMarker(
            MarkerOptions()
                .position(LatLng(lat, lng))
                .draggable(false)
        )
        marker?.setClickable(false)
        amap.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), 17f), 320, null)
    }

    /** 逆地理编码；name 不为空时地址前带上名字（比如「红寨米线（xx路12号）」）。 */
    fun reverse(lat: Double, lng: Double, name: String? = null) {
        pickedLat = lat
        pickedLng = lng
        tip = null
        pendingName = name?.trim()?.takeIf { it.isNotEmpty() }
        try {
            geocode.getFromLocationAsyn(
                RegeocodeQuery(LatLonPoint(lat, lng), 200f, GeocodeSearch.AMAP)
            )
        } catch (e: Exception) {
            tip = "地址解析失败，可以直接用坐标"
        }
    }

    fun search() {
        val kw = keyword.trim()
        if (kw.isEmpty()) return
        searching = true
        tip = null
        val query = PoiSearch.Query(kw, "", "")
        query.pageSize = 20
        query.pageNum = 0
        val poiSearch = PoiSearch(ctx, query)
        // 有当前定位就圈在 50 公里内、按距离排，避免出来一堆外地的同名地点
        val baseLat = curLat
        val baseLng = curLng
        if (baseLat != null && baseLng != null) {
            try {
                poiSearch.setBound(
                    PoiSearch.SearchBound(LatLonPoint(baseLat, baseLng), 50_000, true)
                )
            } catch (e: Exception) {
            }
        }
        poiSearch.setOnPoiSearchListener(object : PoiSearch.OnPoiSearchListener {
            override fun onPoiSearched(result: PoiResult?, code: Int) {
                searching = false
                if (code == 1000) {
                    val raw = result?.pois ?: emptyList()
                    results = if (baseLat != null && baseLng != null) {
                        raw.sortedBy { distanceOf(it, baseLat, baseLng) }
                    } else {
                        raw
                    }
                    if (results.isEmpty()) tip = "没搜到这个地名，换个说法试试"
                } else {
                    tip = "搜索失败（错误码 $code），多半是 Key 没开「搜索」服务或网络不通"
                }
            }

            override fun onPoiItemSearched(item: PoiItem?, code: Int) {}
        })
        try {
            poiSearch.searchPOIAsyn()
        } catch (e: Exception) {
            searching = false
            tip = "搜索失败：${e.message}"
        }
    }

    fun fetchLocation() {
        locating = true
        locTip = null
        Loc.current(
            ctx,
            onOk = { lat, lng ->
                locating = false
                curLat = lat
                curLng = lng
                centerOn(mapView.map, lat, lng)
                reverse(lat, lng)
                locTip = "已定位到当前位置"
            },
            onFail = { msg ->
                locating = false
                locTip = msg
            },
            onUpdate = { lat, lng ->
                // 后台精修到了更准的点：跟着挪，地址也刷新
                curLat = lat
                curLng = lng
                centerOn(mapView.map, lat, lng)
                reverse(lat, lng)
                locTip = "已按更准的位置校正"
            }
        )
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) fetchLocation()
        else locTip = "没给定位权限，可以手写地址，或者在地图上点一下"
    }

    fun goMyLocation() {
        if (locating) return
        if (!Loc.hasPermission(ctx)) {
            permLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            return
        }
        fetchLocation()
    }

    // 地图是复用的：进来先清掉上一次留下的点
    LaunchedEffect(Unit) {
        marker = null
        mapView.map?.clear()
        // 没有传入坐标时，把镜头挪到当前位置（不落点、不改地址）。
        // 先用手上已有的位置立刻挪过去：等系统给首个定位可能要好几秒，
        // 这段时间地图会停在上一户的位置、瓦片也要重新加载，看起来就是「地图很慢」。
        if (initLat == null) {
            Loc.lastKnown(ctx)?.let { (lat0, lng0) ->
                curLat = lat0
                curLng = lng0
                mapView.map?.moveCamera(
                    CameraUpdateFactory.newLatLngZoom(LatLng(lat0, lng0), 15f)
                )
            }
            if (Loc.hasPermission(ctx)) {
                Loc.current(ctx, onOk = { lat, lng ->
                    curLat = lat
                    curLng = lng
                    if (marker == null) {
                        mapView.map?.animateCamera(
                            CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), 15f), 400, null
                        )
                    }
                }, onFail = { }, onUpdate = { lat, lng ->
                    curLat = lat
                    curLng = lng
                })
            }
        }
    }

    // 地图跟随页面生命周期（复用同一个 MapView，不销毁）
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
            // 只从窗口上摘下来，不 onDestroy（高德 native 销毁会崩）
            mapHost.removeAllViews()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            AndroidView(
                factory = { mapHost },
                modifier = Modifier.fillMaxSize(),
                update = { host ->
                    if (mapView.parent == null) {
                        (mapView.parent as? ViewGroup)?.removeView(mapView)
                        host.removeAllViews()
                        host.addView(
                            mapView,
                            FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                    val amap = mapView.map ?: return@AndroidView
                    // 用自带控件显得老气，全部关掉，自己画
                    amap.mapType = AMap.MAP_TYPE_NORMAL
                    amap.uiSettings.apply {
                        isZoomControlsEnabled = false
                        isScaleControlsEnabled = false
                        isCompassEnabled = false
                        isMyLocationButtonEnabled = false
                        isTiltGesturesEnabled = false
                    }
                    // 地图上原有的商铺/地名标注可以直接点，点中就选这个位置
                    amap.setTouchPoiEnable(true)
                    amap.setOnPOIClickListener(object : AMap.OnPOIClickListener {
                        override fun onPOIClick(poi: com.amap.api.maps.model.Poi?) {
                            val p = poi?.coordinate ?: return
                            val nm = poi.name?.trim().orEmpty()
                            centerOn(amap, p.latitude, p.longitude)
                            reverse(p.latitude, p.longitude, nm)
                        }
                    })
                    // 自己那个落点标记不吃点击（返回 false = 不消费，继续走地图点击）
                    amap.setOnMarkerClickListener { false }
                    amap.setOnMapClickListener { latLng ->
                        centerOn(amap, latLng.latitude, latLng.longitude)
                        reverse(latLng.latitude, latLng.longitude)
                    }
                    if (initLat != null && initLng != null && marker == null) {
                        centerOn(amap, initLat, initLng)
                    } else if (initLat == null && cameraPlaced.compareAndSet(false, true)) {
                        // 地图引擎刚就绪时补一次镜头：LaunchedEffect 里那次可能发生在地图
                        // 还没 attach、getMap() 还是 null 的时候，那次移动会被丢掉，
                        // 于是进来先是白屏/别的城市，等好几秒才跳到本地
                        Loc.lastKnown(ctx)?.let { (la, lb) ->
                            amap.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(la, lb), 15f))
                        }
                    }
                }
            )

            // 顶部：返回 + 搜索
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(42.dp)
                            .shadow(8.dp, CircleShape)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable { onBack() },
                        contentAlignment = Alignment.Center
                    ) { Text("‹", fontSize = 24.sp, color = InkDark, fontWeight = FontWeight.Bold) }

                    Spacer(Modifier.width(10.dp))

                    OutlinedTextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        placeholder = { Text("搜小区 / 村 / 店名", fontSize = 13.sp, color = Sub) },
                        leadingIcon = { Text("🔍", fontSize = 14.sp) },
                        trailingIcon = {
                            // 搜索中只转圈；平时右边是「清空 + 搜索」，清空按不到就白占地方，有字才出现
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (searching) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = Blue
                                    )
                                } else {
                                    ClearTrailing(keyword) { keyword = "" }
                                    Text(
                                        "搜索",
                                        fontSize = 13.sp,
                                        color = Blue,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(20.dp))
                                            .clickable { search() }
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.White,
                            unfocusedContainerColor = Color.White,
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .shadow(8.dp, RoundedCornerShape(24.dp))
                    )
                }

                if (results.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .shadow(10.dp, RoundedCornerShape(16.dp))
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White)
                            .verticalScroll(rememberScrollState())
                    ) {
                        results.forEachIndexed { i, poi ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val p = poi.latLonPoint ?: return@clickable
                                        results = emptyList()
                                        keyword = ""
                                        addrText = poi.title ?: ""
                                        pickedLat = p.latitude
                                        pickedLng = p.longitude
                                        centerOn(mapView.map, p.latitude, p.longitude)
                                        reverse(p.latitude, p.longitude)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        poi.title ?: "未命名",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = InkDark
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        (poi.provinceName ?: "") + (poi.cityName ?: "") +
                                            (poi.adName ?: "") + (poi.snippet ?: ""),
                                        fontSize = 11.sp,
                                        color = Sub,
                                        maxLines = 1
                                    )
                                }
                                val cl = curLat
                                val cg = curLng
                                if (cl != null && cg != null) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        distText(distanceOf(poi, cl, cg)),
                                        fontSize = 10.5.sp,
                                        color = Blue
                                    )
                                }
                            }
                            if (i != results.lastIndex) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp)
                                        .height(1.dp)
                                        .background(LineColor)
                                )
                            }
                        }
                    }
                }
            }

            // 右侧：缩放 + 回到当前位置
            Column(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = 14.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (locating) {
                    Text(
                        "定位中…",
                        fontSize = 11.sp,
                        color = Blue,
                        modifier = Modifier
                            .shadow(6.dp, RoundedCornerShape(12.dp))
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                Column(
                    Modifier
                        .shadow(8.dp, RoundedCornerShape(14.dp))
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White)
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clickable {
                                mapView.map?.animateCamera(CameraUpdateFactory.zoomIn(), 200, null)
                            },
                        contentAlignment = Alignment.Center
                    ) { Text("＋", fontSize = 18.sp, color = InkDark, fontWeight = FontWeight.Bold) }
                    Box(Modifier.width(40.dp).height(1.dp).background(LineColor))
                    Box(
                        Modifier
                            .size(40.dp)
                            .clickable {
                                mapView.map?.animateCamera(CameraUpdateFactory.zoomOut(), 200, null)
                            },
                        contentAlignment = Alignment.Center
                    ) { Text("－", fontSize = 18.sp, color = InkDark, fontWeight = FontWeight.Bold) }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .shadow(8.dp, RoundedCornerShape(20.dp))
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White)
                        .clickable { goMyLocation() }
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Text("◎", fontSize = 15.sp, color = Blue)
                    Spacer(Modifier.width(5.dp))
                    Text("当前位置", fontSize = 12.5.sp, color = Blue, fontWeight = FontWeight.Medium)
                }
            }
        }

        // 底部：地址卡 + 操作
        Column(
            Modifier
                .fillMaxWidth()
                .shadow(16.dp, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .background(Color.White)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(LineColor)
            )
            Spacer(Modifier.height(12.dp))

            Text(
                if (addrText.isNotBlank()) addrText else "在地图上点一下，或者搜地名",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = InkDark,
                maxLines = 2
            )
            if (pickedLat != null && pickedLng != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "坐标 " + Loc.coordText(pickedLat!!, pickedLng!!),
                    fontSize = 11.sp,
                    color = Sub
                )
            }
            if (tip != null) {
                Spacer(Modifier.height(6.dp))
                Text(tip!!, fontSize = 11.5.sp, color = Warn)
            }
            if (locTip != null) {
                Spacer(Modifier.height(6.dp))
                Text(locTip!!, fontSize = 11.5.sp, color = Sub)
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFFF1F3F7))
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center
                ) { Text("取消", color = Ink2, fontSize = 14.sp) }

                Box(
                    Modifier
                        .weight(2f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (pickedLat != null) Blue else Color(0xFFB8C6E6))
                        .clickable {
                            val lat = pickedLat
                            val lng = pickedLng
                            if (lat != null && lng != null) {
                                onPick(lat, lng, addrText.ifBlank { Loc.coordText(lat, lng) })
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "用这个点",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
