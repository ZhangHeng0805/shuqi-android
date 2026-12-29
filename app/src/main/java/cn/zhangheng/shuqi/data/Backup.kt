package cn.zhangheng.shuqi.data

import android.content.ContentValues
import org.json.JSONArray
import org.json.JSONObject

/**
 * 备份 / 同步。备份是一份自包含的 JSON（瓶种、客户都按名字写），
 * 所以换手机、发给另一台手机导入都能直接对上，不依赖自增 id。
 */

/** 耗时活儿报进度用：阶段名、已完成、总数 */
typealias Step = (phase: String, done: Long, total: Long) -> Unit

object Backup {

    const val TYPES = "types"
    const val CUSTOMERS = "customers"
    const val BILLS = "bills"
    const val REPAYS = "repays"
    const val FILLS = "fills"
    const val STOCK = "stock"
    const val CASH = "cash"

    val ALL = listOf(TYPES, CUSTOMERS, BILLS, REPAYS, FILLS, STOCK, CASH)

    fun label(k: String): String = when (k) {
        TYPES -> "气瓶种类与价格"
        CUSTOMERS -> "客户 / 电话 / 地址 / 备注"
        BILLS -> "开单记录（含收回空瓶）"
        REPAYS -> "收款还款记录"
        FILLS -> "充气记录"
        CASH -> "记账单（日结现金 / 开销）"
        STOCK -> "库存（期初 + 调整）"
        else -> "期初库存"
    }

    fun note(k: String): String = when (k) {
        TYPES -> "重量、售价、充气价、启用状态"
        CUSTOMERS -> "所有联系方式、地址坐标、备注"
        BILLS -> "每单瓶数、成交单价、付款、挂账、备注，以及单独收回的空瓶"
        REPAYS -> "客户还的钱"
        FILLS -> "去气站充了多少、花了多少"
        CASH -> "每天算完账手里多少钱、花了多少"
        STOCK -> "开始时的满瓶/空瓶，加上后来加瓶、报废的调整"
        else -> "开始用 App 时手填的满瓶/空瓶"
    }

    fun counts(): Map<String, Int> {
        val db = Repo.db()
        fun one(sql: String, args: Array<String>? = null): Int =
            db.rawQuery(sql, args).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        return mapOf(
            TYPES to one("SELECT COUNT(*) FROM bottle_type"),
            CUSTOMERS to one("SELECT COUNT(*) FROM customer"),
            BILLS to one("SELECT COUNT(*) FROM bill"),
            REPAYS to one("SELECT COUNT(*) FROM repay"),
            FILLS to one("SELECT COUNT(*) FROM fill"),
            // 期初和调整记录都算库存这一类，否则只有调整、没填期初时这里会显示 0 项
            STOCK to one("SELECT COUNT(*) FROM opening WHERE full_qty>0 OR empty_qty>0") +
                one("SELECT COUNT(*) FROM stock_adj"),
            CASH to one("SELECT COUNT(*) FROM cash_day") + one("SELECT COUNT(*) FROM cash_out")
        )
    }

    /** 两个字的简称，汇总文案里用 */
    fun short(k: String): String = when (k) {
        TYPES -> "瓶种"
        CUSTOMERS -> "客户"
        BILLS -> "开单"
        REPAYS -> "收款"
        FILLS -> "充气"
        CASH -> "记账"
        STOCK -> "库存"
        else -> "期初"
    }

    /** 条数的单位：客户按「户」、开单按「单」，别一律写「条」 */
    fun unit(k: String): String = when (k) {
        TYPES -> "种"
        CUSTOMERS -> "户"
        BILLS -> "单"
        REPAYS -> "笔"
        FILLS -> "次"
        CASH -> "条"
        else -> "项"
    }

    /** 每类数据的第二行小字：瓶数、金额、电话数……空串表示没啥可说 */
    fun brief(): Map<String, String> {
        val db = Repo.db()
        fun n(sql: String): Long =
            db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        fun money(sql: String): Double =
            db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getDouble(0) else 0.0 }
        val out = mutableMapOf<String, String>()

        val active = n("SELECT COUNT(*) FROM bottle_type WHERE active=1")
        out[TYPES] = "在用 $active 种"

        val phones = n("SELECT COUNT(*) FROM customer_phone")
        val addrs = n("SELECT COUNT(*) FROM customer_addr")
        out[CUSTOMERS] = if (phones + addrs == 0L) "" else "电话 $phones · 地址 $addrs"

        val qty = n("SELECT COALESCE(SUM(qty),0) FROM bill_item")
        val amt = money("SELECT COALESCE(SUM(total),0) FROM bill")
        out[BILLS] = if (qty == 0L && amt < 0.005) "" else "$qty 只 · ¥${money2(amt)}"

        val repayAmt = money("SELECT COALESCE(SUM(amount),0) FROM repay")
        out[REPAYS] = if (repayAmt < 0.005) "" else "共 ¥${money2(repayAmt)}"

        val fillAmt = money("SELECT COALESCE(SUM(amount),0) FROM fill")
        val fillQty = n("SELECT COALESCE(SUM(qty_in),0) FROM fill_item")
        out[FILLS] = if (fillAmt < 0.005 && fillQty == 0L) "" else "充 $fillQty 只 · ¥${money2(fillAmt)}"

        val full = n("SELECT COALESCE(SUM(full_qty),0) FROM opening")
        val empty = n("SELECT COALESCE(SUM(empty_qty),0) FROM opening")
        val adjs = n("SELECT COUNT(*) FROM stock_adj")
        out[STOCK] = if (full + empty + adjs == 0L) "" else
            "满 $full · 空 $empty" + (if (adjs > 0) " · 调整 $adjs 次" else "")

