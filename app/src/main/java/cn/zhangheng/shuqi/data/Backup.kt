package cn.zhangheng.shuqi.data

import android.content.ContentValues
import org.json.JSONArray
import org.json.JSONObject

/**
 * 备份 / 同步。备份是一份自包含的 JSON（瓶种、客户都按名字写），
 * 所以换手机、发给另一台手机导入都能直接对上，不依赖自增 id。
 */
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

    fun exportJson(scope: Set<String>): String {
        val db = Repo.db()
        val root = JSONObject()
        root.put("app", "shuqi-gas")
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("scope", JSONArray(scope.toList()))

        // 瓶种：只要备份里可能出现开单/充气，就把瓶种带上，否则对面认不出名字
        val withTypes = scope.contains(TYPES) || scope.contains(BILLS) || scope.contains(FILLS)
        if (withTypes) {
            val arr = JSONArray()
            db.rawQuery(
                "SELECT name,weight,sell_price,fill_price,sort,active FROM bottle_type ORDER BY sort,id",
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
                    )
                }
            }
            root.put("types", arr)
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
                }
            }
            root.put("customers", arr)
        }

        if (scope.contains(BILLS)) {
            val arr = JSONArray()
            db.rawQuery(
                """SELECT b.id,b.ts,b.total,b.cash,b.wechat,b.alipay,b.credit,b.note,c.name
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
                    arr.put(o)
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
                }
            }
            root.put("openings", arr)

            // 库存调整（买新瓶、报废）也算库存，之前只导期初，同步过去两边的库存对不上
            val adjs = JSONArray()
            db.rawQuery(
                """SELECT t.name,a.ts,a.full_delta,a.empty_delta,a.kind,a.note FROM stock_adj a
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
                    )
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
                }
            }
            root.put("cashOuts", outArr)
        }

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

    /** 自动快照：覆盖导入前 / 每天首次打开时留一份整库备份，存在应用私有目录，只留最近 5 份 */
    fun snapshot(tag: String = "auto"): String {
        return try {
            val dir = java.io.File(Repo.appContext().filesDir, "auto-backup").apply { mkdirs() }
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.CHINA)
                .format(java.util.Date())
            val f = java.io.File(dir, "快照-$tag-$stamp.json")
            f.writeText(exportJson(ALL.toSet()))
            // 按文件时间排，不能按文件名：文件名里 tag 在时间前面，
            // 「每日」和「覆盖前」混在一起时字典序会把新的误删
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
            f.absolutePath
        } catch (e: Exception) {
            ""
        }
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

    fun importJson(json: String, scope: Set<String>, replace: Boolean): Result =
        importJson(json, scope, if (replace) scope else emptySet())

    /**
     * 逐类导入：replaceTypes 里的种类先清空再写（覆盖），其余按合并处理。
     */
    fun importJson(json: String, scope: Set<String>, replaceTypes: Set<String>): Result {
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
        var newCustomers = 0
        var newBills = 0
        var newRepays = 0
        var newFills = 0
        var newOpenings = 0
        var newAdjs = 0
        var newCash = 0
        var skipped = 0
        // 收款靠「客户+单据时间」重新挂到单上，备份里不存自增 id
        val billKey = mutableMapOf<String, Long>()

        db.beginTransaction()
        try {
            // 覆盖的种类先清空，连带清掉挂在客户身上的明细
            if (replaceTypes.isNotEmpty()) {
                if (scope.contains(BILLS) && replaceTypes.contains(BILLS)) {
                    db.delete("bill_item", null, null)
                    db.delete("empty_return", null, null)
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

            fun typeId(name: String, weight: Double? = null, sell: Double? = null,
                       fill: Double? = null, sort: Int? = null, active: Boolean? = null): Long {
                val exist = db.rawQuery(
                    "SELECT id FROM bottle_type WHERE name=? LIMIT 1", arrayOf(name)
                ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
                if (exist > 0L) {
                    if (replaceTypes.contains(TYPES)) {
                        val cv = ContentValues()
                        weight?.let { cv.put("weight", it) }
                        sell?.let { cv.put("sell_price", it) }
                        fill?.let { cv.put("fill_price", it) }
                        sort?.let { cv.put("sort", it) }
                        active?.let { cv.put("active", if (it) 1 else 0) }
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
                }
                return db.insert("bottle_type", null, cv)
            }

            fun customerId(name: String, note: String? = null, createdAt: Long? = null): Long {
                val exist = db.rawQuery(
                    "SELECT id FROM customer WHERE name=? ORDER BY id LIMIT 1", arrayOf(name)
                ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
                if (exist > 0L) {
                    if (!note.isNullOrBlank()) {
                        val cv = ContentValues().apply { put("note", note) }
                        db.update("customer", cv, "id=? AND note=''", arrayOf(exist.toString()))
                    }
                    return exist
                }
                val cv = ContentValues().apply {
                    put("name", name)
                    put("note", note ?: "")
                    put("created_at", createdAt ?: System.currentTimeMillis())
                }
                newCustomers++
                return db.insert("customer", null, cv)
            }

            root.optJSONArray("types")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val t = arr.getJSONObject(i)
                    typeId(
                        t.optString("name"), t.optDouble("weight", 0.0),
                        t.optDouble("sell", 0.0), t.optDouble("fill", 0.0),
                        t.optInt("sort", 99), t.optBoolean("active", true)
                    )
                }
            }

            if (scope.contains(CUSTOMERS)) {
                root.optJSONArray("customers")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val name = o.optString("name")
                        if (name.isBlank()) continue
                        val before = db.rawQuery(
                            "SELECT COUNT(*) FROM customer WHERE name=?", arrayOf(name)
                        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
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
                        val ts = o.optLong("ts", System.currentTimeMillis())
                        val dup = db.rawQuery(
                            "SELECT COUNT(*) FROM bill WHERE customer_id=? AND ts=?",
                            arrayOf(cid.toString(), ts.toString())
                        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                        if (dup > 0) {
                            skipped++
                            continue
                        }
                        val items = o.optJSONArray("items") ?: JSONArray()
                        var total = 0.0
                        for (k in 0 until items.length()) {
                            val it0 = items.getJSONObject(k)
                            total += it0.optInt("qty") * it0.optDouble("price", 0.0)
                        }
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
                    }
                }
            }

            // 不挂单的空瓶收回：按 客户 + 瓶种 + 时间 + 数量 去重
            root.optJSONArray("emptyReturns")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val cname = o.optString("customer")
                    if (cname.isBlank()) continue
                    val qty = o.optInt("qty")
                    if (qty <= 0) continue
                    val ts = o.optLong("ts", 0L)
                    if (ts <= 0L) continue
                    val cid = customerId(cname)
                    val tid = typeId(o.optString("type"))
                    val dup = db.rawQuery(
                        """SELECT COUNT(*) FROM empty_return
                           WHERE customer_id=? AND type_id=? AND ts=? AND qty=? AND bill_id IS NULL""",
                        arrayOf(cid.toString(), tid.toString(), ts.toString(), qty.toString())
                    ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                    if (dup > 0) {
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
                        val amount = o.optDouble("amount", 0.0)
                        if (amount <= 0.0) continue
                        val dup = db.rawQuery(
                            "SELECT COUNT(*) FROM repay WHERE customer_id=? AND ts=? AND amount=?",
                            arrayOf(cid.toString(), ts.toString(), amount.toString())
                        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                        if (dup > 0) {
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
                        val amount = o.optDouble("amount", 0.0)
                        val dup = db.rawQuery(
                            "SELECT COUNT(*) FROM fill WHERE ts=? AND amount=?",
                            arrayOf(ts.toString(), amount.toString())
                        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                        if (dup > 0) {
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
                        val ts = o.optLong("ts", 0L)
                        val full = o.optInt("full")
                        val empty = o.optInt("empty")
                        if (ts <= 0L || (full == 0 && empty == 0)) continue
                        val tid = typeId(o.optString("type"))
                        val dup = db.rawQuery(
                            """SELECT COUNT(*) FROM stock_adj
                               WHERE type_id=? AND ts=? AND full_delta=? AND empty_delta=?""",
                            arrayOf(tid.toString(), ts.toString(), full.toString(), empty.toString())
                        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                        if (dup > 0) {
                            skipped++
                            continue
                        }
                        db.insert("stock_adj", null, ContentValues().apply {
                            put("ts", ts)
                            put("type_id", tid)
                            put("full_delta", full)
                            put("empty_delta", empty)
                            put("kind", o.optString("kind"))
                            put("note", o.optString("note"))
                        })
                        newAdjs++
                    }
                }
            }

            if (scope.contains(CASH)) {
                root.optJSONArray("cashDays")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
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

            db.setTransactionSuccessful()
        } catch (e: Exception) {
            return Result(false, "导入中断：${e.message ?: e.javaClass.simpleName}，数据没动")
        } finally {
            db.endTransaction()
        }
        val anythingReplaced = replaceTypes.isNotEmpty()
        val msg = buildString {
            append(if (anythingReplaced) "已导入（部分覆盖）" else "已合并导入")
            append("：客户 $newCustomers、开单 $newBills、收款 $newRepays、充气 $newFills")
            if (newOpenings > 0) append("、期初 $newOpenings")
            if (newAdjs > 0) append("、库存调整 $newAdjs 条")
            if (newCash > 0) append("、记账 $newCash 条")
            if (skipped > 0) append("，跳过重复 $skipped 条")
        }
        return Result(true, msg, newCustomers, newBills, newRepays, newFills, newOpenings, skipped, newCash, newAdjs)
    }
}
