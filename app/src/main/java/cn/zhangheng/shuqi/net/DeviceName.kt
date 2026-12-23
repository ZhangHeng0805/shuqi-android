package cn.zhangheng.shuqi.net

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * 给局域网上另一台手机看的「这台是谁」。
 *
 * 优先用系统里的设备名（设置 → 关于手机 → 设备名称，小米一般是「Redmi K70 Ultra」这种好认的名字），
 * 没有才退回「厂商 + 型号」。型号有时候是一串内部代号（比如 2407FPN8EG），
 * 所以这时候把厂商也带上，至少能看出是哪个牌子。
 */
object DeviceName {

    fun label(ctx: Context): String {
        val sys = runCatching {
            Settings.Global.getString(ctx.contentResolver, Settings.Global.DEVICE_NAME)
        }.getOrNull()?.trim().orEmpty()
        val maker = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        val raw = when {
            sys.isNotBlank() -> sys
            maker.isBlank() && model.isBlank() -> "未知设备"
            model.startsWith(maker, ignoreCase = true) -> model
            maker.isBlank() -> model
            else -> "$maker $model"
        }
        // 名字里可能有换行/多余空格，也会很长，截短一点，免得把一行字挤爆
        return raw.replace(Regex("\\s+"), " ").trim().take(28)
    }

    /** 塞进 URL 参数（中文要转义，不然对面收到的是乱码） */
    fun encode(name: String): String =
        runCatching { URLEncoder.encode(name, "UTF-8") }.getOrDefault("")

    fun decode(s: String?): String {
        if (s.isNullOrBlank()) return ""
        return runCatching { URLDecoder.decode(s, "UTF-8") }.getOrNull()
            ?.replace(Regex("\\s+"), " ")?.trim()?.take(28).orEmpty()
    }
}