        val cashDays = n("SELECT COUNT(*) FROM cash_day")
        val cashSpend = money("SELECT COALESCE(SUM(amount),0) FROM cash_out")
        out[CASH] = if (cashDays == 0L && cashSpend < 0.005) "" else "日结 $cashDays 天 · 开销 ¥${money2(cashSpend)}"
        return out
    }

    private fun money2(v: Double): String = String.format(java.util.Locale.CHINA, "%,.2f", v)

    // ---------------- 导出 ----------------

    /**
     * 导出整份备份。onProgress 传 null 就是闷头干；
     * 传了的话按「已经打包多少条 / 一共多少条」回报，页面上画进度条。
     * 几万单时序列化要几秒，没有进度条用户会以为卡死了。
     */
    fun exportJson(scope: Set<String>, onProgress: Step? = null): String {
        val db = Repo.db()
        val root = JSONObject()
        root.put("app", "shuqi-gas")
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())
        // 这一版的单据明细 qty 已经含押/卖断的只数，导入时不要再补一次
        root.put("qtyIncludesBottles", true)
        root.put("scope", JSONArray(scope.toList()))

        // 总数按各类条数先估出来（瓶种单独算一类），进度条才有分母
        val cnt = counts()
        val total = (if (scope.contains(TYPES) || scope.contains(BILLS) || scope.contains(FILLS))
            (cnt[TYPES] ?: 0) else 0) +
            scope.filter { it != TYPES }.sumOf { (cnt[it] ?: 0) }
        var done = 0L
        fun tick(label: String) {
            done++
            if (onProgress != null && (done % 50L == 0L || done >= total)) {
                onProgress(label, done, total.toLong())
            }
        }

        // 瓶种：只要备份里可能出现开单/充气，就把瓶种带上，否则对面认不出名字
        val withTypes = scope.contains(TYPES) || scope.contains(BILLS) || scope.contains(FILLS)
        if (withTypes) {
            val arr = JSONArray()
            db.rawQuery(
                "SELECT name,weight,sell_price,fill_price,sort,active,deposit_price,out_price" +
                    " FROM bottle_type ORDER BY sort,id",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    arr.put(
                        JSONObject()
                            .put("name", c.getString(0))
                            .put("weight", c.getDouble(1))
                            .put("sell", c.getDouble(2))
                            .put("fill", c.getDouble(3))
                            .put("sort", c.getInt(4))
                            .put("active", c.getInt(5) == 1)
                            .put("deposit", c.getDouble(6))
                            .put("out", c.getDouble(7))
                    )
                    tick("正在打包 ${label(TYPES)}")
                }
            }
            root.put("types", arr)
            // 瓶种跟着开单/充气一起带走，就得在 scope 里也写上：
            // 接收端是照 scope 列出「哪几类可以合并/覆盖」的，漏写这一项，
            // 覆盖同步时瓶种价格就不会跟着改，两边卖价对不上。
            if (!scope.contains(TYPES)) root.put("scope", JSONArray((scope + TYPES).toList()))
        }

        if (scope.contains(CUSTOMERS)) {
            val arr = JSONArray()
            db.rawQuery("SELECT id,name,note,created_at FROM customer ORDER BY id", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val o = JSONObject()
                        .put("name", c.getString(1))
                        .put("note", c.getString(2))
                        .put("createdAt", c.getLong(3))
                    val phones = JSONArray()
                    db.rawQuery(
                        "SELECT phone,label FROM customer_phone WHERE customer_id=? ORDER BY sort,id",
                        arrayOf(id.toString())
                    ).use { p ->
                        while (p.moveToNext()) {
                            phones.put(
                                JSONObject().put("phone", p.getString(0)).put("label", p.getString(1))
                            )
                        }
                    }
                    val addrs = JSONArray()
                    db.rawQuery(
                        "SELECT addr,label,lat,lng FROM customer_addr WHERE customer_id=? ORDER BY sort,id",
                        arrayOf(id.toString())
                    ).use { a ->
                        while (a.moveToNext()) {
                            val ao = JSONObject()
                                .put("addr", a.getString(0))
                                .put("label", a.getString(1))
                            if (!a.isNull(2) && !a.isNull(3)) {
                                ao.put("lat", a.getDouble(2)).put("lng", a.getDouble(3))
                            }
                            addrs.put(ao)
                        }
                    }
                    o.put("phones", phones)
                    o.put("addrs", addrs)
                    arr.put(o)
                    tick("正在打包 ${label(CUSTOMERS)}")
                }
            }
            root.put("customers", arr)
        }

        if (scope.contains(BILLS)) {
            val arr = JSONArray()
            db.rawQuery(
                """SELECT b.id,b.ts,b.total,b.cash,b.wechat,b.alipay,b.credit,b.note,c.name,b.delivered,
                          b.delivered_at
                   FROM bill b JOIN customer c ON c.id=b.customer_id ORDER BY b.ts, b.id""",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val billId = c.getLong(0)
                    val o = JSONObject()
                        .put("customer", c.getString(8))
                        .put("ts", c.getLong(1))
                        .put("total", c.getDouble(2))
                        .put("cash", c.getDouble(3))
                        .put("wechat", c.getDouble(4))
                        .put("alipay", c.getDouble(5))
                        .put("credit", c.getDouble(6))
                        .put("note", c.getString(7))
                        // 预售单（气还没送）同步过去也要留着这个状态，否则对面库存会扣错
                        .put("delivered", c.getInt(9) != 0)
                        // 送气时间也带过去：卖气、库存按送气日算，缺了这列对面统计会错一天
                        .put("deliveredAt", if (c.isNull(10)) 0L else c.getLong(10))
                    val items = JSONArray()
                    db.rawQuery(
                        """SELECT t.name,i.qty,i.unit_price FROM bill_item i
                           JOIN bottle_type t ON t.id=i.type_id WHERE i.bill_id=? ORDER BY i.id""",
                        arrayOf(billId.toString())
                    ).use { i ->
                        while (i.moveToNext()) {
                            items.put(
                                JSONObject()
                                    .put("type", i.getString(0))
                                    .put("qty", i.getInt(1))
                                    .put("price", i.getDouble(2))
                            )
                        }
                    }
                    val empties = JSONArray()
                    db.rawQuery(
                        """SELECT t.name,e.qty FROM empty_return e
                           JOIN bottle_type t ON t.id=e.type_id WHERE e.bill_id=? ORDER BY e.id""",
                        arrayOf(billId.toString())
                    ).use { e ->
                        while (e.moveToNext()) {
                            empties.put(
                                JSONObject().put("type", e.getString(0)).put("qty", e.getInt(1))
                            )
                        }
                    }
                    o.put("items", items)
                    o.put("empties", empties)
                    // 额外收费（装管阀这类）也要带走，不然对面导入后总额对不上
                    val extras = JSONArray()
                    db.rawQuery(
                        "SELECT name,amount FROM bill_extra WHERE bill_id=? ORDER BY sort,id",
                        arrayOf(billId.toString())
                    ).use { x ->
                        while (x.moveToNext()) {
                            extras.put(
                                JSONObject().put("name", x.getString(0)).put("amount", x.getDouble(1))
                            )
                        }
                    }
                    if (extras.length() > 0) o.put("extras", extras)
                    // 押出去 / 卖断的瓶也要带走，不然对面库存会多出这几只
                    val bottles = JSONArray()
                    db.rawQuery(
                        """SELECT t.name,bb.kind,bb.qty,bb.unit_price FROM bill_bottle bb
                           JOIN bottle_type t ON t.id=bb.type_id WHERE bb.bill_id=? ORDER BY bb.id""",
                        arrayOf(billId.toString())
                    ).use { x ->
                        while (x.moveToNext()) {
                            bottles.put(
                                JSONObject()
                                    .put("type", x.getString(0))
                                    .put("kind", x.getString(1))
                                    .put("qty", x.getInt(2))
                                    .put("price", x.getDouble(3))
                            )
                        }
                    }
                    if (bottles.length() > 0) o.put("bottles", bottles)
                    arr.put(o)
                    tick("正在打包 ${label(BILLS)}")
                }
            }
            root.put("bills", arr)

            // 客户详情里单独「收回空瓶」不挂在某一张单上（bill_id 为空），
            // 之前只导挂在单下面的空瓶，这部分会丢，对面算出来的客户欠瓶就偏多
            val lone = JSONArray()
            db.rawQuery(
                """SELECT c.name,t.name,e.qty,e.ts FROM empty_return e
                   JOIN customer c ON c.id=e.customer_id
                   JOIN bottle_type t ON t.id=e.type_id
                   WHERE e.bill_id IS NULL ORDER BY e.ts,e.id""",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    lone.put(
                        JSONObject()
                            .put("customer", c.getString(0))
                            .put("type", c.getString(1))
                            .put("qty", c.getInt(2))
                            .put("ts", c.getLong(3))
                    )
                    tick("正在打包 ${label(BILLS)}")
                }
            }
            root.put("emptyReturns", lone)
        }

        if (scope.contains(REPAYS)) {
            val arr = JSONArray()
            db.rawQuery(
                """SELECT c.name,p.amount,p.ts,p.note,b.ts AS bill_ts,p.way FROM repay p
                   JOIN customer c ON c.id=p.customer_id
                   LEFT JOIN bill b ON b.id=p.bill_id ORDER BY p.ts, p.id""",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val o = JSONObject()
                        .put("customer", c.getString(0))
                        .put("amount", c.getDouble(1))
                        .put("ts", c.getLong(2))
                        .put("note", c.getString(3))
                        .put("way", c.getString(5) ?: "")
                    if (!c.isNull(4)) o.put("billTs", c.getLong(4))
                    arr.put(o)
                    tick("正在打包 ${label(REPAYS)}")
                }
            }
            root.put("repays", arr)
        }

        if (scope.contains(FILLS)) {
            val arr = JSONArray()
            db.rawQuery(
                "SELECT id,ts,station,amount,paid,credit,note FROM fill ORDER BY ts,id", null
            ).use { c ->
                while (c.moveToNext()) {
                    val fid = c.getLong(0)
                    val o = JSONObject()
                        .put("ts", c.getLong(1))
                        .put("station", c.getString(2))
                        .put("amount", c.getDouble(3))
                        .put("paid", c.getDouble(4))
                        .put("credit", c.getDouble(5))
                        .put("note", c.getString(6))
                    val items = JSONArray()
                    db.rawQuery(
                        """SELECT t.name,i.qty_in,i.qty_out,i.unit_price FROM fill_item i
                           JOIN bottle_type t ON t.id=i.type_id WHERE i.fill_id=? ORDER BY i.id""",
                        arrayOf(fid.toString())
                    ).use { i ->
                        while (i.moveToNext()) {
                            items.put(
                                JSONObject()
                                    .put("type", i.getString(0))
                                    .put("in", i.getInt(1))
                                    .put("out", i.getInt(2))
                                    .put("price", i.getDouble(3))
                            )
                        }
                    }
                    o.put("items", items)
                    arr.put(o)
                    tick("正在打包 ${label(FILLS)}")
                }
            }
            root.put("fills", arr)
        }

        if (scope.contains(STOCK)) {
            val arr = JSONArray()
            db.rawQuery(
                """SELECT t.name,o.full_qty,o.empty_qty FROM opening o
                   JOIN bottle_type t ON t.id=o.type_id""",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    arr.put(
                        JSONObject()
                            .put("type", c.getString(0))
                            .put("full", c.getInt(1))
                            .put("empty", c.getInt(2))
                    )
                    tick("正在打包 ${label(STOCK)}")
                }
            }
            root.put("openings", arr)

            // 库存调整（买新瓶、报废）也算库存，之前只导期初，同步过去两边的库存对不上
            val adjs = JSONArray()
            db.rawQuery(
                """SELECT t.name,a.ts,a.full_delta,a.empty_delta,a.kind,a.note,a.amount FROM stock_adj a
                   JOIN bottle_type t ON t.id=a.type_id ORDER BY a.ts,a.id""",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    adjs.put(
                        JSONObject()
                            .put("type", c.getString(0))
                            .put("ts", c.getLong(1))
                            .put("full", c.getInt(2))
                            .put("empty", c.getInt(3))
                            .put("kind", c.getString(4))
                            .put("note", c.getString(5))
                            // 买瓶 / 退瓶 / 押瓶 / 卖瓶时填的金额，漏了它同步过去「瓶进出」的钱就是 0
                            .put("amount", c.getDouble(6))
                    )
                    tick("正在打包 ${label(STOCK)}")
                }
            }
            root.put("stockAdjs", adjs)
        }

        if (scope.contains(CASH)) {
            val dayArr = JSONArray()
            db.rawQuery("SELECT day,amount,cash,wechat,alipay,note,ts FROM cash_day ORDER BY day", null).use { c ->
                while (c.moveToNext()) {
                    dayArr.put(
                        JSONObject()
                            .put("day", c.getLong(0))
                            .put("amount", c.getDouble(1))
                            .put("cash", c.getDouble(2))
                            .put("wechat", c.getDouble(3))
                            .put("alipay", c.getDouble(4))
                            .put("note", c.getString(5))
                            .put("ts", c.getLong(6))
                    )
                    tick("正在打包 ${label(CASH)}")
                }
            }
            root.put("cashDays", dayArr)

            val outArr = JSONArray()
            db.rawQuery("SELECT ts,day,amount,note FROM cash_out ORDER BY ts", null).use { c ->
                while (c.moveToNext()) {
                    outArr.put(
                        JSONObject()
                            .put("ts", c.getLong(0))
                            .put("day", c.getLong(1))
                            .put("amount", c.getDouble(2))
                            .put("note", c.getString(3))
                    )
                    tick("正在打包 ${label(CASH)}")
                }
            }
            root.put("cashOuts", outArr)
        }

        // 最后一步是把整棵树序列化 + 算校验值，数据大时这一步最慢，单独报一下
        onProgress?.invoke("正在生成文件…", total.toLong(), total.toLong())
        return seal(root)
    }

    /**
     * 备份里附一个整体校验值：导入前比对一遍，
     * 文件被改过、传了一半、被别的工具转码过，都对不上，直接拒绝导入。
     */
    private fun seal(root: JSONObject): String {
        root.remove("check")
        val check = BackupCrypto.sha256(root.toString())
        root.put("check", check)
        return root.toString(1)
    }

    /**
     * 两段备注合并：留着原来的，把对面多出来的短句接在后面，重复的不再写第二遍。
     * 客户合并（合并导入）时用，免得两边的备注谁把谁盖掉。
     */
    private fun mergeNote(old: String, add: String): String {
        val o = old.trim()
        val a = add.trim()
        if (a.isEmpty() || a == o) return o
        if (o.isEmpty()) return a
        if (o.contains(a)) return o
        if (a.contains(o)) return a
        val seps = charArrayOf('；', ';', '、', '\n')
        val keys = o.split(*seps).map { it.trim() }.filter { it.isNotEmpty() }
        val extra = a.split(*seps).map { it.trim() }
            .filter { part -> part.isNotEmpty() && keys.none { k -> k.contains(part) || part.contains(k) } }
        return if (extra.isEmpty()) o else o + "；" + extra.joinToString("；")
    }

    /**
     * 自动快照：覆盖导入前 / 每天首次打开时留一份整库备份，存在应用私有目录，只留最近 5 份。
     *
     * 存成 gzip：几万单的备份是几 MB 的 JSON，压完只剩十分之一，
     * 留 5 份也不会把手机空间吃掉。导入端会按文件头自动认出压缩过没有。
     */
    fun snapshot(tag: String = "auto"): String {
        return try {
            val dir = java.io.File(Repo.appContext().filesDir, "auto-backup").apply { mkdirs() }
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.CHINA)
                .format(java.util.Date())
            val f = java.io.File(dir, "快照-$tag-$stamp.json.gz")
            val text = exportJson(ALL.toSet())
            java.util.zip.GZIPOutputStream(f.outputStream().buffered()).use { gz ->
                gz.write(text.toByteArray(Charsets.UTF_8))
            }
            // 按文件时间排，不能按文件名：文件名里 tag 在时间前面，
            // 「每日」和「覆盖前」混在一起时字典序会把新的误删
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
            f.absolutePath
        } catch (e: Exception) {
            ""
        }
    }

    /** 读一份备份文件：gzip 的自动解开，老的纯文本照旧读 */
    fun decodeBytes(bytes: ByteArray): String {
        if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            return java.util.zip.GZIPInputStream(bytes.inputStream())
                .bufferedReader().use { it.readText() }
        }
        return String(bytes, Charsets.UTF_8)
    }

    fun decodeFile(f: java.io.File): String? = try {
        decodeBytes(f.readBytes())
    } catch (e: Exception) {
        null
    }

    /**
     * 整理数据库：删掉的数据会在文件里留下空洞，WAL 日志也会越滚越大。
     * VACUUM 把空洞收回去，再把 WAL 合并回主库。数据多的时候要几秒，得在后台线程跑。
     */
    fun vacuum(): Pair<Boolean, String> {
        val ctx = Repo.appContext()
        val dbFile = ctx.getDatabasePath("gas.db")
        fun size(): Long =
            dbFile.length() + java.io.File(dbFile.path + "-wal").length()
        val before = size()
        return try {
            val db = Repo.db()
            // WAL 先并回主库，否则 vac 完日志还挂在那儿，体积看不出变化
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            db.execSQL("VACUUM")
            Repo.invalidate()
            val after = size()
            true to "已整理：${humanSize(before)} → ${humanSize(after)}"
        } catch (e: Exception) {
            false to "整理失败：${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun humanSize(n: Long): String = when {
        n >= 1024L * 1024 * 1024 -> String.format(java.util.Locale.CHINA, "%.1f GB", n / 1073741824.0)
        n >= 1024L * 1024 -> String.format(java.util.Locale.CHINA, "%.1f MB", n / 1048576.0)
        n >= 1024L -> String.format(java.util.Locale.CHINA, "%.0f KB", n / 1024.0)
        else -> "$n B"
    }

    fun latestSnapshots(limit: Int = 5): List<java.io.File> {
        val dir = java.io.File(Repo.appContext().filesDir, "auto-backup")
        return dir.listFiles()?.sortedByDescending { it.lastModified() }?.take(limit) ?: emptyList()
    }

    // ---------------- 导入 ----------------

    data class Result(
        val ok: Boolean,
        val message: String,
        val customers: Int = 0,
        val bills: Int = 0,
        val repays: Int = 0,
        val fills: Int = 0,
        val openings: Int = 0,
        val skipped: Int = 0,
        val cash: Int = 0,
        /** 导入的库存调整（加瓶/报废）条数 */
        val stockAdj: Int = 0
    )

    fun importJson(json: String, scope: Set<String>, replace: Boolean, onProgress: Step? = null): Result =
        importJson(json, scope, if (replace) scope else emptySet(), onProgress)

    /**
     * 逐类导入：replaceTypes 里的种类先清空再写（覆盖），其余按合并处理。
     * onProgress 非空时按「已写多少条 / 一共多少条」回报，导入几万单要几十秒，
     * 没进度条用户只会以为卡死了。
     */
    fun importJson(
        json: String,
        scope: Set<String>,
        replaceTypes: Set<String>,
        onProgress: Step? = null
    ): Result {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            return Result(false, "这个文件不是送气助手的备份（读不出 JSON）")
        }
        if (root.optString("app") != "shuqi-gas") {
            return Result(false, "备份文件对不上，可能选错了文件")
        }
        // 校验值对不上就别动数据：改过、传坏了、转码过的文件都可能只导入一半
        val check = root.optString("check", "")
        if (check.isNotEmpty()) {
            root.remove("check")
            if (BackupCrypto.sha256(root.toString()) != check) {
                return Result(false, "这份备份校验不过（文件被改过或传输时坏了），没有导入")
            }
        }

        val db = Repo.db()
        // 新版备份的单据 qty 已经含押/卖断只数；老文件要在这里补进明细
        val newShape = root.optBoolean("qtyIncludesBottles", false)
        var newCustomers = 0
        var newBills = 0
        var newRepays = 0
        var newFills = 0
        var newOpenings = 0
        var newAdjs = 0
        // 已有这条库存调整、但金额是 0 的，这次把金额补上（老版本导出漏了 amount）
        var fixedAdjs = 0
        var newCash = 0
        var skipped = 0
        // 合并时「记录本身已经有了、但它身上的明细更全」补进去的条数
        var mergedDetails = 0
        // 进度条的分母：这份文件里总共有多少条
        val grandTotal = listOf(
            "customers", "bills", "emptyReturns", "repays",
            "fills", "openings", "stockAdjs", "cashDays", "cashOuts"
        ).sumOf { root.optJSONArray(it)?.length() ?: 0 }
        var done = 0L
        fun tick(label: String) {
            done++
            if (onProgress != null && (done % 25L == 0L || done >= grandTotal)) {
                onProgress(label, done, grandTotal.toLong().coerceAtLeast(done))
            }
        }
        // 收款靠「客户+单据时间」重新挂到单上，备份里不存自增 id
        val billKey = mutableMapOf<String, Long>()

        db.beginTransaction()
        try {
            // 覆盖的种类先清空，连带清掉挂在客户身上的明细
            if (replaceTypes.isNotEmpty()) {
                if (scope.contains(BILLS) && replaceTypes.contains(BILLS)) {
                    db.delete("bill_item", null, null)
                    db.delete("empty_return", null, null)
                    db.delete("bill_extra", null, null)
                    db.delete("bill_bottle", null, null)
                    db.delete("bill", null, null)
                }
                if (scope.contains(REPAYS) && replaceTypes.contains(REPAYS)) db.delete("repay", null, null)
                if (scope.contains(FILLS) && replaceTypes.contains(FILLS)) {
                    db.delete("fill_item", null, null)
                    db.delete("fill", null, null)
                }
                if (scope.contains(CUSTOMERS) && replaceTypes.contains(CUSTOMERS)) {
                    if (!(scope.contains(BILLS) && replaceTypes.contains(BILLS))) {
                        db.delete("bill_item", null, null)
                        db.delete("empty_return", null, null)
                        db.delete("bill_extra", null, null)
                        db.delete("bill_bottle", null, null)
                        db.delete("bill", null, null)
                    }
                    if (!(scope.contains(REPAYS) && replaceTypes.contains(REPAYS))) {
                        db.delete("repay", null, null)
                    }
                    db.delete("customer_phone", null, null)
                    db.delete("customer_addr", null, null)
                    db.delete("customer", null, null)
                }
                if (scope.contains(STOCK) && replaceTypes.contains(STOCK)) {
                    db.delete("opening", null, null)
                    db.delete("stock_adj", null, null)
                }
                if (scope.contains(CASH) && replaceTypes.contains(CASH)) {
                    db.delete("cash_day", null, null)
                    db.delete("cash_out", null, null)
                }
            }

            // 这几张表会有几万条。原先是每写一条就回库查一次「是不是已经有了」，
            // 一份五万单的备份就是十万次查询，导入能慢到让人以为卡死了。
            // 现在先把「库里已有什么」一次性读进内存，之后对着内存判重，插进去的顺手记上。
            val custByName = HashMap<String, Long>()
            val billTsByCust = HashMap<Long, HashSet<Long>>()
            val repayKeys = HashSet<String>()
            val fillKeys = HashSet<String>()
            val erKeys = HashSet<String>()
            val adjKeys = HashSet<String>()
            db.rawQuery("SELECT id,name FROM customer ORDER BY id", null).use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1)
                    if (!custByName.containsKey(name)) custByName[name] = c.getLong(0)
                }
            }
            db.rawQuery("SELECT customer_id,ts FROM bill", null).use { c ->
                while (c.moveToNext()) {
                    billTsByCust.getOrPut(c.getLong(0)) { HashSet() }.add(c.getLong(1))
                }
            }
            db.rawQuery("SELECT customer_id,ts,amount FROM repay", null).use { c ->
                while (c.moveToNext()) {
                    repayKeys.add("${c.getLong(0)}|${c.getLong(1)}|${c.getDouble(2)}")
                }
            }
            db.rawQuery("SELECT ts,amount FROM fill", null).use { c ->
                while (c.moveToNext()) fillKeys.add("${c.getLong(0)}|${c.getDouble(1)}")
            }
            db.rawQuery(
                "SELECT customer_id,type_id,ts,qty FROM empty_return WHERE bill_id IS NULL", null
            ).use { c ->
                while (c.moveToNext()) {
                    erKeys.add("${c.getLong(0)}|${c.getLong(1)}|${c.getLong(2)}|${c.getInt(3)}")
                }
            }
            db.rawQuery(
                "SELECT type_id,ts,full_delta,empty_delta FROM stock_adj", null
            ).use { c ->
                while (c.moveToNext()) {
                    adjKeys.add("${c.getLong(0)}|${c.getLong(1)}|${c.getInt(2)}|${c.getInt(3)}")
                }
            }

            // 已有的瓶种只在「导入瓶种这一类」时才改价格（force=true，见 types 数组那段）。
            // 开单明细里也带着单价，但那是当时成交的价，只能拿来给「库里没有的新瓶种」兜个底，
            // 绝不能反过来覆盖瓶种当前售价——否则覆盖同步后，价格会被历史上最后一单的成交价顶掉。
            fun typeId(name: String, weight: Double? = null, sell: Double? = null,
                       fill: Double? = null, sort: Int? = null, active: Boolean? = null,
                       deposit: Double? = null, out: Double? = null,
                       force: Boolean = false): Long {
                val exist = db.rawQuery(
                    "SELECT id FROM bottle_type WHERE name=? LIMIT 1", arrayOf(name)
                ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
                if (exist > 0L) {
                    if (force && replaceTypes.contains(TYPES)) {
                        val cv = ContentValues()
                        weight?.let { cv.put("weight", it) }
                        sell?.let { cv.put("sell_price", it) }
                        fill?.let { cv.put("fill_price", it) }
                        sort?.let { cv.put("sort", it) }
                        active?.let { cv.put("active", if (it) 1 else 0) }
                        deposit?.let { cv.put("deposit_price", it) }
                        out?.let { cv.put("out_price", it) }
                        if (cv.size() > 0) db.update("bottle_type", cv, "id=?", arrayOf(exist.toString()))
                    }
                    return exist
                }
                val cv = ContentValues().apply {
                    put("name", name)
                    put("weight", weight ?: 0.0)
                    put("sell_price", sell ?: 0.0)
                    put("fill_price", fill ?: 0.0)
                    put("sort", sort ?: 99)
                    put("active", if (active != false) 1 else 0)
                    put("deposit_price", deposit ?: 0.0)
                    put("out_price", out ?: 0.0)
                }
                return db.insert("bottle_type", null, cv)
            }

            fun customerId(name: String, note: String? = null, createdAt: Long? = null): Long {
                val exist = custByName[name] ?: 0L
                if (exist > 0L) {
                    if (!note.isNullOrBlank()) {
                        // 合并同一户：备注不能只在「原来空着」时才写，两边都写了就把内容并起来
                        val old = db.rawQuery(
                            "SELECT note FROM customer WHERE id=?", arrayOf(exist.toString())
                        ).use { if (it.moveToFirst()) it.getString(0) else "" }
                        val merged = mergeNote(old ?: "", note)
                        if (merged != (old ?: "")) {
                            db.update(
                                "customer",
                                ContentValues().apply { put("note", merged) },
                                "id=?",
                                arrayOf(exist.toString())
                            )
                            mergedDetails++
                        }
                    }
                    return exist
                }
                val cv = ContentValues().apply {
                    put("name", name)
                    put("note", note ?: "")
                    put("created_at", createdAt ?: System.currentTimeMillis())
                }
                newCustomers++
                val id = db.insert("customer", null, cv)
                if (id > 0L) custByName[name] = id
                return id
            }

            /**
             * 同一张单两边都有时（合并导入）：单子本身不重开，但对面这张单上的明细要补齐——
             * 瓶种缺的加上、同瓶种只数更大的取大的，额外收费/收回空瓶/押卖断按内容判重后补。
             * 补完把单子金额按明细重算一遍，欠款、报表才不会和明细对不上。
             */
            fun mergeBillDetail(billId: Long, cid: Long, ts: Long, o: JSONObject) {
                o.optJSONArray("items")?.let { items ->
                    for (k in 0 until items.length()) {
                        val it0 = items.getJSONObject(k)
                        val qty = it0.optInt("qty")
                        if (qty <= 0) continue
                        val price = it0.optDouble("price", 0.0)
                        val tid = typeId(it0.optString("type"), sell = price)
                        val have = db.rawQuery(
                            "SELECT qty FROM bill_item WHERE bill_id=? AND type_id=?",
                            arrayOf(billId.toString(), tid.toString())
                        ).use { if (it.moveToFirst()) it.getInt(0) else -1 }
                        when {
                            have < 0 -> {
                                db.insert("bill_item", null, ContentValues().apply {
                                    put("bill_id", billId)
                                    put("type_id", tid)
                                    put("qty", qty)
                                    put("unit_price", price)
                                })
                                mergedDetails++
                            }
                            have < qty -> {
                                db.execSQL(
                                    "UPDATE bill_item SET qty=? WHERE bill_id=? AND type_id=?",
                                    arrayOf<Any>(qty, billId, tid)
                                )
                                mergedDetails++
                            }
                        }
                    }
                }
                o.optJSONArray("extras")?.let { extras ->
                    for (k in 0 until extras.length()) {
                        val xo = extras.getJSONObject(k)
                        val amt = xo.optDouble("amount", 0.0)
                        if (amt <= 0.0) continue
                        val nm = xo.optString("name", "额外收费")
                        val dup = db.rawQuery(
                            "SELECT COUNT(*) FROM bill_extra WHERE bill_id=? AND name=? AND amount=?",
                            arrayOf(billId.toString(), nm, amt.toString())
                        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                        if (dup > 0) continue
                        db.insert("bill_extra", null, ContentValues().apply {
                            put("bill_id", billId)
                            put("name", nm)
                            put("amount", amt)
                            put("sort", k)
                        })
                        mergedDetails++
                    }
                }
                o.optJSONArray("empties")?.let { empties ->
                    for (k in 0 until empties.length()) {
                        val eo = empties.getJSONObject(k)
                        val qty = eo.optInt("qty")
                        if (qty <= 0) continue
                        val tid = typeId(eo.optString("type"))
                        val dup = db.rawQuery(
                            "SELECT COUNT(*) FROM empty_return WHERE bill_id=? AND type_id=? AND qty=?",
                            arrayOf(billId.toString(), tid.toString(), qty.toString())
                        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                        if (dup > 0) continue
                        db.insert("empty_return", null, ContentValues().apply {
                            put("customer_id", cid)
                            put("type_id", tid)
                            put("qty", qty)
                            put("ts", ts)
                            put("bill_id", billId)
                        })
                        mergedDetails++
                    }
                }
                o.optJSONArray("bottles")?.let { btls ->
                    for (k in 0 until btls.length()) {
                        val bo = btls.getJSONObject(k)
                        val qty = bo.optInt("qty")
                        if (qty <= 0) continue
                        val tid = typeId(bo.optString("type"))
                        val kind = bo.optString("kind", "押瓶")
                        val dup = db.rawQuery(
                            "SELECT COUNT(*) FROM bill_bottle WHERE bill_id=? AND type_id=? AND kind=? AND qty=?",
                            arrayOf(billId.toString(), tid.toString(), kind, qty.toString())
                        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                        if (dup > 0) continue
                        db.insert("bill_bottle", null, ContentValues().apply {
                            put("bill_id", billId)
                            put("type_id", tid)
                            put("kind", kind)
                            put("qty", qty)
                            // 老备份里押/卖瓶的钱是手写在额外收费里的，没有这个字段就给 0，
                            // 免得和新加的押/卖瓶价重复算两遍
                            put("unit_price", bo.optDouble("price", 0.0))
                        })
                        if (!newShape) {
                            db.execSQL(
                                "UPDATE bill_item SET qty=qty+? WHERE bill_id=? AND type_id=?",
                                arrayOf<Any>(qty, billId, tid)
                            )
                            db.rawQuery(
                                "SELECT 1 FROM bill_item WHERE bill_id=? AND type_id=?",
                                arrayOf(billId.toString(), tid.toString())
                            ).use { ic ->
                                if (!ic.moveToFirst()) {
                                    db.execSQL(
                                        "INSERT INTO bill_item(bill_id,type_id,qty,unit_price)" +
                                            " VALUES(?,?,?,(SELECT COALESCE(sell_price,0)" +
                                            " FROM bottle_type WHERE id=?))",
                                        arrayOf<Any>(billId, tid, qty, tid)
                                    )
                                }
                            }
                        }
                        mergedDetails++
                    }
                }
                // 明细动过了，单子金额按「明细 + 额外收费 + 押/卖瓶」重算，欠款 = 总额 - 已收
                val sum = db.rawQuery(
                    """SELECT (SELECT COALESCE(SUM(qty*unit_price),0) FROM bill_item WHERE bill_id=?)
                       + (SELECT COALESCE(SUM(amount),0) FROM bill_extra WHERE bill_id=?)
                       + (SELECT COALESCE(SUM(qty*unit_price),0) FROM bill_bottle WHERE bill_id=?)""",
                    arrayOf(billId.toString(), billId.toString(), billId.toString())
                ).use { if (it.moveToFirst()) it.getDouble(0) else 0.0 }
                if (sum > 0.0) {
                    db.execSQL(
                        "UPDATE bill SET total=?, credit=MAX(0,?-cash-wechat-alipay) WHERE id=?",
                        arrayOf<Any>(sum, sum, billId)
                    )
                }
            }

            /** 同一次充气两边都有：按瓶种补进缺的明细，只数取大的，价格别把已有的冲掉 */
            fun mergeFillDetail(fillId: Long, o: JSONObject) {
                o.optJSONArray("items")?.let { items ->
                    for (k in 0 until items.length()) {
                        val io = items.getJSONObject(k)
                        val qin = io.optInt("in")
                        val qout = io.optInt("out")
                        if (qin <= 0 && qout <= 0) continue
                        val price = io.optDouble("price", 0.0)
                        val tid = typeId(io.optString("type"))
                        val have = db.rawQuery(
                            "SELECT id,qty_in,qty_out FROM fill_item WHERE fill_id=? AND type_id=?",
                            arrayOf(fillId.toString(), tid.toString())
                        ).use {
                            if (it.moveToFirst()) Triple(it.getLong(0), it.getInt(1), it.getInt(2)) else null
                        }
                        if (have == null) {
                            db.insert("fill_item", null, ContentValues().apply {
                                put("fill_id", fillId)
                                put("type_id", tid)
                                put("qty_in", qin)
                                put("qty_out", qout)
                                put("unit_price", price)
                            })
                            mergedDetails++
                        } else {
                            val (id, hin, hout) = have
                            if (qin > hin || qout > hout) {
                                db.execSQL(
                                    "UPDATE fill_item SET qty_in=?,qty_out=?," +
                                        "unit_price=CASE WHEN unit_price>0 THEN unit_price ELSE ? END" +
                                        " WHERE id=?",
                                    arrayOf<Any>(maxOf(qin, hin), maxOf(qout, hout), price, id)
                                )
                                mergedDetails++
                            }
                        }
                    }
                }
            }

            root.optJSONArray("types")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val t = arr.getJSONObject(i)
                    typeId(
                        t.optString("name"), t.optDouble("weight", 0.0),
                        t.optDouble("sell", 0.0), t.optDouble("fill", 0.0),
                        t.optInt("sort", 99), t.optBoolean("active", true),
                        // 老备份没有这两项，缺的时候给 null，别把对面已经设好的押/卖瓶价抹成 0
                        if (t.has("deposit")) t.optDouble("deposit", 0.0) else null,
                        if (t.has("out")) t.optDouble("out", 0.0) else null,
                        force = true
                    )
                }
            }

            if (scope.contains(CUSTOMERS)) {
                root.optJSONArray("customers")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val name = o.optString("name")
                        if (name.isBlank()) continue
                        val before = if (custByName.containsKey(name)) 1 else 0
                        val cid = customerId(
                            name, o.optString("note"),
                            o.optLong("createdAt", System.currentTimeMillis())
                        )
                        if (before > 0) skipped++
                        val phones = o.optJSONArray("phones")
                        if (phones != null) {
                            for (p in 0 until phones.length()) {
                                val po = phones.getJSONObject(p)
                                val phone = po.optString("phone")
                                if (phone.isBlank()) continue
                                val dup = db.rawQuery(
                                    "SELECT COUNT(*) FROM customer_phone WHERE customer_id=? AND phone=?",
                                    arrayOf(cid.toString(), phone)
                                ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                                if (dup > 0) continue
                                db.insert("customer_phone", null, ContentValues().apply {
                                    put("customer_id", cid)
                                    put("phone", phone)
                                    put("label", po.optString("label"))
                                    put("sort", p)
                                })
                            }
                        }
                        val addrs = o.optJSONArray("addrs")
                        if (addrs != null) {
                            for (a in 0 until addrs.length()) {
                                val ao = addrs.getJSONObject(a)
                                val addr = ao.optString("addr")
                                if (addr.isBlank()) continue
                                val dup = db.rawQuery(
                                    "SELECT COUNT(*) FROM customer_addr WHERE customer_id=? AND addr=?",
                                    arrayOf(cid.toString(), addr)
                                ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                                if (dup > 0) continue
                                db.insert("customer_addr", null, ContentValues().apply {
                                    put("customer_id", cid)
                                    put("addr", addr)
                                    put("label", ao.optString("label"))
                                    if (ao.has("lat") && ao.has("lng")) {
                                        put("lat", ao.getDouble("lat"))
                                        put("lng", ao.getDouble("lng"))
                                    }
                                    put("sort", a)
                                })
                            }
                        }
                        tick("正在写入 ${label(CUSTOMERS)}")
                    }
                }
            }

            if (scope.contains(BILLS)) {
                root.optJSONArray("bills")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val cname = o.optString("customer")
                        if (cname.isBlank()) continue
                        val cid = customerId(cname)
                        tick("正在写入 ${label(BILLS)}")
                        val ts = o.optLong("ts", System.currentTimeMillis())
                        val seen = billTsByCust.getOrPut(cid) { HashSet() }
                        if (!seen.add(ts)) {
                            // 同一张单（同客户同时间）两边都有：不重开单，但对面这单上的明细要补齐
                            val eid = billKey["$cid|$ts"] ?: db.rawQuery(
                                "SELECT id FROM bill WHERE customer_id=? AND ts=? ORDER BY id LIMIT 1",
                                arrayOf(cid.toString(), ts.toString())
                            ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
                            if (eid > 0L) {
                                billKey["$cid|$ts"] = eid
                                mergeBillDetail(eid, cid, ts, o)
                            }
                            skipped++
                            continue
                        }
                        val items = o.optJSONArray("items") ?: JSONArray()
                        var total = 0.0
                        for (k in 0 until items.length()) {
                            val it0 = items.getJSONObject(k)
                            total += it0.optInt("qty") * it0.optDouble("price", 0.0)
                        }
                        // 额外收费也要算进总额，否则两边总额对不上
                        val extrasArr = o.optJSONArray("extras")
                        var extraSum = 0.0
                        if (extrasArr != null) {
                            for (k in 0 until extrasArr.length()) {
                                extraSum += extrasArr.getJSONObject(k).optDouble("amount", 0.0)
                            }
                        }
                        total += extraSum
                        if (total <= 0.0) total = o.optDouble("total", 0.0)
                        val billCv = ContentValues().apply {
                            put("customer_id", cid)
                            put("ts", ts)
                            put("total", total)
                            put("cash", o.optDouble("cash", 0.0))
                            put("wechat", o.optDouble("wechat", 0.0))
                            put("alipay", o.optDouble("alipay", 0.0))
                            put("credit", o.optDouble("credit", 0.0))
                            put("note", o.optString("note"))
                            // 对面还没送气的预售单，导进来也别当成已经出库了
                            put("delivered", if (o.optBoolean("delivered", true)) 1 else 0)
                            // 送气时间：新款备份带着；老备份没有这列，按「开单即送气」补成 ts
                            val dat = o.optLong("deliveredAt", 0L)
                            if (o.optBoolean("delivered", true)) {
                                put("delivered_at", if (dat > 0L) dat else ts)
                            } else {
                                putNull("delivered_at")
                            }
                        }
                        val billId = db.insert("bill", null, billCv)
                        if (billId <= 0) {
                            skipped++
                            continue
                        }
                        newBills++
                        billKey["$cid|$ts"] = billId
                        for (k in 0 until items.length()) {
                            val it0 = items.getJSONObject(k)
                            val qty = it0.optInt("qty")
                            if (qty <= 0) continue
                            val tid = typeId(it0.optString("type"), sell = it0.optDouble("price", 0.0))
                            db.insert("bill_item", null, ContentValues().apply {
                                put("bill_id", billId)
                                put("type_id", tid)
                                put("qty", qty)
                                put("unit_price", it0.optDouble("price", 0.0))
                            })
                        }
                        val empties = o.optJSONArray("empties")
                        if (empties != null) {
                            for (k in 0 until empties.length()) {
                                val eo = empties.getJSONObject(k)
                                val qty = eo.optInt("qty")
                                if (qty <= 0) continue
                                db.insert("empty_return", null, ContentValues().apply {
                                    put("customer_id", cid)
                                    put("type_id", typeId(eo.optString("type")))
                                    put("qty", qty)
                                    put("ts", ts)
                                    put("bill_id", billId)
                                })
                            }
                        }
                        if (extrasArr != null) {
                            for (k in 0 until extrasArr.length()) {
                                val xo = extrasArr.getJSONObject(k)
                                val amt = xo.optDouble("amount", 0.0)
                                if (amt <= 0.0) continue
                                db.insert("bill_extra", null, ContentValues().apply {
                                    put("bill_id", billId)
                                    put("name", xo.optString("name", "额外收费"))
                                    put("amount", amt)
                                    put("sort", k)
                                })
                            }
                        }
                        // 押出去 / 卖断的瓶：数量照原样记回来，库存才和对面一致
                        o.optJSONArray("bottles")?.let { btls ->
                            for (k in 0 until btls.length()) {
                                val bo = btls.getJSONObject(k)
                                val qty = bo.optInt("qty")
                                if (qty <= 0) continue
                                val tid = typeId(bo.optString("type"))
                                db.insert("bill_bottle", null, ContentValues().apply {
                                    put("bill_id", billId)
                                    put("type_id", tid)
                                    put("kind", bo.optString("kind", "押瓶"))
                                    put("qty", qty)
                                    put("unit_price", bo.optDouble("price", 0.0))
                                })
                                // 老备份（有个版本之前）押/卖断只数没并进明细，这里补上，
                                // 不然导进来会多出欠瓶、卖气只数也少算
                                if (!newShape) {
                                    db.execSQL(
                                        "UPDATE bill_item SET qty=qty+? WHERE bill_id=? AND type_id=?",
                                        arrayOf<Any>(qty, billId, tid)
                                    )
                                    db.rawQuery(
                                        "SELECT 1 FROM bill_item WHERE bill_id=? AND type_id=?",
                                        arrayOf(billId.toString(), tid.toString())
                                    ).use { ic ->
                                        if (!ic.moveToFirst()) {
                                            db.execSQL(
                                                "INSERT INTO bill_item(bill_id,type_id,qty,unit_price)" +
                                                    " VALUES(?,?,?,(SELECT COALESCE(sell_price,0)" +
                                                    " FROM bottle_type WHERE id=?))",
                                                arrayOf<Any>(billId, tid, qty, tid)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 不挂单的空瓶收回：按 客户 + 瓶种 + 时间 + 数量 去重
            root.optJSONArray("emptyReturns")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val cname = o.optString("customer")
                    if (cname.isBlank()) continue
                    tick("正在写入 空瓶回收")
                    val qty = o.optInt("qty")
                    if (qty <= 0) continue
                    val ts = o.optLong("ts", 0L)
                    if (ts <= 0L) continue
                    val cid = customerId(cname)
                    val tid = typeId(o.optString("type"))
                    if (!erKeys.add("$cid|$tid|$ts|$qty")) {
                        skipped++
                        continue
                    }
                    db.insert("empty_return", null, ContentValues().apply {
                        put("customer_id", cid)
                        put("type_id", tid)
                        put("qty", qty)
                        put("ts", ts)
                    })
                }
            }

            if (scope.contains(REPAYS)) {
                root.optJSONArray("repays")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val cname = o.optString("customer")
                        if (cname.isBlank()) continue
                        val cid = customerId(cname)
                        val ts = o.optLong("ts", System.currentTimeMillis())
                        tick("正在写入 ${label(REPAYS)}")
                        val amount = o.optDouble("amount", 0.0)
                        if (amount <= 0.0) continue
                        if (!repayKeys.add("$cid|$ts|$amount")) {
                            skipped++
                            continue
                        }
                        db.insert("repay", null, ContentValues().apply {
                            put("customer_id", cid)
                            put("amount", amount)
                            put("ts", ts)
                            put("note", o.optString("note"))
                            put("way", o.optString("way"))
                            val bts = o.optLong("billTs", 0L)
                            if (bts > 0L) {
                                val bid = billKey["$cid|$bts"] ?: db.rawQuery(
                                    "SELECT id FROM bill WHERE customer_id=? AND ts=? LIMIT 1",
                                    arrayOf(cid.toString(), bts.toString())
                                ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
                                if (bid > 0L) put("bill_id", bid)
                            }
                        })
                        newRepays++
                    }
                }
            }

            if (scope.contains(FILLS)) {
                root.optJSONArray("fills")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val ts = o.optLong("ts", System.currentTimeMillis())
                        tick("正在写入 ${label(FILLS)}")
                        val amount = o.optDouble("amount", 0.0)
                        if (!fillKeys.add("$ts|$amount")) {
                            // 同一次充气两边都有：这趟进了/出了几瓶也要合并，别整笔丢掉
                            val efid = db.rawQuery(
                                "SELECT id FROM fill WHERE ts=? AND amount=? LIMIT 1",
                                arrayOf(ts.toString(), amount.toString())
                            ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
                            if (efid > 0L) mergeFillDetail(efid, o)
                            skipped++
                            continue
                        }
                        val fid = db.insert("fill", null, ContentValues().apply {
                            put("ts", ts)
                            put("station", o.optString("station"))
                            put("amount", amount)
                            put("paid", o.optDouble("paid", 0.0))
                            put("credit", o.optDouble("credit", 0.0))
                            put("note", o.optString("note"))
                        })
                        if (fid <= 0) {
                            skipped++
                            continue
                        }
                        newFills++
                        val items = o.optJSONArray("items")
                        if (items != null) {
                            for (k in 0 until items.length()) {
                                val io = items.getJSONObject(k)
                                val qin = io.optInt("in")
                                val qout = io.optInt("out")
                                if (qin <= 0 && qout <= 0) continue
                                db.insert("fill_item", null, ContentValues().apply {
                                    put("fill_id", fid)
                                    put("type_id", typeId(io.optString("type")))
                                    put("qty_in", qin)
                                    put("qty_out", qout)
                                    put("unit_price", io.optDouble("price", 0.0))
                                })
                            }
                        }
                    }
                }
            }

            if (scope.contains(STOCK)) {
                root.optJSONArray("openings")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        tick("正在写入 ${label(STOCK)}")
                        val o = arr.getJSONObject(i)
                        val tid = typeId(o.optString("type"))
                        val full = o.optInt("full")
                        val empty = o.optInt("empty")
                        val exists = db.rawQuery(
                            "SELECT COUNT(*) FROM opening WHERE type_id=?", arrayOf(tid.toString())
                        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                        val cv = ContentValues().apply {
                            put("type_id", tid)
                            put("full_qty", full)
                            put("empty_qty", empty)
                        }
                        if (exists > 0) {
                            if (replaceTypes.contains(STOCK)) {
                                db.update("opening", cv, "type_id=?", arrayOf(tid.toString()))
                                newOpenings++
                            } else {
                                skipped++
                            }
                        } else {
                            db.insert("opening", null, cv)
                            newOpenings++
                        }
                    }
                }

                // 库存调整：按 瓶种 + 时间 + 两个增减数 去重，同一笔别重复计
                root.optJSONArray("stockAdjs")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        tick("正在写入 ${label(STOCK)}")
                        val ts = o.optLong("ts", 0L)
                        val full = o.optInt("full")
                        val empty = o.optInt("empty")
                        if (ts <= 0L || (full == 0 && empty == 0)) continue
                        val tid = typeId(o.optString("type"))
                        val money = o.optDouble("amount", 0.0)
                        if (!adjKeys.add("$tid|$ts|$full|$empty")) {
                            // 老版本同步过来的这几条只有数量、金额是 0（导出时漏了 amount 列）。
                            // 这次对面带着钱过来，就把钱补上，不然得整类覆盖才能修好
                            if (money != 0.0) {
                                db.rawQuery(
                                    "SELECT id,amount FROM stock_adj WHERE type_id=? AND ts=?" +
                                        " AND full_delta=? AND empty_delta=?",
                                    arrayOf(tid.toString(), ts.toString(), full.toString(), empty.toString())
                                ).use { c ->
                                    if (c.moveToFirst() && Math.abs(c.getDouble(1)) < 0.005) {
                                        db.update(
                                            "stock_adj",
                                            ContentValues().apply { put("amount", money) },
                                            "id=?", arrayOf(c.getLong(0).toString())
                                        )
                                        fixedAdjs++
                                    } else {
                                        skipped++
                                    }
                                }
                            } else {
                                skipped++
                            }
                            continue
                        }
                        db.insert("stock_adj", null, ContentValues().apply {
                            put("ts", ts)
                            put("type_id", tid)
                            put("full_delta", full)
                            put("empty_delta", empty)
                            put("kind", o.optString("kind"))
                            put("note", o.optString("note"))
                            // 老备份里没这个字段，按 0 处理（只有数量没有钱）
                            put("amount", money)
                        })
                        newAdjs++
                    }
                }
            }

            if (scope.contains(CASH)) {
                root.optJSONArray("cashDays")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        tick("正在写入 ${label(CASH)}")
                        val day = o.optLong("day", 0L)
                        if (day <= 0L) continue
                        val now = Repo.todayStart()
                        val exists = db.rawQuery(
                            "SELECT COUNT(*) FROM cash_day WHERE day=?", arrayOf(day.toString())
                        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                        val cv = ContentValues().apply {
                            put("day", day)
                            val cash = o.optDouble("cash", 0.0)
                            val wechat = o.optDouble("wechat", 0.0)
                            val alipay = o.optDouble("alipay", 0.0)
                            val amount = o.optDouble("amount", cash + wechat + alipay)
                            put("amount", amount)
                            // 老备份只有总数、没有分渠道，就整笔算现金
                            put("cash", if (cash + wechat + alipay > 0.0) cash else amount)
                            put("wechat", wechat)
                            put("alipay", alipay)
                            put("note", o.optString("note"))
                            put("ts", o.optLong("ts", now))
                        }
                        if (exists > 0) {
                            if (replaceTypes.contains(CASH)) {
                                db.update("cash_day", cv, "day=?", arrayOf(day.toString()))
                                newCash++
                            } else {
                                skipped++
                            }
                        } else {
                            db.insert("cash_day", null, cv)
                            newCash++
                        }
                    }
                }
                root.optJSONArray("cashOuts")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val ts = o.optLong("ts", 0L)
                        tick("正在写入 ${label(CASH)}")
                        val amount = o.optDouble("amount", 0.0)
                        if (ts <= 0L || amount <= 0.0) continue
                        val dup = db.rawQuery(
                            "SELECT COUNT(*) FROM cash_out WHERE ts=? AND amount=?",
                            arrayOf(ts.toString(), amount.toString())
                        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                        if (dup > 0) {
                            skipped++
                            continue
                        }
                        db.insert("cash_out", null, ContentValues().apply {
                            put("ts", ts)
                            put("day", o.optLong("day", ts))
                            put("amount", amount)
                            put("note", o.optString("note"))
                        })
                        newCash++
                    }
                }
            }

            // 数据整批换过一遍，汇总表整份重算（事务里做，和导入同生共死）
            onProgress?.invoke("正在重建统计…", grandTotal.toLong(), grandTotal.toLong())
            Repo.rebuildStatsOn(db)
            db.setTransactionSuccessful()
        } catch (e: Exception) {
            return Result(false, "导入中断：${e.message ?: e.javaClass.simpleName}，数据没动")
        } finally {
            db.endTransaction()
            // 整库写完了，Repo 里缓存的聚合结果一并作废
            Repo.invalidate()
        }
        val anythingReplaced = replaceTypes.isNotEmpty()
        val msg = buildString {
            append(if (anythingReplaced) "已导入（部分覆盖）" else "已合并导入")
            append("：客户 $newCustomers、开单 $newBills、收款 $newRepays、充气 $newFills")
            if (newOpenings > 0) append("、期初 $newOpenings")
            if (newAdjs > 0) append("、库存调整 $newAdjs 条")
            if (fixedAdjs > 0) append("、补库存金额 $fixedAdjs 条")
            if (newCash > 0) append("、记账 $newCash 条")
            if (skipped > 0) append("，跳过重复 $skipped 条")
            if (mergedDetails > 0) append("，补明细 $mergedDetails 条")
        }
        return Result(true, msg, newCustomers, newBills, newRepays, newFills, newOpenings, skipped, newCash, newAdjs)
    }
}
