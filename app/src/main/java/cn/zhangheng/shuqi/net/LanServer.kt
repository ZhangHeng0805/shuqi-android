package cn.zhangheng.shuqi.net

import cn.zhangheng.shuqi.data.Step
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale

/**
 * 局域网里给另一台手机发备份用的极简 HTTP 服务。
 * 只认一个地址：GET /b?t=TOKEN&k=KEY ，别的一律 404。
 * 起在随机端口上，token 每次现生成；payload 已用 KEY 加密，
 * 就算别人在同一 Wi-Fi 里抓包，拿到的也是密文。
 * 而且只服务一次：数据发出去就自动停，想再发得重新开。
 *
 * onProgress 非空时把整体进度压成 0~100：打包占 0~40，往网上写占 40~100。
 * 几万单的备份在慢速 Wi-Fi 上要传十几秒，不画进度条对方以为没反应。
 */
class LanServer(
    private val payload: (Step?) -> String,
    private val key: String = "",
    private val onProgress: Step? = null,
    /** 本机的名字（型号/设备名），发给客机，让它知道数据是从哪台上拉走的 */
    private val deviceName: String = ""
) {

    private var server: ServerSocket? = null
    private var thread: Thread? = null
    private var running = false

    var port: Int = 0
        private set
    var token: String = ""
        private set

    /** 这一轮是不是已经把数据发出去过了（发出去就不再接受第二次） */
    var served: Boolean = false
        private set

    /**
     * @param onEvent  过程日志，页面上滚一条条小字用它
     * @param onServed 真的把整份数据写完并关掉服务之后回调，参数是「对方的地址（设备名）」；
     *                 页面据此把二维码标成「已作废」，别让人再拿这张码去扫
     */
    fun start(onEvent: (String) -> Unit, onServed: (String) -> Unit = {}): String? {
        stop()
        val ip0 = localIp() ?: return null
        this.ip = ip0
        served = false
        return try {
            val ss = ServerSocket(0)
            server = ss
            port = ss.localPort
            token = (1..6).map { "abcdefghijkmnpqrstuvwxyz23456789".random() }.joinToString("")
            running = true
            thread = Thread({
                while (running) {
                    val client = try {
                        ss.accept()
                    } catch (e: Exception) {
                        break
                    }
                    try {
                        handle(client, onEvent, onServed)
                    } catch (e: Exception) {
                        onEvent("有人连上来但没读完：${e.message ?: ""}")
                    } finally {
                        try {
                            client.close()
                        } catch (e: Exception) {
                        }
                    }
                }
            }, "lan-sync").apply { isDaemon = true; start() }
            ip
        } catch (e: Exception) {
            onEvent("开不了服务：${e.message ?: e.javaClass.simpleName}（看看是不是手机热点/路由器隔离）")
            null
        }
    }

    fun stop() {
        running = false
        try {
            server?.close()
        } catch (e: Exception) {
        }
        server = null
        thread = null
    }

    val url: String
        get() = "http://$ip:$port/b?t=$token" + if (key.isBlank()) "" else "&k=$key"

    var ip: String = ""

    private fun handle(
        client: Socket,
        onEvent: (String) -> Unit,
        onServed: (String) -> Unit
    ) {
        client.soTimeout = 6000
        val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1))
        val first = reader.readLine() ?: return
        // "GET /b?t=xxx HTTP/1.1"
        val parts = first.split(" ")
        val path = parts.getOrNull(1) ?: return
        val remote = client.inetAddress?.hostAddress ?: "对方"
        // 客机取数据时会把名字塞在 d= 里；老版本不带这个参数，就只显示 IP
        val peer = DeviceName.decode(
            path.substringAfter('?', "").split('&').firstOrNull { it.startsWith("d=") }
                ?.removePrefix("d=")
        )
        val remoteLabel = if (peer.isBlank()) remote else "$remote（$peer）"
        val ok = path.startsWith("/b") && path.contains("t=$token") &&
            (key.isBlank() || path.contains("k=$key"))

        if (!ok) {
            write(client, 404, "{\"error\":\"not found\"}")
            onEvent("$remoteLabel 连上来了，但地址/token 不对，已经拒绝（收到 $path）")
            return
        }
        // 打包这一段算整体进度的前 40%，写网络算后 60%，进度条只往前走
        val packStep: Step? = onProgress?.let { cb ->
            { phase, done, total -> cb(phase, pct(done, total, 0, 40), 100L) }
        }
        val body = payload(packStep)
        write(client, 200, body, onProgress)
        // 到这儿数据已经整份写进 socket 了：这张码从此刻起作废
        served = true
        onEvent("已经把备份发给 $remoteLabel，客机那边选完合并或覆盖就会自己导进去")
        onServed(remoteLabel)
        // 只发一次：发完就关，别让服务一直开着等人来取
        running = false
        try {
            server?.close()
        } catch (e: Exception) {
        }
    }

    private fun write(client: Socket, code: Int, body: String, onProgress: Step? = null) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 $code OK\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            // 告诉客机数据是从哪台手机上拉走的（中文名要转义，HTTP 头只能是 ASCII）
            if (deviceName.isNotBlank()) {
                append("X-Device: " + DeviceName.encode(deviceName) + "\r\n")
            }
            append("Connection: close\r\n")
            append("\r\n")
        }
        BufferedOutputStream(client.getOutputStream()).use { out ->
            out.write(head.toByteArray(Charsets.ISO_8859_1))
            if (onProgress == null) {
                out.write(bytes)
            } else {
                // 分块写：大文件一次 write 出去，中间完全没法报进度
                val size = bytes.size
                val sizeL = size.toLong().coerceAtLeast(1L)
                var sent = 0
                while (sent < size) {
                    val n = minOf(32 * 1024, size - sent)
                    out.write(bytes, sent, n)
                    sent += n
                    out.flush()
                    onProgress("正在发送给对面的手机…", pct(sent.toLong(), sizeL, 40, 100), 100L)
                }
            }
            out.flush()
        }
    }

    companion object {
        /** 取当前 Wi-Fi 的 IPv4；多个网卡时优先 192.168 / 10. / 172.16-31。 */
        fun localIp(): String? {
            val all = mutableListOf<String>()
            try {
                for (nic in NetworkInterface.getNetworkInterfaces()) {
                    if (!nic.isUp || nic.isLoopback) continue
                    for (addr in nic.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val h = addr.hostAddress ?: continue
                            if (h.startsWith("169.254.")) continue
                            all += h
                        }
                    }
                }
            } catch (e: Exception) {
                return null
            }
            if (all.isEmpty()) return null
            return all.firstOrNull { it.startsWith("192.168.") }
                ?: all.firstOrNull { it.startsWith("10.") }
                ?: all.firstOrNull {
                    it.startsWith("172.") && (16..31).contains(
                        it.split(".").getOrNull(1)?.toIntOrNull() ?: 0
                    )
                }
                ?: all.first()
        }

        fun formatHost(ip: String, port: Int) = String.format(Locale.CHINA, "%s:%d", ip, port)

        /** 把 [done]/[total] 折算到 [from]~[to] 这个百分比区间里 */
        fun pct(done: Long, total: Long, from: Int, to: Int): Long =
            if (total <= 0L) to.toLong()
            else from + (to - from) * done.coerceIn(0L, total) / total
    }
}
