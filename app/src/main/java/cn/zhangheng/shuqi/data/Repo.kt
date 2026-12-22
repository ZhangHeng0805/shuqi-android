package cn.zhangheng.shuqi.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Repo {

    private var helper: DbHelper? = null
    private var appCtx: Context? = null

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        if (helper == null) helper = DbHelper(ctx.applicationContext)
    }

    /** 存取应用私有文件（自动快照之类）用 */
    fun appContext(): Context = appCtx ?: throw IllegalStateException("Repo 还没 init")

    private fun r() = helper!!.readableDatabase
    private fun w() = helper!!.writableDatabase

    /** 备份 / 恢复这类整库操作直接用，省得把每张表都包一层。 */
    fun db(): android.database.sqlite.SQLiteDatabase = w()

    private fun Cursor.str(c: String) = getString(getColumnIndexOrThrow(c)) ?: ""
    private fun Cursor.dbl(c: String) = getDouble(getColumnIndexOrThrow(c))
    private fun Cursor.lng(c: String) = getLong(getColumnIndexOrThrow(c))
    private fun Cursor.int(c: String) = getInt(getColumnIndexOrThrow(c))

    // ---------- 瓶种 ----------

    fun types(includeInactive: Boolean = false): List<BottleType> {
        val sql = "SELECT id,name,weight,sell_price,fill_price,active FROM bottle_type" +
            (if (includeInactive) "" else " WHERE active=1") + " ORDER BY sort,id"
        val out = mutableListOf<BottleType>()
        r().rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                out += BottleType(
                    c.lng("id"), c.str("name"), c.dbl("weight"),
                    c.dbl("sell_price"), c.dbl("fill_price"), c.int("active") == 1
                )
            }
        }
        return out
    }

    fun saveType(
        id: Long?, name: String, weight: Double,
        sellPrice: Double, fillPrice: Double, active: Boolean = true
    ): Long {
        val cv = ContentValues().apply {
            put("name", name)
            put("weight", weight)
            put("sell_price", sellPrice)
            put("fill_price", fillPrice)
            put("active", if (active) 1 else 0)
        }
        return if (id == null) {
            cv.put("sort", types(true).size)
            w().insert("bottle_type", null, cv)
        } else {
            w().update("bottle_type", cv, "id=?", arrayOf(id.toString()))
            id
        }
    }

    fun setActive(typeId: Long, active: Boolean) {
        val cv = ContentValues().apply { put("active", if (active) 1 else 0) }
        w().update("bottle_type", cv, "id=?", arrayOf(typeId.toString()))
    }

    // ---------- 库存 ----------

    fun stock(): List<StockLine> {
        val sql = """
            SELECT t.id,t.name,t.weight,t.sell_price,t.fill_price,
              COALESCE(o.full_qty,0)+COALESCE(fi.q,0)-COALESCE(bi.q,0)+COALESCE(ad.f,0) AS full_qty,
              COALESCE(o.empty_qty,0)+COALESCE(er.q,0)-COALESCE(fo.q,0)+COALESCE(ad.e,0) AS empty_qty,
              COALESCE(bi.q,0)-COALESCE(er.q,0) AS at_cust
            FROM bottle_type t
            LEFT JOIN opening o ON o.type_id=t.id
            LEFT JOIN (SELECT type_id,SUM(qty_in) q FROM fill_item GROUP BY type_id) fi ON fi.type_id=t.id
            LEFT JOIN (SELECT type_id,SUM(qty_out) q FROM fill_item GROUP BY type_id) fo ON fo.type_id=t.id
            LEFT JOIN (SELECT type_id,SUM(qty) q FROM bill_item GROUP BY type_id) bi ON bi.type_id=t.id
            LEFT JOIN (SELECT type_id,SUM(qty) q FROM empty_return GROUP BY type_id) er ON er.type_id=t.id
            LEFT JOIN (SELECT type_id,SUM(full_delta) f,SUM(empty_delta) e FROM stock_adj GROUP BY type_id) ad
                   ON ad.type_id=t.id
            WHERE t.active=1 ORDER BY t.sort,t.id
        """.trimIndent()
        val out = mutableListOf<StockLine>()
        r().rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                val t = BottleType(
                    c.lng("id"), c.str("name"), c.dbl("weight"),
                    c.dbl("sell_price"), c.dbl("fill_price")
                )
                out += StockLine(t, c.int("full_qty"), c.int("empty_qty"), c.int("at_cust"))
            }
        }
        return out
    }

    /**
     * 库存数据最早的那一天：开单、充气、退空瓶、新增报废里最早的一条。
     * 一条记录都没有就返回今天。每日结存从这里开始列，不再只倒退 14 天。
     */
    fun firstStockDay(): Long {
        val sql = """
            SELECT MIN(t) FROM (
              SELECT MIN(ts) AS t FROM bill
              UNION ALL SELECT MIN(ts) FROM fill
              UNION ALL SELECT MIN(ts) FROM empty_return
              UNION ALL SELECT MIN(ts) FROM stock_adj
            )
        """.trimIndent()
        var minTs = 0L
        r().rawQuery(sql, null).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) minTs = c.getLong(0)
        }
        val cal = Calendar.getInstance()
        if (minTs > 0) cal.timeInMillis = minTs
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /**
     * 每天收工时的满瓶 / 空瓶 / 客户欠瓶。
     * 现在的数是准的，往前用当天的进销（开单、充气、退瓶、新增报废）倒推，
     * 所以历史不用另存一份表，改了单子也会跟着对。
     *
     * @param days 传 0（默认）就一直倒推到 [firstStockDay] 那天；传正数只看最近这么些天。
     */
    fun dailyStock(days: Int = 0): List<StockDay> {
        val cur = stock()
        var full = cur.sumOf { it.full }
        var empty = cur.sumOf { it.empty }
        var at = cur.sumOf { it.atCustomer }

        val delta = HashMap<String, IntArray>()
        val sql = """
            SELECT d,SUM(f) AS f,SUM(e) AS e,SUM(a) AS a FROM (
              SELECT date(ts/1000,'unixepoch','localtime') AS d,
                     full_delta AS f,empty_delta AS e,0 AS a
                FROM stock_adj
              UNION ALL
              SELECT date(t.ts/1000,'unixepoch','localtime'),
                     i.qty_in,-i.qty_out,0
                FROM fill_item i JOIN fill t ON t.id=i.fill_id
              UNION ALL
              SELECT date(b.ts/1000,'unixepoch','localtime'),
                     -i.qty,0,i.qty
                FROM bill_item i JOIN bill b ON b.id=i.bill_id
              UNION ALL
              SELECT date(r.ts/1000,'unixepoch','localtime'),
                     0,r.qty,-r.qty
                FROM empty_return r
            ) GROUP BY d
        """.trimIndent()
        r().rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                delta[c.getString(0)] = intArrayOf(c.getInt(1), c.getInt(2), c.getInt(3))
            }
        }

        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
        val base = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val out = ArrayList<StockDay>(if (days > 0) days else 64)
        val stop = if (days > 0) base.timeInMillis - (days - 1) * 86400000L else firstStockDay()
        var i = 0
        // 最多倒推 5 年，防止数据异常时死循环
        while (i < 1830) {
            val c = base.clone() as Calendar
            c.add(Calendar.DAY_OF_MONTH, -i)
            val day = c.timeInMillis
            if (day < stop) break
            out += StockDay(day, full, empty, at)
            // 再往前一天 = 今天这组数减掉今天发生的进出
            val d = delta[fmt.format(Date(day))]
            if (d != null) {
                full -= d[0]
                empty -= d[1]
                at -= d[2]
            }
            i++
        }
        return out
    }

    fun opening(typeId: Long): Pair<Int, Int> {        r().rawQuery("SELECT full_qty,empty_qty FROM opening WHERE type_id=?", arrayOf(typeId.toString()))
            .use { c -> if (c.moveToFirst()) return c.int("full_qty") to c.int("empty_qty") }
        return 0 to 0
    }

    fun setOpening(typeId: Long, full: Int, empty: Int) {
        val cv = ContentValues().apply {
            put("type_id", typeId)
            put("full_qty", full)
            put("empty_qty", empty)
        }
        w().insertWithOnConflict("opening", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** 库存调整：新增（买了新瓶）或报废（锈穿、不合格、丢失），delta 带正负。 */
    fun stockAdjust(typeId: Long, fullDelta: Int, emptyDelta: Int, kind: String, note: String = "") {
        w().insert("stock_adj", null, ContentValues().apply {
            put("ts", System.currentTimeMillis())
            put("type_id", typeId)
            put("full_delta", fullDelta)
            put("empty_delta", emptyDelta)
            put("kind", kind)
            put("note", note)
        })
    }

    fun stockAdjusts(limit: Int = 20): List<StockAdj> {
        val out = mutableListOf<StockAdj>()
        r().rawQuery(
            """SELECT a.id,a.ts,t.name,a.full_delta,a.empty_delta,a.kind,a.note
               FROM stock_adj a JOIN bottle_type t ON t.id=a.type_id
               ORDER BY a.ts DESC, a.id DESC LIMIT $limit""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += StockAdj(
                    c.lng("id"), c.lng("ts"), c.str("name"),
                    c.int("full_delta"), c.int("empty_delta"), c.str("kind"), c.str("note")
                )
            }
        }
        return out
    }

    fun deleteStockAdj(id: Long) {
        w().delete("stock_adj", "id=?", arrayOf(id.toString()))
    }

    // ---------- 客户 ----------

    fun customers(keyword: String): List<CustomerBrief> {
        val k = "%${keyword.trim()}%"
        // 欠款、欠瓶一次性聚合完再 JOIN 回来。以前是每户各跑 4 条相关子查询，
        // 45 户看不出差别，上千户就要逐户扫 4000 次；这样只扫一遍表。
        // 电话还是保留标量子查询：SQLite 3.22（Android 10）没有窗口函数，取不到「第一条」
        val sql = """
            SELECT c.id AS id, c.name AS name,
              (SELECT phone FROM customer_phone p WHERE p.customer_id=c.id ORDER BY sort,id LIMIT 1) AS phone,
              COALESCE(bb.credit,0) - COALESCE(rr.amount,0) AS debt,
              COALESCE(ii.qty,0) - COALESCE(ee.qty,0) AS bottles
            FROM customer c
            LEFT JOIN (SELECT customer_id, SUM(credit) AS credit FROM bill GROUP BY customer_id) bb
                   ON bb.customer_id=c.id
            LEFT JOIN (SELECT customer_id, SUM(amount) AS amount FROM repay GROUP BY customer_id) rr
                   ON rr.customer_id=c.id
            LEFT JOIN (SELECT b.customer_id AS cid, SUM(i.qty) AS qty
                         FROM bill_item i JOIN bill b ON b.id=i.bill_id
                        GROUP BY b.customer_id) ii ON ii.cid=c.id
            LEFT JOIN (SELECT customer_id, SUM(qty) AS qty FROM empty_return GROUP BY customer_id) ee
                   ON ee.customer_id=c.id
            WHERE ?='%%' OR c.name LIKE ? OR c.note LIKE ?
              OR EXISTS(SELECT 1 FROM customer_phone p WHERE p.customer_id=c.id AND p.phone LIKE ?)
              OR EXISTS(SELECT 1 FROM customer_addr a WHERE a.customer_id=c.id AND a.addr LIKE ?)
            ORDER BY CASE WHEN debt>0.001 THEN 0 WHEN bottles>0 THEN 1 ELSE 2 END,
                     debt DESC, bottles DESC, c.id DESC
        """.trimIndent()
        val out = mutableListOf<CustomerBrief>()
        r().rawQuery(sql, arrayOf(k, k, k, k, k)).use { c ->
            while (c.moveToNext()) {
                out += CustomerBrief(
                    c.lng("id"), c.str("name"), c.str("phone"),
                    c.dbl("debt"), c.int("bottles")
                )
            }
        }
        return out
    }

    /** 号码归一：只留数字，超过 11 位取后 11 位（去掉 +86、空格、横杠）。 */
    fun phoneKey(raw: String): String {
        val d = raw.filter { it.isDigit() }
        return if (d.length > 11) d.takeLast(11) else d
    }

    /** 按来电号码找客户，只比后 11 位，找不到返回 null。 */
    fun customerByPhone(raw: String): CustomerBrief? {
        val key = phoneKey(raw)
        if (key.length < 5) return null
        var cid = 0L
        r().rawQuery("SELECT customer_id,phone FROM customer_phone", null).use { c ->
            while (c.moveToNext()) {
                val p = phoneKey(c.getString(1))
                if (p.length >= 5 && (p.endsWith(key) || key.endsWith(p))) {
                    cid = c.getLong(0)
                    break
                }
            }
        }
        if (cid == 0L) return null
        val sql = """
            SELECT c.id,c.name,
              (SELECT phone FROM customer_phone p WHERE p.customer_id=c.id ORDER BY sort,id LIMIT 1) AS phone,
              (SELECT COALESCE(SUM(credit),0) FROM bill b WHERE b.customer_id=c.id)
                - (SELECT COALESCE(SUM(amount),0) FROM repay rp WHERE rp.customer_id=c.id) AS debt,
              (SELECT COALESCE(SUM(qty),0) FROM bill_item i JOIN bill b ON b.id=i.bill_id WHERE b.customer_id=c.id)
                - (SELECT COALESCE(SUM(qty),0) FROM empty_return e WHERE e.customer_id=c.id) AS bottles
            FROM customer c WHERE c.id=?
        """.trimIndent()
        r().rawQuery(sql, arrayOf(cid.toString())).use { c ->
            if (c.moveToFirst()) {
                return CustomerBrief(
                    c.lng("id"), c.str("name"), c.str("phone"), c.dbl("debt"), c.int("bottles")
                )
            }
        }
        return null
    }

    /** 只要客户户数时用它：别为了一个数字去跑整张带欠款汇总的客户列表 */
    fun customerCount(): Int = try {
        r().rawQuery("SELECT COUNT(*) FROM customer", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    } catch (e: Exception) {
        0
    }

    fun customer(id: Long): CustomerDetail? {
        var name = ""
        var note = ""
        r().rawQuery("SELECT name,note FROM customer WHERE id=?", arrayOf(id.toString())).use { c ->
            if (!c.moveToFirst()) return null
            name = c.str("name")
            note = c.str("note")
        }
        val phones = mutableListOf<PhoneItem>()
        r().rawQuery(
            "SELECT id,phone,label FROM customer_phone WHERE customer_id=? ORDER BY sort,id",
            arrayOf(id.toString())
        ).use { c ->
            while (c.moveToNext()) phones += PhoneItem(c.lng("id"), c.str("phone"), c.str("label"))
        }
        val addrs = mutableListOf<AddrItem>()
        r().rawQuery(
            "SELECT id,addr,label,lat,lng FROM customer_addr WHERE customer_id=? ORDER BY sort,id",
            arrayOf(id.toString())
        ).use { c ->
            while (c.moveToNext()) {
                addrs += AddrItem(
                    c.lng("id"), c.str("addr"), c.str("label"),
                    if (c.isNull(c.getColumnIndexOrThrow("lat"))) null else c.dbl("lat"),
                    if (c.isNull(c.getColumnIndexOrThrow("lng"))) null else c.dbl("lng")
                )
            }
        }
        val debt = r().rawQuery(
            """SELECT (SELECT COALESCE(SUM(credit),0) FROM bill WHERE customer_id=?)
                    - (SELECT COALESCE(SUM(amount),0) FROM repay WHERE customer_id=?) AS d""",
            arrayOf(id.toString(), id.toString())
        ).use { c -> if (c.moveToFirst()) c.dbl("d") else 0.0 }
        val bottles = r().rawQuery(
            """SELECT (SELECT COALESCE(SUM(qty),0) FROM bill_item i JOIN bill b ON b.id=i.bill_id WHERE b.customer_id=?)
                    - (SELECT COALESCE(SUM(qty),0) FROM empty_return WHERE customer_id=?) AS q""",
            arrayOf(id.toString(), id.toString())
        ).use { c -> if (c.moveToFirst()) c.int("q") else 0 }
        return CustomerDetail(id, name, note, phones, addrs, debt, bottles)
    }

    fun saveCustomer(
        id: Long?, name: String, note: String,
        phones: List<Pair<String, String>>, addrs: List<AddrInput>
    ): Long {
        val db = w()
        db.beginTransaction()
        try {
            val cid: Long
            if (id == null) {
                val cv = ContentValues().apply {
                    put("name", name)
                    put("note", note)
                    put("created_at", System.currentTimeMillis())
                }
                cid = db.insert("customer", null, cv)
            } else {
                cid = id
                val cv = ContentValues().apply {
                    put("name", name)
                    put("note", note)
                }
                db.update("customer", cv, "id=?", arrayOf(id.toString()))
                db.delete("customer_phone", "customer_id=?", arrayOf(id.toString()))
                db.delete("customer_addr", "customer_id=?", arrayOf(id.toString()))
            }
            phones.filter { it.first.isNotBlank() }.forEachIndexed { index, p ->
                val cv = ContentValues().apply {
                    put("customer_id", cid)
                    put("phone", p.first.trim())
                    put("label", p.second)
                    put("sort", index)
                }
                db.insert("customer_phone", null, cv)
            }
            addrs.filter { it.addr.isNotBlank() }.forEachIndexed { index, a ->
                val cv = ContentValues().apply {
                    put("customer_id", cid)
                    put("addr", a.addr.trim())
                    put("label", a.label)
                    put("sort", index)
                    if (a.lat != null && a.lng != null) {
                        put("lat", a.lat)
                        put("lng", a.lng)
                    }
                }
                db.insert("customer_addr", null, cv)
            }
            db.setTransactionSuccessful()
            return cid
        } finally {
            db.endTransaction()
        }
    }

    // ---------- 开单 ----------

    fun saveBill(
        customerId: Long,
        lines: List<BillLine>,
        cash: Double,
        wechat: Double,
        alipay: Double,
        returns: Map<Long, Int>,
        note: String
    ): Long {
        val total = lines.sumOf { it.amount }
        val paid = cash + wechat + alipay
        val credit = (total - paid).coerceAtLeast(0.0)
        val db = w()
        db.beginTransaction()
        try {
            val billCv = ContentValues().apply {
                put("customer_id", customerId)
                put("ts", System.currentTimeMillis())
                put("total", total)
                put("cash", cash)
                put("wechat", wechat)
                put("alipay", alipay)
                put("credit", credit)
                put("note", note)
            }
            val billId = db.insert("bill", null, billCv)
            lines.filter { it.qty > 0 }.forEach { line ->
                val cv = ContentValues().apply {
                    put("bill_id", billId)
                    put("type_id", line.typeId)
                    put("qty", line.qty)
                    put("unit_price", line.price)
                }
                db.insert("bill_item", null, cv)
            }
            returns.filter { it.value > 0 }.forEach { (typeId, qty) ->
                val cv = ContentValues().apply {
                    put("customer_id", customerId)
                    put("type_id", typeId)
                    put("qty", qty)
                    put("ts", System.currentTimeMillis())
                    put("bill_id", billId)
                }
                db.insert("empty_return", null, cv)
            }
            db.setTransactionSuccessful()
            return billId
        } finally {
            db.endTransaction()
        }
    }

    fun bill(id: Long): BillDetail? {
        val db = r()
        var head: BillDetail? = null
        db.rawQuery(
            "SELECT customer_id,ts,note,cash,wechat,alipay FROM bill WHERE id=?",
            arrayOf(id.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                head = BillDetail(
                    id, c.lng("customer_id"), c.lng("ts"), c.str("note"),
                    c.dbl("cash"), c.dbl("wechat"), c.dbl("alipay"),
                    emptyList(), emptyMap()
                )
            }
        }
        val h = head ?: return null
        val lines = mutableListOf<BillLine>()
        db.rawQuery(
            "SELECT type_id,qty,unit_price FROM bill_item WHERE bill_id=? ORDER BY id",
            arrayOf(id.toString())
        ).use { c ->
            while (c.moveToNext()) lines += BillLine(c.lng("type_id"), c.int("qty"), c.dbl("unit_price"))
        }
        val ret = mutableMapOf<Long, Int>()
        db.rawQuery(
            "SELECT type_id,SUM(qty) AS q FROM empty_return WHERE bill_id=? GROUP BY type_id",
            arrayOf(id.toString())
        ).use { c ->
            while (c.moveToNext()) ret[c.lng("type_id")] = c.int("q")
        }
        return h.copy(lines = lines, returns = ret)
    }

    fun updateBill(
        id: Long,
        lines: List<BillLine>,
        cash: Double,
        wechat: Double,
        alipay: Double,
        returns: Map<Long, Int>,
        note: String
    ) {
        val old = bill(id) ?: return
        val total = lines.sumOf { it.amount }
        val paid = cash + wechat + alipay
        val credit = (total - paid).coerceAtLeast(0.0)
        val db = w()
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("total", total)
                put("cash", cash)
                put("wechat", wechat)
                put("alipay", alipay)
                put("credit", credit)
                put("note", note)
            }
            db.update("bill", cv, "id=?", arrayOf(id.toString()))
            db.delete("bill_item", "bill_id=?", arrayOf(id.toString()))
            db.delete("empty_return", "bill_id=?", arrayOf(id.toString()))
            lines.filter { it.qty > 0 }.forEach { line ->
                val itemCv = ContentValues().apply {
                    put("bill_id", id)
                    put("type_id", line.typeId)
                    put("qty", line.qty)
                    put("unit_price", line.price)
                }
                db.insert("bill_item", null, itemCv)
            }
            returns.filter { it.value > 0 }.forEach { (typeId, qty) ->
                val retCv = ContentValues().apply {
                    put("customer_id", old.customerId)
                    put("type_id", typeId)
                    put("qty", qty)
                    put("ts", old.ts)
                    put("bill_id", id)
                }
                db.insert("empty_return", null, retCv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteBill(id: Long) {
        val db = w()
        db.beginTransaction()
        try {
            db.delete("bill_item", "bill_id=?", arrayOf(id.toString()))
            db.delete("empty_return", "bill_id=?", arrayOf(id.toString()))
            // 这一单收过的钱不删，只是不再挂在单上，变成冲总欠款
            db.update(
                "repay",
                ContentValues().apply { putNull("bill_id") },
                "bill_id=?", arrayOf(id.toString())
            )
            db.delete("bill", "id=?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** 删一条收款记录（记错了才用），删完欠款会自动回算 */
    fun deleteRepay(id: Long) {
        w().delete("repay", "id=?", arrayOf(id.toString()))
    }

    /**
     * 删客户：电话、地址、开单（含明细/回瓶）、收款、充气记录一并清掉。
     * 客户一删，跟他的账就全没了，界面上必须先确认。
     */
    fun deleteCustomer(customerId: Long) {
        val db = w()
        db.beginTransaction()
        try {
            val billIds = mutableListOf<String>()
            db.rawQuery("SELECT id FROM bill WHERE customer_id=?", arrayOf(customerId.toString())).use { c ->
                while (c.moveToNext()) billIds += c.getLong(0).toString()
            }
            billIds.forEach { bid ->
                db.delete("bill_item", "bill_id=?", arrayOf(bid))
                db.delete("empty_return", "bill_id=?", arrayOf(bid))
            }
            db.delete("bill", "customer_id=?", arrayOf(customerId.toString()))
            db.delete("empty_return", "customer_id=?", arrayOf(customerId.toString()))
            db.delete("repay", "customer_id=?", arrayOf(customerId.toString()))
            db.delete("customer_phone", "customer_id=?", arrayOf(customerId.toString()))
            db.delete("customer_addr", "customer_id=?", arrayOf(customerId.toString()))
            db.delete("customer", "id=?", arrayOf(customerId.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun bills(customerId: Long?, limit: Int = 30): List<BillRow> {
        val where = if (customerId == null) "" else "WHERE b.customer_id=$customerId"
        val sql = """
            SELECT b.id,b.customer_id,c.name,b.ts,b.total,
              b.cash+b.wechat+b.alipay AS paid,b.credit,b.note AS bnote,
              COALESCE((SELECT SUM(r.amount) FROM repay r WHERE r.bill_id=b.id),0) AS repaid,
              (SELECT GROUP_CONCAT(t.name||'×'||i.qty,' ')
                 FROM bill_item i JOIN bottle_type t ON t.id=i.type_id
                 WHERE i.bill_id=b.id) AS s,
              (SELECT COALESCE(SUM(qty),0) FROM bill_item WHERE bill_id=b.id) AS qty,
              (SELECT COALESCE(SUM(qty),0) FROM empty_return WHERE bill_id=b.id) AS ret
            FROM bill b JOIN customer c ON c.id=b.customer_id
            $where
            ORDER BY b.ts DESC LIMIT $limit
        """.trimIndent()
        val out = mutableListOf<BillRow>()
        r().rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                out += BillRow(
                    c.lng("id"), c.lng("customer_id"), c.str("name"), c.lng("ts"),
                    c.dbl("total"), c.dbl("paid"), c.dbl("credit"), c.str("s"),
                    c.dbl("repaid"), c.int("qty"), c.int("ret"), c.str("bnote")
                )
            }
        }

        // 客户页「收回空瓶」记的瓶没有挂单：按时间先补最早的单，
        // 这样「这一单还欠几只瓶」才和客户总欠瓶对得上。
        var res: List<BillRow> = out
        val freeQty = HashMap<Long, Int>()
        r().rawQuery(
            "SELECT customer_id,SUM(qty) FROM empty_return WHERE bill_id IS NULL GROUP BY customer_id",
            null
        ).use { c ->
            while (c.moveToNext()) freeQty[c.getLong(0)] = c.getInt(1)
        }
        if (freeQty.isNotEmpty()) {
            val addQ = HashMap<Int, Int>()
            out.withIndex().groupBy { it.value.customerId }.forEach { (cid, items) ->
                var left = freeQty[cid] ?: 0
                if (left <= 0) return@forEach
                items.sortedBy { it.value.ts }.forEach { e ->
                    if (left <= 0) return@forEach
                    val need = e.value.qty - e.value.retQty
                    if (need <= 0) return@forEach
                    val take = minOf(left, need)
                    addQ[e.index] = take
                    left -= take
                }
            }
            if (addQ.isNotEmpty()) {
                res = out.mapIndexed { i, b ->
                    val extra = addQ[i] ?: 0
                    if (extra == 0) b else b.copy(retQty = b.retQty + extra)
                }
            }
        }

        // 「冲总欠款」的收款没有挂单：按时间先冲最早的单，
        // 不然单据上一直写着"还欠"，客户总欠却已经冲掉了，两处对不上。
        val free = HashMap<Long, Double>()
        r().rawQuery(
            "SELECT customer_id,SUM(amount) FROM repay WHERE bill_id IS NULL GROUP BY customer_id",
            null
        ).use { c ->
            while (c.moveToNext()) free[c.getLong(0)] = c.getDouble(1)
        }
        if (free.isEmpty()) return res
        val add = HashMap<Int, Double>()
        res.withIndex().groupBy { it.value.customerId }.forEach { (cid, items) ->
            var left = free[cid] ?: 0.0
            if (left <= 0.001) return@forEach
            items.sortedBy { it.value.ts }.forEach { e ->
                if (left <= 0.001) return@forEach
                val b = e.value
                val need = (b.credit - b.repaid).coerceAtLeast(0.0)
                if (need <= 0.001) return@forEach
                val take = minOf(left, need)
                add[e.index] = take
                left -= take
            }
        }
        if (add.isEmpty()) return res
        return res.mapIndexed { i, b ->
            val extra = add[i] ?: 0.0
            if (extra <= 0.0) b else b.copy(repaid = b.repaid + extra)
        }
    }

    /** 最近一次开单，来电识别时一起提示 */
    fun lastBill(customerId: Long): BillRow? = bills(customerId, 1).firstOrNull()

    /** 一批单子按瓶种汇总，例如「大瓶 5 · 小瓶 2」，筛选后看总数用 */
    fun billQtyMix(ids: List<Long>): String {
        if (ids.isEmpty()) return ""
        val sql = """
            SELECT t.name,SUM(i.qty) AS q
            FROM bill_item i JOIN bottle_type t ON t.id=i.type_id
            WHERE i.bill_id IN (${ids.joinToString(",")})
            GROUP BY t.id ORDER BY t.sort,t.id
        """.trimIndent()
        val parts = mutableListOf<String>()
        r().rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                val q = c.getInt(1)
                if (q > 0) parts += "${c.getString(0)} $q"
            }
        }
        return parts.joinToString(" · ")
    }

    /** 还挂着账的单，用来在收款时挑一单销掉。 */    fun openBills(customerId: Long): List<BillRow> =
        bills(customerId, 200).filter { it.remain > 0.001 }

    fun repays(customerId: Long, limit: Int = 20): List<RepayRow> {
        val out = mutableListOf<RepayRow>()
        r().rawQuery(
            """SELECT r.id,r.ts,r.amount,r.note,r.bill_id,b.ts AS bill_ts,r.way
               FROM repay r LEFT JOIN bill b ON b.id=r.bill_id
               WHERE r.customer_id=? ORDER BY r.ts DESC LIMIT $limit""",
            arrayOf(customerId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += RepayRow(
                    c.lng("id"), c.lng("ts"), c.dbl("amount"), c.str("note"),
                    if (c.isNull(c.getColumnIndexOrThrow("bill_id"))) null else c.lng("bill_id"),
                    if (c.isNull(c.getColumnIndexOrThrow("bill_ts"))) null else c.lng("bill_ts"),
                    c.str("way")
                )
            }
        }
        return out
    }

    fun saveRepay(
        customerId: Long,
        amount: Double,
        note: String = "",
        billId: Long? = null,
        way: String = "现金"
    ) {
        val cv = ContentValues().apply {
            put("customer_id", customerId)
            put("amount", amount)
            put("ts", System.currentTimeMillis())
            put("note", note)
            put("way", way)
            if (billId != null) put("bill_id", billId)
        }
        w().insert("repay", null, cv)
    }

    // ---------- 退空瓶 ----------

    /** 这个客户退回来的空瓶记录，新的在前；带上是哪一单退的。 */
    fun emptyReturns(customerId: Long, limit: Int = 40): List<ReturnRow> {
        val out = mutableListOf<ReturnRow>()
        r().rawQuery(
            """SELECT e.id,e.ts,e.type_id,e.qty,e.bill_id,b.ts AS bill_ts,t.name AS tname
               FROM empty_return e
               LEFT JOIN bill b ON b.id=e.bill_id
               LEFT JOIN bottle_type t ON t.id=e.type_id
               WHERE e.customer_id=? ORDER BY e.ts DESC, e.id DESC LIMIT $limit""",
            arrayOf(customerId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += ReturnRow(
                    c.lng("id"), c.lng("ts"), c.lng("type_id"),
                    if (c.isNull(c.getColumnIndexOrThrow("tname"))) "已删瓶种" else c.str("tname"),
                    c.int("qty"),
                    if (c.isNull(c.getColumnIndexOrThrow("bill_id"))) null else c.lng("bill_id"),
                    if (c.isNull(c.getColumnIndexOrThrow("bill_ts"))) null else c.lng("bill_ts")
                )
            }
        }
        return out
    }

    /** 单独收空瓶（不挂在开单上），直接进店里空瓶，客户欠瓶跟着减。 */
    fun saveEmptyReturns(customerId: Long, items: List<Pair<Long, Int>>) {
        val lines = items.filter { it.second > 0 }
        if (lines.isEmpty()) return
        val db = w()
        db.beginTransaction()
        try {
            val ts = System.currentTimeMillis()
            lines.forEach { (typeId, qty) ->
                db.insert("empty_return", null, ContentValues().apply {
                    put("customer_id", customerId)
                    put("type_id", typeId)
                    put("qty", qty)
                    put("ts", ts)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteEmptyReturn(id: Long) {
        w().delete("empty_return", "id=?", arrayOf(id.toString()))
    }

    // ---------- 充气 ----------

    fun saveFill(
        station: String,
        items: List<Triple<BottleType, Int, Int>>,
        paid: Double,
        note: String
    ): Long {
        val amount = items.sumOf { (t, qtyIn, _) -> qtyIn * t.fillPrice }
        val credit = (amount - paid).coerceAtLeast(0.0)
        val db = w()
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("ts", System.currentTimeMillis())
                put("station", station)
                put("amount", amount)
                put("paid", paid)
                put("credit", credit)
                put("note", note)
            }
            val fillId = db.insert("fill", null, cv)
            items.filter { it.second > 0 || it.third > 0 }.forEach { (t, qtyIn, qtyOut) ->
                val icv = ContentValues().apply {
                    put("fill_id", fillId)
                    put("type_id", t.id)
                    put("qty_in", qtyIn)
                    put("qty_out", qtyOut)
                    put("unit_price", t.fillPrice)
                }
                db.insert("fill_item", null, icv)
            }
            db.setTransactionSuccessful()
            return fillId
        } finally {
            db.endTransaction()
        }
    }

    /** 充气记录：气站、金额、付了多少、带了什么瓶 */
    fun fills(limit: Int = 20): List<FillRow> {
        val out = mutableListOf<FillRow>()
        r().rawQuery(
            """SELECT f.id,f.ts,f.station,f.amount,f.paid,f.credit,f.note,
                 (SELECT GROUP_CONCAT(t.name||' 充'||i.qty_in||' 带'||i.qty_out,'，')
                    FROM fill_item i JOIN bottle_type t ON t.id=i.type_id
                    WHERE i.fill_id=f.id) AS items
               FROM fill f ORDER BY f.ts DESC LIMIT $limit""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += FillRow(
                    c.lng("id"), c.lng("ts"), c.str("station"), c.dbl("amount"),
                    c.dbl("paid"), c.dbl("credit"), c.str("note"),
                    c.str("items")
                )
            }
        }
        return out
    }

    /** 删一条充气记录，连带它的明细一起删，库存会跟着回退 */
    fun deleteFill(id: Long) {
        val db = w()
        db.beginTransaction()
        try {
            db.delete("fill_item", "fill_id=?", arrayOf(id.toString()))
            db.delete("fill", "id=?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------- 记账单：每天手里现金 + 开销 ----------

    private fun dayStartOf(ts: Long): Long = Calendar.getInstance().apply {
        timeInMillis = ts
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun todayStart(): Long = dayStartOf(System.currentTimeMillis())

    /** 某天的日结，没记过就是 null */
    fun cashDay(day: Long): CashDay? {
        r().rawQuery(
            "SELECT day,amount,cash,wechat,alipay,note,ts FROM cash_day WHERE day=?",
            arrayOf(day.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                return CashDay(
                    c.getLong(0), c.getDouble(1), c.getDouble(2), c.getDouble(3),
                    c.getDouble(4), c.getString(5), c.getLong(6)
                )
            }
        }
        return null
    }

    /** 记 / 改某天算完账后手里的钱：现金 / 微信 / 支付宝分开填 */
    fun saveCashDay(
        day: Long,
        cash: Double,
        wechat: Double,
        alipay: Double,
        note: String = ""
    ) {
        val total = cash + wechat + alipay
        w().insertWithOnConflict(
            "cash_day", null,
            ContentValues().apply {
                put("day", day)
                put("amount", total)
                put("cash", cash)
                put("wechat", wechat)
                put("alipay", alipay)
                put("note", note)
                put("ts", System.currentTimeMillis())
            },
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun deleteCashDay(day: Long) {
        w().delete("cash_day", "day=?", arrayOf(day.toString()))
    }

    /** 最近这些天的日结，新的在前 */
    fun cashDays(limit: Int = 200): List<CashDay> {
        val out = mutableListOf<CashDay>()
        r().rawQuery(
            "SELECT day,amount,cash,wechat,alipay,note,ts FROM cash_day ORDER BY day DESC LIMIT $limit",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += CashDay(
                    c.getLong(0), c.getDouble(1), c.getDouble(2), c.getDouble(3),
                    c.getDouble(4), c.getString(5), c.getLong(6)
                )
            }
        }
        return out
    }

    /** 记一笔开销；day 允许补录到过去某天，时间点仍按当前钟点放在那天 */
    fun saveCashOut(amount: Double, note: String, day: Long = todayStart()) {
        val nowMs = System.currentTimeMillis()
        val ts = day + (nowMs - dayStartOf(nowMs)).coerceIn(0L, 86399999L)
        w().insert("cash_out", null, ContentValues().apply {
            put("ts", ts)
            put("day", day)
            put("amount", amount)
            put("note", note)
        })
    }

    fun cashOuts(limit: Int = 300): List<CashOut> {
        val out = mutableListOf<CashOut>()
        r().rawQuery(
            "SELECT id,ts,day,amount,note FROM cash_out ORDER BY ts DESC, id DESC LIMIT $limit", null
        ).use { c ->
            while (c.moveToNext()) {
                out += CashOut(c.getLong(0), c.getLong(1), c.getLong(2), c.getDouble(3), c.getString(4))
            }
        }
        return out
    }

    fun deleteCashOut(id: Long) {
        w().delete("cash_out", "id=?", arrayOf(id.toString()))
    }

    /** 从某天起的开销合计（传本月 1 号就是本月开销） */
    fun cashOutSum(from: Long, to: Long = Long.MAX_VALUE): Double {
        var sum = 0.0
        r().rawQuery(
            "SELECT COALESCE(SUM(amount),0) FROM cash_out WHERE ts>=? AND ts<?",
            arrayOf(from.toString(), to.toString())
        ).use { c -> if (c.moveToFirst()) sum = c.getDouble(0) }
        return sum
    }

    // ---------- 日报 ----------

    /**
     * 一段时间的经营数据。默认从今天 0 点算到现在（首页用）；
     * 传 0 到 Long.MAX_VALUE 就是全部时间（报表概览用）。
     */
    fun report(
        from: Long = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis,
        to: Long = Long.MAX_VALUE
    ): DayReport {
        val range = arrayOf(from.toString(), to.toString())

        var count = 0
        var saleTotal = 0.0
        var cash = 0.0
        var wechat = 0.0
        var alipay = 0.0
        var newCredit = 0.0
        r().rawQuery(
            "SELECT COUNT(*),SUM(total),SUM(cash),SUM(wechat),SUM(alipay),SUM(credit) FROM bill" +
                " WHERE ts>=? AND ts<?",
            range
        ).use { c ->
            if (c.moveToFirst()) {
                count = c.getInt(0)
                saleTotal = c.getDouble(1)
                cash = c.getDouble(2)
                wechat = c.getDouble(3)
                alipay = c.getDouble(4)
                newCredit = c.getDouble(5)
            }
        }
        var soldQty = 0
        r().rawQuery(
            "SELECT COALESCE(SUM(i.qty),0) FROM bill_item i JOIN bill b ON b.id=i.bill_id" +
                " WHERE b.ts>=? AND b.ts<?",
            range
        ).use { c -> if (c.moveToFirst()) soldQty = c.getInt(0) }

        // 卖出去的分瓶种数量，例如「大瓶 15 · 小瓶 4」
        val soldMixParts = mutableListOf<String>()
        r().rawQuery(
            """SELECT COALESCE(t.name,'已删瓶种') AS n,SUM(i.qty) AS q
               FROM bill_item i JOIN bill b ON b.id=i.bill_id
               LEFT JOIN bottle_type t ON t.id=i.type_id
               WHERE b.ts>=? AND b.ts<?
               GROUP BY i.type_id ORDER BY q DESC""",
            range
        ).use { c ->
            while (c.moveToNext()) soldMixParts += "${c.getString(0)} ${c.getInt(1)}"
        }

        // 这段时间收回的旧账，也按收款方式算进实收里
        var repayCash = 0.0
        var repayWechat = 0.0
        var repayAlipay = 0.0
        r().rawQuery(
            "SELECT COALESCE(way,''),COALESCE(SUM(amount),0) FROM repay" +
                " WHERE ts>=? AND ts<? GROUP BY 1",
            range
        ).use { c ->
            while (c.moveToNext()) {
                val way = c.getString(0)
                val amt = c.getDouble(1)
                when {
                    way.contains("微信") -> repayWechat += amt
                    way.contains("支付宝") -> repayAlipay += amt
                    else -> repayCash += amt
                }
            }
        }

        var fillAmount = 0.0
        var fillPaid = 0.0
        var fillCredit = 0.0
        r().rawQuery(
            "SELECT COALESCE(SUM(amount),0),COALESCE(SUM(paid),0),COALESCE(SUM(credit),0) FROM fill" +
                " WHERE ts>=? AND ts<?",
            range
        ).use { c ->
            if (c.moveToFirst()) {
                fillAmount = c.getDouble(0)
                fillPaid = c.getDouble(1)
                fillCredit = c.getDouble(2)
            }
        }
        var fillIn = 0
        var fillOut = 0
        r().rawQuery(
            """SELECT COALESCE(SUM(i.qty_in),0),COALESCE(SUM(i.qty_out),0)
               FROM fill_item i JOIN fill f ON f.id=i.fill_id
               WHERE f.ts>=? AND f.ts<?""",
            range
        ).use { c -> if (c.moveToFirst()) { fillIn = c.getInt(0); fillOut = c.getInt(1) } }

        var debtTotal = 0.0
        var debtCount = 0
        r().rawQuery(
            """SELECT COALESCE(SUM(d),0),COUNT(*) FROM (
                 SELECT (SELECT COALESCE(SUM(credit),0) FROM bill WHERE customer_id=c.id)
                      - (SELECT COALESCE(SUM(amount),0) FROM repay WHERE customer_id=c.id) AS d
                 FROM customer c) WHERE d>0.001""", null
        ).use { c ->
            if (c.moveToFirst()) {
                debtTotal = c.getDouble(0)
                debtCount = c.getInt(1)
            }
        }

        val st = stock()
        return DayReport(
            billCount = count,
            saleTotal = saleTotal,
            soldQty = soldQty,
            cash = cash,
            wechat = wechat,
            alipay = alipay,
            newCredit = newCredit,
            repayCash = repayCash,
            repayWechat = repayWechat,
            repayAlipay = repayAlipay,
            fillAmount = fillAmount,
            fillPaid = fillPaid,
            fillCredit = fillCredit,
            fullLeft = st.sumOf { it.full },
            emptyLeft = st.sumOf { it.empty },
            atCustomer = st.sumOf { it.atCustomer },
            debtTotal = debtTotal,
            debtCount = debtCount,
            soldMix = soldMixParts.joinToString(" · "),
            fillInQty = fillIn,
            fillOutQty = fillOut
        )
    }

    /** 最近 N 天（含今天）的每日卖气 / 现收 / 赊账 / 收回欠款，给趋势图用 */
    fun trend(days: Int = 7): List<TrendPoint> {
        val base = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val out = ArrayList<TrendPoint>(days)
        for (i in days - 1 downTo 0) {
            val c = base.clone() as Calendar
            c.add(Calendar.DAY_OF_MONTH, -i)
            val s = c.timeInMillis
            val e = s + 24L * 3600 * 1000
            var total = 0.0
            var paid = 0.0
            var credit = 0.0
            r().rawQuery(
                "SELECT COALESCE(SUM(total),0),COALESCE(SUM(cash+wechat+alipay),0),COALESCE(SUM(credit),0)" +
                    " FROM bill WHERE ts>=? AND ts<?",
                arrayOf(s.toString(), e.toString())
            ).use { cu ->
                if (cu.moveToFirst()) {
                    total = cu.getDouble(0)
                    paid = cu.getDouble(1)
                    credit = cu.getDouble(2)
                }
            }
            var repay = 0.0
            r().rawQuery(
                "SELECT COALESCE(SUM(amount),0) FROM repay WHERE ts>=? AND ts<?",
                arrayOf(s.toString(), e.toString())
            ).use { cu -> if (cu.moveToFirst()) repay = cu.getDouble(0) }

            // 当天卖了几个瓶、分别是什么瓶种
            var qty = 0
            val mixParts = mutableListOf<String>()
            r().rawQuery(
                """SELECT COALESCE(t.name,'已删瓶种') AS n,SUM(i.qty) AS q
                   FROM bill_item i JOIN bill b ON b.id=i.bill_id
                   LEFT JOIN bottle_type t ON t.id=i.type_id
                   WHERE b.ts>=? AND b.ts<?
                   GROUP BY i.type_id ORDER BY q DESC""",
                arrayOf(s.toString(), e.toString())
            ).use { cu ->
                while (cu.moveToNext()) {
                    val n = cu.getInt(1)
                    qty += n
                    mixParts += "${cu.getString(0)} $n"
                }
            }
            out += TrendPoint(s, total, paid, credit, repay, qty, mixParts.joinToString(" · "))
        }
        return out
    }

    /**
     * 客户用气排行：按开单次数排，次数一样看金额。
     * days <= 0 表示全部时间，只统计这段时间内开过单的客户。
     */
    fun rank(days: Int, limit: Int = 80): List<CustRank> {
        val base = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val since = if (days <= 0) 0L else base - (days - 1).toLong() * 86400000L
        val sql = """
            SELECT c.id,c.name,COUNT(b.id) AS n,COALESCE(SUM(b.total),0) AS amt,
                   MIN(b.ts) AS f,MAX(b.ts) AS l,
              (SELECT COALESCE(SUM(i.qty),0) FROM bill_item i JOIN bill bb ON bb.id=i.bill_id
                 WHERE bb.customer_id=c.id AND bb.ts>=?) AS q,
              (SELECT COALESCE(SUM(credit),0) FROM bill b2 WHERE b2.customer_id=c.id)
                - (SELECT COALESCE(SUM(amount),0) FROM repay rp WHERE rp.customer_id=c.id) AS debt
            FROM bill b JOIN customer c ON c.id=b.customer_id
            WHERE b.ts>=?
            GROUP BY c.id
            ORDER BY n DESC, amt DESC
            LIMIT $limit
        """.trimIndent()
        val out = mutableListOf<CustRank>()
        r().rawQuery(sql, arrayOf(since.toString(), since.toString())).use { c ->
            while (c.moveToNext()) {
                out += CustRank(
                    c.lng("id"), c.str("name"), c.int("n"), c.int("q"),
                    c.dbl("amt"), c.lng("f"), c.lng("l"),
                    c.dbl("debt").coerceAtLeast(0.0)
                )
            }
        }
        return out
    }

    /** 某个客户从开户到现在的总消费 / 总用气 / 来气频率 */
    fun custStats(customerId: Long): CustStats {
        var bills = 0
        var amount = 0.0
        var paid = 0.0
        var first = 0L
        var last = 0L
        val sql = """
            SELECT COUNT(id),COALESCE(SUM(total),0),COALESCE(SUM(cash+wechat+alipay),0),
                   COALESCE(MIN(ts),0),COALESCE(MAX(ts),0)
            FROM bill WHERE customer_id=?
        """.trimIndent()
        r().rawQuery(sql, arrayOf(customerId.toString())).use { c ->
            if (c.moveToFirst()) {
                bills = c.getInt(0)
                amount = c.getDouble(1)
                paid = c.getDouble(2)
                first = c.getLong(3)
                last = c.getLong(4)
            }
        }
        var qty = 0
        r().rawQuery(
            """SELECT COALESCE(SUM(i.qty),0) FROM bill_item i JOIN bill b ON b.id=i.bill_id
               WHERE b.customer_id=?""",
            arrayOf(customerId.toString())
        ).use { c -> if (c.moveToFirst()) qty = c.getInt(0) }
        var repaid = 0.0
        r().rawQuery(
            "SELECT COALESCE(SUM(amount),0) FROM repay WHERE customer_id=?",
            arrayOf(customerId.toString())
        ).use { c -> if (c.moveToFirst()) repaid = c.getDouble(0) }
        // 客户欠瓶 = 卖出 - 收回
        var returned = 0
        r().rawQuery(
            "SELECT COALESCE(SUM(qty),0) FROM empty_return WHERE customer_id=?",
            arrayOf(customerId.toString())
        ).use { c -> if (c.moveToFirst()) returned = c.getInt(0) }
        return CustStats(bills, qty, amount, paid, repaid, first, last, qty - returned)
    }

    /** 这家客户累计用气多少只，按瓶种拆开算 */
    fun customerQtyByType(customerId: Long): Map<Long, Int> {
        val out = mutableMapOf<Long, Int>()
        r().rawQuery(
            """SELECT i.type_id,COALESCE(SUM(i.qty),0) FROM bill_item i
                 JOIN bill b ON b.id=i.bill_id
               WHERE b.customer_id=? GROUP BY i.type_id""",
            arrayOf(customerId.toString())
        ).use { c -> while (c.moveToNext()) out[c.getLong(0)] = c.getInt(1) }
        return out
    }

    /** 客户手上还没退的空瓶，按瓶种拆 */
    fun customerBottles(customerId: Long): Map<Long, Int> {
        val out = mutableMapOf<Long, Int>()
        r().rawQuery(
            """SELECT t.id,
                 (SELECT COALESCE(SUM(qty),0) FROM bill_item i JOIN bill b ON b.id=i.bill_id
                    WHERE b.customer_id=? AND i.type_id=t.id)
               - (SELECT COALESCE(SUM(qty),0) FROM empty_return
                    WHERE customer_id=? AND type_id=t.id) AS q
               FROM bottle_type t WHERE t.active=1 ORDER BY t.sort,t.id""",
            arrayOf(customerId.toString(), customerId.toString())
        ).use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = c.getInt(1)
        }
        return out
    }
}
