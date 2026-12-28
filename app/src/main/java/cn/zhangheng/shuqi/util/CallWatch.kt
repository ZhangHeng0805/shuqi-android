package cn.zhangheng.shuqi.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.telephony.TelephonyManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import cn.zhangheng.shuqi.MainActivity
import cn.zhangheng.shuqi.data.Repo

/**
 * 来电识别：来电号码对上客户簿就打提示。
 * 只监听系统来电广播，不读通话内容；App 被强杀后监听到失效，重开 App 自动恢复。
 */
object CallWatch {

    /** 识别到老客户，界面弹窗用 */
    data class Hit(
        val customerId: Long,
        val name: String,
        val number: String,
        val debt: Double,
        val bottles: Int,
        /** 最近一次开单：时间、金额、还欠多少、瓶数摘要；没开过单就是 null */
        val lastTs: Long? = null,
        val lastTotal: Double = 0.0,
        val lastRemain: Double = 0.0,
        val lastSummary: String = ""
    ) {
        /** 「12月20日 14:59　¥145.00　还欠 ¥145.00」 */
        val lastText: String
            get() {
                if (lastTs == null) return "还没有开单记录"
                val t = java.text.SimpleDateFormat("M月d日 HH:mm", java.util.Locale.CHINA)
                    .format(java.util.Date(lastTs))
                return buildString {
                    append(t)
                    append("　¥")
                    append("%.2f".format(lastTotal))
                    if (lastSummary.isNotBlank()) append("　").append(lastSummary)
                    if (lastRemain > 0.001) {
                        append("　还欠 ¥").append("%.2f".format(lastRemain))
                    } else {
                        append("　已结清")
                    }
                }
            }
    }

    var hit by mutableStateOf<Hit?>(null)
    /** 从通知点进来要打开的客户 */
    var openCustomerId by mutableLongStateOf(0L)
    /** 来电记录有新条目就 +1，首页那张「来电记录」卡片据此刷新 */
    var rev by mutableIntStateOf(0)

    private var receiver: BroadcastReceiver? = null

    fun isOn(): Boolean = receiver != null

    // ---- 开关状态要记住 ----
    // 以前只认内存里的 receiver，App 一次重启就变回「未开」，用户白设一遍；
    // 现在把用户的意愿写进偏好，进程一启动就按它接回去。

    /** 用户上次是不是把它打开了 */
    fun wanted(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ON, false)

    fun setWanted(ctx: Context, on: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ON, on).apply()
    }

    /** 来电识别要的权限：电话状态、通话记录（Android 9 起拿号码要它）、通知（13 起） */
    fun perms(): Array<String> {
        val l = mutableListOf(
            android.Manifest.permission.READ_PHONE_STATE,
            android.Manifest.permission.READ_CALL_LOG
        )
        if (Build.VERSION.SDK_INT >= 33) l += android.Manifest.permission.POST_NOTIFICATIONS
        return l.toTypedArray()
    }

    fun hasPerms(ctx: Context): Boolean = perms().all {
        androidx.core.content.ContextCompat.checkSelfPermission(ctx, it) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    /** 进程一启动就把上次开着的监听接回来（权限被系统收回就先不开，等用户点一下授权） */
    fun autoStart(ctx: Context) {
        if (isOn() || !wanted(ctx) || !hasPerms(ctx)) return
        start(ctx)
    }

    /** 通知栏和弹窗都要用，先建渠道 */
    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) != null) return
        val ch = NotificationChannel(CHANNEL, "来电识别", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "老客户来电时提示欠款和欠瓶"
            enableVibration(true)
        }
        nm.createNotificationChannel(ch)
    }

    fun start(ctx: Context): Boolean {
        if (receiver != null) return true
        val app = ctx.applicationContext
        ensureChannel(app)
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
                val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
                if (state != TelephonyManager.EXTRA_STATE_RINGING) return
                // EXTRA_INCOMING_NUMBER 从 API 33 起标了 deprecated，但来电广播里它照样是唯一能拿到号码的字段，
                // Android 14/15 实测还在这，所以照用；字面量兜住个别 ROM 老字段名
                @Suppress("DEPRECATION")
                val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                    ?: intent.getStringExtra("incoming_number") ?: return
                onRinging(app, number)
            }
        }
        return try {
            val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                app.registerReceiver(r, filter)
            }
            receiver = r
            true
        } catch (e: Exception) {
            receiver = null
            false
        }
    }

    fun stop(ctx: Context) {
        receiver?.let {
            try {
                ctx.applicationContext.unregisterReceiver(it)
            } catch (e: Exception) {
            }
        }
        receiver = null
    }

    private fun onRinging(ctx: Context, number: String) {
        val key = try {
            Repo.phoneKey(number)
        } catch (e: Exception) {
            number
        }
        if (key.length < 3) return   // 号码都没拿到，没必要留一条空记录
        val c = try {
            Repo.customerByPhone(number)
        } catch (e: Exception) {
            null
        }
        // 先落一条来电记录：认出来的带客户和当时欠款，认不出的也留号码，回头能查
        try {
            Repo.logCall(
                number = number,
                customerId = c?.id,
                name = c?.name.orEmpty(),
                debt = c?.debt ?: 0.0,
                bottles = c?.bottles ?: 0
            )
            rev += 1
        } catch (e: Exception) {
        }
        if (c == null) return

        val last = try {
            Repo.lastBill(c.id)
        } catch (e: Exception) {
            null
        }
        val h = Hit(
            customerId = c.id,
            name = c.name,
            number = number,
            debt = c.debt,
            bottles = c.bottles,
            lastTs = last?.ts,
            lastTotal = last?.total ?: 0.0,
            lastRemain = last?.remain ?: 0.0,
            lastSummary = last?.summary ?: ""
        )
        hit = h
        notify(ctx, h)
    }

    private fun notify(ctx: Context, h: Hit) {
        try {
            ensureChannel(ctx)
            val open = Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("customerId", h.customerId)
            }
            val pi = PendingIntent.getActivity(
                ctx, h.customerId.toInt(), open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            // 收起时只显示一行，把最要紧的拼进去
            val one = buildString {
                if (h.debt > 0.001) append("欠 ¥${"%.2f".format(h.debt)}")
                if (h.bottles > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("欠瓶 ${h.bottles} 只")
                }
                if (h.lastTs != null) {
                    if (isNotEmpty()) append(" · ")
                    append("上次 ¥${"%.2f".format(h.lastTotal)}")
                }
                if (isEmpty()) append("老客户来电")
            }
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle("「${h.name}」来电话了")
                .setContentText(one)
                .setSubText("上次开单：${h.lastText}")
                .setStyle(NotificationCompat.BigTextStyle().bigText("$one\n上次开单：${h.lastText}"))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setShowWhen(true)
                .setOnlyAlertOnce(false)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .addAction(android.R.drawable.ic_menu_view, "看客户", pi)
                .build()
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFY_ID, n)
        } catch (e: Exception) {
        }
    }

    private const val CHANNEL = "incoming_call"
    private const val NOTIFY_ID = 9001
    private const val PREFS = "settings"
    private const val KEY_ON = "callWatchOn"
}
