package cn.zhangheng.shuqi.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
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

    // ---------- 查询结果缓存 ----------
    //
    // 客户列表、库存、报表这几个数都是「把全表聚合一遍」，数据一多单次要几十毫秒。
    // 页面切来切去、保存后回工作台，同一份聚合会被反复重算，手机上就能看出卡。
    // 这里按「写库代数」缓存：只要没人写过库，第二次以后直接返回上次的结果。
    // 任何一条写路径（含导入、恢复快照）走完都要让代数 +1，否则会读到旧数。

    private var cacheGen = 0
    private val cache = HashMap<String, Pair<Int, Any>>()

    /** 写库之后调；重复调只是多失效一次，不会出错 */
    fun invalidate() {
        synchronized(cache) {
            cacheGen++
            cache.clear()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> memo(key: String, loader: () -> T): T = synchronized(cache) {
        val hit = cache[key]
        if (hit != null && hit.first == cacheGen) return hit.second as T
        val v = loader()
        // 正常只有十几种 key，加个上限纯属防呆
        if (cache.size > 64) cache.clear()
        cache[key] = cacheGen to v
        v
    }

    private fun Cursor.str(c: String) = getString(getColumnIndexOrThrow(c)) ?: ""
    private fun Cursor.dbl(c: String) = getDouble(getColumnIndexOrThrow(c))
    private fun Cursor.lng(c: String) = getLong(getColumnIndexOrThrow(c))
    private fun Cursor.int(c: String) = getInt(getColumnIndexOrThrow(c))

    // ---------- 瓶种 ----------

    fun types(includeInactive: Boolean = false): List<BottleType> =
        memo("types|$includeInactive") {
            val sql = "SELECT id,name,weight,sell_price,fill_price,active,deposit_price,out_price" +
                " FROM bottle_type" +
                (if (includeInactive) "" else " WHERE active=1") + " ORDER BY sort,id"
            val out = mutableListOf<BottleType>()
            r().rawQuery(sql, null).use { c ->
                while (c.moveToNext()) {
                    out += BottleType(
                        c.lng("id"), c.str("name"), c.dbl("weight"),
                        c.dbl("sell_price"), c.dbl("fill_price"), c.int("active") == 1,
                        c.dbl("deposit_price"), c.dbl("out_price")
                    )
                }
            }
            out
        }

    fun saveType(
        id: Long?, name: String, weight: Double,
        sellPrice: Double, fillPrice: Double, active: Boolean = true,
        depositPrice: Double = 0.0, outPrice: Double = 0.0
    ): Long {
        val cv = ContentValues().apply {
            put("name", name)
            put("weight", weight)
            put("sell_price", sellPrice)
            put("fill_price", fillPrice)
            put("active", if (active) 1 else 0)
            put("deposit_price", depositPrice)
            put("out_price", outPrice)
        }
        val out = if (id == null) {
            cv.put("sort", types(true).size)
            w().insert("bottle_type", null, cv)
        } else {
            w().update("bottle_type", cv, "id=?", arrayOf(id.toString()))
            id
        }
        invalidate()
        return out
    }

    fun setActive(typeId: Long, active: Boolean) {
        val cv = ContentValues().apply { put("active", if (active) 1 else 0) }
        w().update("bottle_type", cv, "id=?", arrayOf(typeId.toString()))
        invalidate()
    }

    /** 某天记了几张预售单、收了多少钱：首页在「今日卖气」旁边补一句，免得看着像漏记 */
    fun prepaidOn(anyTs: Long): Pair<Int, Double> {
        val start = dayStartOf(anyTs)
        var cnt = 0
        var sum = 0.0
        r().rawQuery(
            "SELECT COUNT(*),COALESCE(SUM(total),0) FROM bill" +
                " WHERE ts>=? AND ts<? AND delivered=0",
            arrayOf(start.toString(), (start + 86400000L).toString())
        ).use { c -> if (c.moveToFirst()) { cnt = c.getInt(0); sum = c.getDouble(1) } }
        return cnt to sum
    }

    // ---------- 库存 ----------
    fun stock(): List<StockLine> = memo("stock") {
        // 押/卖断的瓶已经并进 bill_item.qty，这里不能再扣一次；它们只影响「客户欠瓶」
        val sql = """
            SELECT t.id,t.name,t.weight,t.sell_price,t.fill_price,t.deposit_price,t.out_price,
              COALESCE(o.full_qty,0)+COALESCE(fi.q,0)-COALESCE(bi.q,0)+COALESCE(ad.f,0) AS full_qty,
              COALESCE(o.empty_qty,0)+COALESCE(er.q,0)-COALESCE(fo.q,0)+COALESCE(ad.e,0) AS empty_qty,
              COALESCE(bi.q,0)-COALESCE(bb.q,0)-COALESCE(er.q,0) AS at_cust
            FROM bottle_type t
            LEFT JOIN opening o ON o.type_id=t.id
            LEFT JOIN (SELECT type_id,SUM(qty_in) q FROM fill_item GROUP BY type_id) fi ON fi.type_id=t.id
            LEFT JOIN (SELECT type_id,SUM(qty_out) q FROM fill_item GROUP BY type_id) fo ON fo.type_id=t.id
            LEFT JOIN (SELECT i.type_id,SUM(i.qty) q FROM bill_item i
                         JOIN bill b ON b.id=i.bill_id WHERE b.delivered=1
                         GROUP BY i.type_id) bi ON bi.type_id=t.id
            LEFT JOIN (SELECT type_id,SUM(qty) q FROM empty_return GROUP BY type_id) er ON er.type_id=t.id
            LEFT JOIN (SELECT type_id,SUM(full_delta) f,SUM(empty_delta) e FROM stock_adj GROUP BY type_id) ad
                   ON ad.type_id=t.id
            LEFT JOIN (SELECT bb.type_id,SUM(bb.qty) q FROM bill_bottle bb
                         JOIN bill b ON b.id=bb.bill_id WHERE b.delivered=1
                         GROUP BY bb.type_id) bb ON bb.type_id=t.id
            WHERE t.active=1 ORDER BY t.sort,t.id
        """.trimIndent()
        val out = mutableListOf<StockLine>()
        r().rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                val t = BottleType(
                    c.lng("id"), c.str("name"), c.dbl("weight"),
                    c.dbl("sell_price"), c.dbl("fill_price"), true,
                    c.dbl("deposit_price"), c.dbl("out_price")
                )
                out += StockLine(t, c.int("full_qty"), c.int("empty_qty"), c.int("at_cust"))
            }
        }
        out
    }

    /**
     * 库存数据最早的那一天：开单、充气、退空瓶、新增报废里最早的一条。
     * 一条记录都没有就返回今天。每日结存从这里开始列，不再只倒退 14 天。
     */
    fun firstStockDay(): Long = memo("firstDay") {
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
        cal.timeInMillis
    }

    /**
     * 每天收工时的满瓶 / 空瓶 / 客户欠瓶。
     * 现在的数是准的，往前用当天的进销（开单、充气、退瓶、新增报废）倒推，
     * 所以历史不用另存一份表，改了单子也会跟着对。
     *
     * @param days 传 0（默认）就一直倒推到 [firstStockDay] 那天；传正数只看最近这么些天。
     */
    fun dailyStock(days: Int = 0): List<StockDay> = memo("daily|$days") {
        val cur = stock()
        var full = cur.sumOf { it.full }
        var empty = cur.sumOf { it.empty }
        var at = cur.sumOf { it.atCustomer }

        // 每天的进销直接读 daily_stat：写单时已经按天算好，
        // 不用每进一次库存页就把 bill_item / fill_item / empty_return / stock_adj 全扫一遍
        val delta = HashMap<Long, IntArray>()
        r().rawQuery(
            """SELECT day,
                     COALESCE(adj_full,0)+COALESCE(fill_in,0)-COALESCE(sold_qty,0) AS f,
                     COALESCE(adj_empty,0)+COALESCE(er_qty,0)-COALESCE(fill_out,0) AS e,
                     COALESCE(sold_qty,0)-COALESCE(loose_qty,0)-COALESCE(er_qty,0) AS a
               FROM daily_stat""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                delta[c.getLong(0)] = intArrayOf(c.getInt(1), c.getInt(2), c.getInt(3))
            }
        }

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
            val d = delta[day]
            if (d != null) {
                full -= d[0]
                empty -= d[1]
                at -= d[2]
            }
            i++
        }
        out
    }

    /**
     * 每种瓶每天的结存。跟 [dailyStock] 用的是同一批天、同一个倒推口径，
     * 只是把进销按瓶种拆开再倒推一遍，所以每种瓶加起来必然等于总量那一行。
     *
     * 报表「库存」页要显示「5kg 满 12、15kg 满 17」时用这个。
     * 4 条聚合 SQL 一次扫完并按天分好桶，结果进缓存，来回切标签不会重算。
     */
    fun dailyStockByType(): List<TypeStockDays> = memo("dailyType") {
        val days = dailyStock().map { it.dayStart }
        val cur = stock()
        // typeId -> (天零点 -> [满 delta, 空 delta, 欠瓶 delta])
        val delta = HashMap<Long, HashMap<Long, IntArray>>()

        fun add(typeId: Long, day: Long, df: Int, de: Int, da: Int) {
            if (df == 0 && de == 0 && da == 0) return
            val m = delta.getOrPut(typeId) { HashMap() }
            val acc = m[day]
            if (acc == null) m[day] = intArrayOf(df, de, da) else {
                acc[0] += df; acc[1] += de; acc[2] += da
            }
        }

        // 天口径跟 dayStartOf 完全一致（本地时区零点）。SQL 已按 ts 排序，
        // 相邻行基本都在同一天，所以只有跨天时才动一次 Calendar —— 5 万单也就一千来次
        val cal = Calendar.getInstance()
        var lastTs = -1L
        var lastDay = 0L

        fun dayOf(ts: Long): Long {
            if (lastTs >= 0 && ts >= lastDay && ts < lastDay + DAY_MS) return lastDay
            cal.timeInMillis = ts
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            lastTs = ts
            lastDay = cal.timeInMillis
            return lastDay
        }

        // 卖出：满瓶少了、欠瓶多了（预售单的气还没出库，不计；日期按送气那天算）
        r().rawQuery(
            """SELECT bi.type_id, COALESCE(b.delivered_at,b.ts), SUM(bi.qty)
               FROM bill_item bi JOIN bill b ON b.id=bi.bill_id
               WHERE b.delivered=1
               GROUP BY 2, bi.type_id ORDER BY 2, bi.type_id""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val qty = c.getInt(2)
                if (qty == 0) continue
                val day = dayOf(c.getLong(1))
                add(c.getLong(0), day, -qty, 0, qty)
            }
        }
        // 押/卖断的那几只：满瓶已经算在上面那笔卖气里了，这里只把欠瓶减回去
        r().rawQuery(
            """SELECT bb.type_id, COALESCE(b.delivered_at,b.ts), SUM(bb.qty)
               FROM bill_bottle bb JOIN bill b ON b.id=bb.bill_id
               WHERE b.delivered=1
               GROUP BY 2, bb.type_id ORDER BY 2, bb.type_id""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val qty = c.getInt(2)
                if (qty == 0) continue
                add(c.getLong(0), dayOf(c.getLong(1)), 0, 0, -qty)
            }
        }
        // 充气：灌满的进库、空瓶拉去气站
        r().rawQuery(
            """SELECT fi.type_id, f.ts, SUM(fi.qty_in), SUM(fi.qty_out)
               FROM fill_item fi JOIN fill f ON f.id=fi.fill_id
               GROUP BY f.ts, fi.type_id ORDER BY f.ts, fi.type_id""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val i = c.getInt(2)
                val o = c.getInt(3)
                if (i == 0 && o == 0) continue
                add(c.getLong(0), dayOf(c.getLong(1)), i, -o, 0)
            }
        }
        // 退空瓶：空瓶回到店里，客户欠瓶减掉
        r().rawQuery(
            """SELECT type_id, ts, SUM(qty) FROM empty_return
               GROUP BY ts, type_id ORDER BY ts, type_id""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val qty = c.getInt(2)
                if (qty == 0) continue
                add(c.getLong(0), dayOf(c.getLong(1)), 0, qty, -qty)
            }
        }
        // 新增 / 报废
        r().rawQuery(
            """SELECT type_id, ts, SUM(full_delta), SUM(empty_delta) FROM stock_adj
               GROUP BY ts, type_id ORDER BY ts, type_id""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val f = c.getInt(2)
                val e = c.getInt(3)
                if (f == 0 && e == 0) continue
                add(c.getLong(0), dayOf(c.getLong(1)), f, e, 0)
            }
        }

        val out = ArrayList<TypeStockDays>(cur.size)
        cur.forEach { s ->
            var full = s.full
            var empty = s.empty
            var at = s.atCustomer
            val td = delta[s.type.id]
            val byDay = HashMap<Long, StockDay>(days.size * 2)
            days.forEach { day ->
                byDay[day] = StockDay(day, full, empty, at)
                // 再往前一天 = 今天这组数减掉今天发生的进出（跟 dailyStock 一模一样）
                val d = td?.get(day)
                if (d != null) {
                    full -= d[0]; empty -= d[1]; at -= d[2]
                }
            }
            out += TypeStockDays(s.type, byDay)
        }
        out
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
        invalidate()
    }

    /**
     * 库存调整。
     * @param kind 买瓶 / 退瓶 / 押瓶 / 卖瓶 / 报废 / 新增（老记录）
     * @param amount 这一笔的钱，正数。买瓶退瓶是花出去，押瓶卖瓶是收进来，方向看 kind
     */
    fun stockAdjust(
        typeId: Long,
        fullDelta: Int,
        emptyDelta: Int,
        kind: String,
        note: String = "",
        amount: Double = 0.0
    ) {
        val db = w()
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            db.insert("stock_adj", null, ContentValues().apply {
                put("ts", now)
                put("type_id", typeId)
                put("full_delta", fullDelta)
                put("empty_delta", emptyDelta)
                put("kind", kind)
                put("note", note)
                put("amount", amount)
            })
            rebuildDay(db, now)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            invalidate()
        }
    }

    fun stockAdjusts(limit: Int = 20): List<StockAdj> {
        val out = mutableListOf<StockAdj>()
        // 手记的调整（买瓶 / 退瓶 / 报废）在 stock_adj 里；
        // 开单时押出去、卖断的瓶不落那张表（库存已经由 bill_bottle 扣过了），
        // 但「库存变动」里也得看得见，否则老板会觉得这几只凭空少了。
        // 这里并成一份：账单来的那条带上客户名当备注，id 取负，免得和 stock_adj 的 id 撞。
        r().rawQuery(
            """SELECT a.id,a.ts,t.name,a.full_delta,a.empty_delta,a.kind,a.note,a.amount,0 AS bill_id
               FROM stock_adj a JOIN bottle_type t ON t.id=a.type_id
               UNION ALL
               SELECT -bb.id,b.ts,t.name,-bb.qty,0,bb.kind,COALESCE(c.name,''),0.0,bb.bill_id
               FROM bill_bottle bb
                 JOIN bill b ON b.id=bb.bill_id
                 JOIN bottle_type t ON t.id=bb.type_id
                 LEFT JOIN customer c ON c.id=b.customer_id
               ORDER BY 2 DESC, 1 DESC LIMIT $limit""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += StockAdj(
                    c.lng("id"), c.lng("ts"), c.str("name"),
                    c.int("full_delta"), c.int("empty_delta"), c.str("kind"), c.str("note"),
                    c.dbl("amount"), c.lng("bill_id")
                )
            }
        }
        return out
    }

    /**
     * 一段时间里的瓶进出汇总：买瓶 / 退瓶 加库存，押瓶 / 卖瓶 减库存。
     * 只查 stock_adj（有 idx_adj_ts，一天通常几条），不进 daily_stat：
     * 金额是按 kind 区分方向的，塞进每日汇总还得再加四列，不值当。
     */
    fun bottleFlow(from: Long, to: Long): BottleFlow = memo("flow|$from|$to") {
        // 先按瓶种收着，最后再合出总数：大瓶在前，跟库存页顺序一致
        val byType = LinkedHashMap<String, BottleFlowType>()
        fun slot(name: String) = byType.getOrPut(name) { BottleFlowType(typeName = name) }

        r().rawQuery(
            """SELECT t.name,a.kind,SUM(a.full_delta),SUM(a.empty_delta),SUM(a.amount)
               FROM stock_adj a JOIN bottle_type t ON t.id=a.type_id
               WHERE a.ts>=? AND a.ts<? GROUP BY t.name,a.kind
               ORDER BY MIN(t.sort),MIN(t.id)""",
            arrayOf(from.toString(), to.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val f = slot(c.getString(0))
                val kind = c.getString(1)
                // 一条记录只会动满瓶或空瓶其中一类，两类相加就是这条的数量（加库存为正、减库存为负）
                val delta = c.getInt(2) + c.getInt(3)
                val amt = c.getDouble(4)
                when (kind) {
                    "买瓶" -> byType[f.typeName] = f.copy(buyQty = f.buyQty + delta, buyAmount = f.buyAmount + amt)
                    "退瓶" -> byType[f.typeName] = f.copy(backQty = f.backQty + delta, backAmount = f.backAmount + amt)
                    "押瓶" -> byType[f.typeName] = f.copy(depositQty = f.depositQty - delta, depositAmount = f.depositAmount + amt)
                    "卖瓶" -> byType[f.typeName] = f.copy(sellQty = f.sellQty - delta, sellAmount = f.sellAmount + amt)
                }
            }
        }
        // 开单时押出去 / 卖断的瓶也算瓶进出，钱记在那一单的额外收费里，这里只数数量
        r().rawQuery(
            """SELECT t.name,bb.kind,SUM(bb.qty) FROM bill_bottle bb
                 JOIN bill b ON b.id=bb.bill_id
                 JOIN bottle_type t ON t.id=bb.type_id
               WHERE b.ts>=? AND b.ts<? GROUP BY t.name,bb.kind""",
            arrayOf(from.toString(), to.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val f = slot(c.getString(0))
                val n = c.getInt(2)
                when (c.getString(1)) {
                    BillBottle.DEPOSIT -> byType[f.typeName] = f.copy(depositQty = f.depositQty + n)
                    BillBottle.SOLD -> byType[f.typeName] = f.copy(sellQty = f.sellQty + n)
                }
            }
        }
        val list = byType.values.toList()
        BottleFlow(
            buyQty = list.sumOf { it.buyQty },
            buyAmount = list.sumOf { it.buyAmount },
            backQty = list.sumOf { it.backQty },
            backAmount = list.sumOf { it.backAmount },
            depositQty = list.sumOf { it.depositQty },
            depositAmount = list.sumOf { it.depositAmount },
            sellQty = list.sumOf { it.sellQty },
            sellAmount = list.sumOf { it.sellAmount },
            byType = list
        )
    }

    /**
     * 改一条手记的库存变动（金额填错了、数量记错了都走这儿）。
     * 只改 stock_adj 里实打实的那条；开单押瓶 / 卖瓶拼出来的负 id 行不在表里，改不了。
     */
    fun updateStockAdj(
        id: Long,
        typeId: Long,
        fullDelta: Int,
        emptyDelta: Int,
        kind: String,
        note: String = "",
        amount: Double = 0.0
    ) {
        if (id <= 0L) return
        val db = w()
        db.beginTransaction()
        try {
            var ts = 0L
            db.rawQuery("SELECT ts FROM stock_adj WHERE id=?", arrayOf(id.toString())).use { c ->
                if (c.moveToFirst()) ts = c.getLong(0)
            }
            db.update(
                "stock_adj",
                ContentValues().apply {
                    put("type_id", typeId)
                    put("full_delta", fullDelta)
                    put("empty_delta", emptyDelta)
                    put("kind", kind)
                    put("note", note)
                    put("amount", amount)
                },
                "id=?", arrayOf(id.toString())
            )
            if (ts > 0L) rebuildDay(db, ts)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            invalidate()
        }
    }

    fun deleteStockAdj(id: Long) {
        // 负 id 是开单押瓶 / 卖瓶拼出来的展示行，本身不在 stock_adj 里；
        // 要撤得回那张单上改，不能从这儿删。
        if (id <= 0L) return
        val db = w()
        db.beginTransaction()
        try {
            var ts = 0L
            db.rawQuery("SELECT ts FROM stock_adj WHERE id=?", arrayOf(id.toString())).use { c ->
                if (c.moveToFirst()) ts = c.getLong(0)
            }
            db.delete("stock_adj", "id=?", arrayOf(id.toString()))
            if (ts > 0L) rebuildDay(db, ts)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            invalidate()
        }
    }

    // ---------- 客户 ----------

    fun customers(keyword: String): List<CustomerBrief> = memo("cust|${keyword.trim()}") {
        val k = "%${keyword.trim()}%"
        // 欠款、欠瓶直接读 cust_balance（一个客户一行，写单时已经算好）；
        // 万一某客户那行还没建出来，退回逐户算一次，保证数不会错。
        // 电话还是标量子查询：SQLite 3.22（Android 10）没有窗口函数，取不到「第一条」
        val sql = """
            SELECT c.id AS id, c.name AS name,
              (SELECT phone FROM customer_phone p WHERE p.customer_id=c.id ORDER BY sort,id LIMIT 1) AS phone,
              COALESCE(cb.debt,
                (SELECT COALESCE(SUM(credit),0) FROM bill WHERE customer_id=c.id)
                  - (SELECT COALESCE(SUM(amount),0) FROM repay WHERE customer_id=c.id)) AS debt,
              COALESCE(cb.bottles,
                (SELECT COALESCE(SUM(qty),0) FROM bill_item i JOIN bill b ON b.id=i.bill_id
                   WHERE b.customer_id=c.id AND b.delivered=1)
                  - (SELECT COALESCE(SUM(bb.qty),0) FROM bill_bottle bb JOIN bill b4 ON b4.id=bb.bill_id
                       WHERE b4.customer_id=c.id AND b4.delivered=1)
                  - (SELECT COALESCE(SUM(qty),0) FROM empty_return WHERE customer_id=c.id)) AS bottles,
              COALESCE((SELECT MAX(ts) FROM bill b3 WHERE b3.customer_id=c.id),0) AS last_at,
              c.note AS note,
              COALESCE((SELECT COUNT(*) FROM bill b5 WHERE b5.customer_id=c.id AND b5.delivered=0),0) AS pending_cnt,
              COALESCE((SELECT SUM(total) FROM bill b6 WHERE b6.customer_id=c.id AND b6.delivered=0),0) AS pending_amt
            FROM customer c
            LEFT JOIN cust_balance cb ON cb.customer_id=c.id
            WHERE ?='%%' OR c.name LIKE ? OR c.note LIKE ?
              OR EXISTS(SELECT 1 FROM customer_phone p WHERE p.customer_id=c.id AND p.phone LIKE ?)
              OR EXISTS(SELECT 1 FROM customer_addr a WHERE a.customer_id=c.id AND a.addr LIKE ?)
            ORDER BY CASE WHEN debt>0.001 THEN 0 WHEN pending_cnt>0 THEN 1 WHEN bottles>0 THEN 2 ELSE 3 END,
                     debt DESC, pending_cnt DESC, bottles DESC, c.id DESC
        """.trimIndent()
        val out = mutableListOf<CustomerBrief>()
        r().rawQuery(sql, arrayOf(k, k, k, k, k)).use { c ->
            while (c.moveToNext()) {
                out += CustomerBrief(
                    c.lng("id"), c.str("name"), c.str("phone"),
                    c.dbl("debt"), c.int("bottles"), c.lng("last_at"), c.str("note"),
                    c.int("pending_cnt"), c.dbl("pending_amt")
                )
            }
        }
        out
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
                - (SELECT COALESCE(SUM(bb.qty),0) FROM bill_bottle bb JOIN bill b5 ON b5.id=bb.bill_id
                     WHERE b5.customer_id=c.id)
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

    // ---- 来电记录 ----
    // 来电识别每响一次铃就落一条：认出客户就带客户 id 和当时的欠款/欠瓶，
    // 认不出的也留个号码，回头能查「那天几点谁打过电话」。

    /** 落一条来电记录。号码按 phoneKey 归一，和客户电话一个口径，方便按号码搜。 */
    fun logCall(
        number: String,
        customerId: Long?,
        name: String,
        debt: Double,
        bottles: Int,
        ts: Long = System.currentTimeMillis()
    ) {
        try {
            w().execSQL(
                "INSERT INTO call_log(ts,number,customer_id,name,debt,bottles) VALUES(?,?,?,?,?,?)",
                arrayOf<Any?>(
                    ts, phoneKey(number), customerId?.takeIf { it > 0L }, name, debt, bottles
                )
            )
        } catch (e: Exception) {
        }
    }

    /**
     * 来电记录列表，新的在前。
     * kind：0 全部、1 只有认出客户的、2 只有陌生号码；keyword 比号码或客户名。
     * from/to 是来电时间的半开区间 [from, to)，传默认值就不按时间筛。
     * 客户名取现在的名字（left join），客户被删掉了才用当时记下的快照名。
     */
    fun callLogs(
        keyword: String = "",
        kind: Int = 0,
        limit: Int = 300,
        from: Long = 0L,
        to: Long = Long.MAX_VALUE
    ): List<CallLogRow> {
        val k = "%${keyword.trim()}%"
        // 筛选条件直接拼白名单，别把 kind 当参数传：selectionArgs 都是文本，
        // '0'=0 在 SQLite 里不成立（文本永远大于数字），会一行都查不出来
        val kwWhere = if (keyword.trim().isEmpty()) ""
        else " AND (l.number LIKE ? OR COALESCE(NULLIF(c.name,''), l.name) LIKE ?)"
        val kindWhere = when (kind) {
            1 -> " AND (l.customer_id IS NOT NULL OR l.name<>'')"
            2 -> " AND l.customer_id IS NULL AND l.name=''"
            else -> ""
        }
        // 时间范围是 Long，拼字面量没有注入风险，也避开文本参数和数值列比较的坑
        val tsWhere = if (from <= 0L && to == Long.MAX_VALUE) ""
        else " AND l.ts >= $from AND l.ts < $to"
        val args = mutableListOf<String>()
        if (kwWhere.isNotEmpty()) {
            args += k
            args += k
        }
        args += limit.toString()
        val out = mutableListOf<CallLogRow>()
        r().rawQuery(
            """
            SELECT l.id AS id, l.ts AS ts, l.number AS number, l.customer_id AS cid,
                   COALESCE(NULLIF(c.name,''), l.name) AS nm, l.debt AS debt, l.bottles AS bottles
            FROM call_log l
            LEFT JOIN customer c ON c.id = l.customer_id
            WHERE 1=1$tsWhere$kwWhere$kindWhere
            ORDER BY l.ts DESC, l.id DESC
            LIMIT ?
            """.trimIndent(),
            args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) {
                out += CallLogRow(
                    id = c.lng("id"),
                    ts = c.lng("ts"),
                    number = c.str("number"),
                    customerId = if (c.isNull(c.getColumnIndexOrThrow("cid"))) null else c.lng("cid"),
                    name = c.str("nm"),
                    debt = c.dbl("debt"),
                    bottles = c.int("bottles")
                )
            }
        }
        return out
    }

    /**
     * 记录条数统计：范围内总共 / 范围内认出客户的 / 今天（全局，不跟范围走），
     * 页头、筛选条和首页卡片用。
     */
    fun callLogStat(from: Long = 0L, to: Long = Long.MAX_VALUE): CallLogStat = try {
        val range = if (from <= 0L && to == Long.MAX_VALUE) ""
        else " WHERE ts >= $from AND ts < $to"
        var total = 0
        var known = 0
        r().rawQuery(
            """SELECT COUNT(*) AS total,
                      SUM(CASE WHEN customer_id IS NOT NULL OR name<>'' THEN 1 ELSE 0 END) AS known
               FROM call_log$range""",
            null
        ).use { c ->
            if (c.moveToFirst()) {
                total = c.getInt(0)
                known = c.getInt(1)
            }
        }
        var today = 0
        r().rawQuery(
            "SELECT COUNT(*) FROM call_log WHERE ts>=?",
            arrayOf(todayStart().toString())
        ).use { c ->
            if (c.moveToFirst()) today = c.getInt(0)
        }
        CallLogStat(total, known, today)
    } catch (e: Exception) {
        CallLogStat(0, 0, 0)
    }

    /** 清空来电记录（调用方负责二次确认） */
    fun clearCallLogs() {
        w().execSQL("DELETE FROM call_log")
    }

    /**
     * 从陌生号码建好客户之后，把那条记录认领给这个客户，
     * 记录页里就不再是「陌生号码」，也点得进客户页了。
     */
    fun attachCallLogOwner(logId: Long, customerId: Long) {
        if (logId <= 0L || customerId <= 0L) return
        val name = try {
            customer(customerId)?.name.orEmpty()
        } catch (e: Exception) {
            ""
        }
        try {
            w().execSQL(
                "UPDATE call_log SET customer_id=?, name=? WHERE id=?",
                arrayOf<Any?>(customerId, name, logId)
            )
        } catch (e: Exception) {
        }
    }

    /**
     * 按名字找同名客户，新增之前用来防重复。
     * 只比「去掉两边空格后完全相同」：客户名多是店名或人名，
     * 用模糊匹配会把「张三」和「张三烧烤」混成一家，反而更难用。
     * excludeId 是编辑时把自己排除掉。
     */
    fun customerByName(name: String, excludeId: Long? = null): CustomerBrief? {
        val n = name.trim()
        if (n.isEmpty()) return null
        val sql = ("""
            SELECT c.id,c.name,
              (SELECT phone FROM customer_phone p WHERE p.customer_id=c.id ORDER BY sort,id LIMIT 1) AS phone,
              (SELECT COALESCE(SUM(credit),0) FROM bill b WHERE b.customer_id=c.id)
                - (SELECT COALESCE(SUM(amount),0) FROM repay rp WHERE rp.customer_id=c.id) AS debt,
              (SELECT COALESCE(SUM(qty),0) FROM bill_item i JOIN bill b2 ON b2.id=i.bill_id
                 WHERE b2.customer_id=c.id AND b2.delivered=1)
                - (SELECT COALESCE(SUM(bb.qty),0) FROM bill_bottle bb JOIN bill b3 ON b3.id=bb.bill_id
                     WHERE b3.customer_id=c.id AND b3.delivered=1)
                - (SELECT COALESCE(SUM(qty),0) FROM empty_return e WHERE e.customer_id=c.id) AS bottles
            FROM customer c
            WHERE TRIM(c.name) = ? COLLATE NOCASE
        """.trimIndent() + if (excludeId != null) " AND c.id<>?" else "") +
            " ORDER BY c.id LIMIT 1"
        val args = if (excludeId != null) arrayOf(n, excludeId.toString()) else arrayOf(n)
        return try {
            r().rawQuery(sql, args).use { c ->
                if (c.moveToFirst()) {
                    CustomerBrief(
                        c.lng("id"), c.str("name"), c.str("phone"), c.dbl("debt"), c.int("bottles")
                    )
                } else null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** 只要客户户数时用它：别为了一个数字去跑整张带欠款汇总的客户列表 */
    fun customerCount(): Int = memo("custCount") {
        try {
            r().rawQuery("SELECT COUNT(*) FROM customer", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        } catch (e: Exception) {
            0
        }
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
            """SELECT (SELECT COALESCE(SUM(qty),0) FROM bill_item i JOIN bill b ON b.id=i.bill_id
                         WHERE b.customer_id=? AND b.delivered=1)
                    - (SELECT COALESCE(SUM(bb.qty),0) FROM bill_bottle bb JOIN bill b6 ON b6.id=bb.bill_id
                         WHERE b6.customer_id=? AND b6.delivered=1)
                    - (SELECT COALESCE(SUM(qty),0) FROM empty_return WHERE customer_id=?) AS q""",
            arrayOf(id.toString(), id.toString(), id.toString())
        ).use { c -> if (c.moveToFirst()) c.int("q") else 0 }
        var pendCnt = 0
        var pendAmt = 0.0
        r().rawQuery(
            "SELECT COUNT(*),COALESCE(SUM(total),0) FROM bill WHERE customer_id=? AND delivered=0",
            arrayOf(id.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                pendCnt = c.getInt(0)
                pendAmt = c.getDouble(1)
            }
        }
        return CustomerDetail(id, name, note, phones, addrs, debt, bottles, pendCnt, pendAmt)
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
            rebuildCustomer(db, cid)
            db.setTransactionSuccessful()
            return cid
        } finally {
            db.endTransaction()
            invalidate()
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
        note: String,
        extras: List<BillExtra> = emptyList(),
        bottles: List<BillBottle> = emptyList(),
        delivered: Boolean = true
    ): Long {
        // 额外收费（装管阀这类）也计入这一单的总额，挂账、收款都按总额算；
        // 押瓶 / 卖瓶的钱按瓶种价跟着单子一起收，也算进总额
        val total = lines.sumOf { it.amount } + extras.sumOf { it.amount } +
            bottles.sumOf { it.amount }
        val paid = cash + wechat + alipay
        val credit = (total - paid).coerceAtLeast(0.0)
        val db = w()
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            val billCv = ContentValues().apply {
                put("customer_id", customerId)
                put("ts", now)
                put("total", total)
                put("cash", cash)
                put("wechat", wechat)
                put("alipay", alipay)
                put("credit", credit)
                put("note", note)
                // 预售单：钱先收、气没送，库存和欠瓶先不动；当场送气的就记送气时间=开单时间
                put("delivered", if (delivered) 1 else 0)
                if (delivered) put("delivered_at", now) else putNull("delivered_at")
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
            insertExtras(db, billId, extras)
            returns.filter { it.value > 0 }.forEach { (typeId, qty) ->
                val cv = ContentValues().apply {
                    put("customer_id", customerId)
                    put("type_id", typeId)
                    put("qty", qty)
                    put("ts", now)
                    put("bill_id", billId)
                }
                db.insert("empty_return", null, cv)
            }
            insertBottles(db, billId, bottles)
            // 这一单落在今天，顺带把这天和这个客户的汇总重算掉
            rebuildDay(db, now)
            rebuildCustomer(db, customerId)
            db.setTransactionSuccessful()
            return billId
        } finally {
            db.endTransaction()
            invalidate()
        }
    }

    /**
     * 这个客户各瓶种上次成交的单价，开单页拿它当默认气价，老客户续单不用每次改价。
     * 只认这个客户自己的历史：他没买过的瓶种不进结果，界面就落回瓶种自己设的默认售价。
     */
    fun lastPrices(customerId: Long): Map<Long, Double> {
        val out = HashMap<Long, Double>()
        if (customerId <= 0L) return out
        // 每个瓶种取「这个客户最近一单」里的价格，各瓶种单独算
        try {
            r().rawQuery(
                """SELECT i.type_id, i.unit_price
                   FROM bill_item i
                   WHERE i.unit_price > 0 AND i.bill_id = (
                      SELECT b2.id FROM bill_item i2 JOIN bill b2 ON b2.id = i2.bill_id
                      WHERE i2.type_id = i.type_id AND i2.unit_price > 0
                        AND b2.customer_id = ?
                      ORDER BY b2.ts DESC, b2.id DESC LIMIT 1
                   )""",
                arrayOf(customerId.toString())
            ).use { c ->
                while (c.moveToNext()) out[c.lng("type_id")] = c.dbl("unit_price")
            }
        } catch (e: Exception) {
        }
        return out
    }

    fun bill(id: Long): BillDetail? {
        val db = r()
        var head: BillDetail? = null
        db.rawQuery(
            "SELECT customer_id,ts,note,cash,wechat,alipay,delivered,delivered_at FROM bill WHERE id=?",
            arrayOf(id.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                head = BillDetail(
                    id, c.lng("customer_id"), c.lng("ts"), c.str("note"),
                    c.dbl("cash"), c.dbl("wechat"), c.dbl("alipay"),
                    emptyList(), emptyMap(),
                    delivered = c.int("delivered") != 0,
                    deliveredAt = if (c.isNull(c.getColumnIndexOrThrow("delivered_at"))) 0L
                    else c.lng("delivered_at")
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
        val extras = mutableListOf<BillExtra>()
        db.rawQuery(
            "SELECT name,amount FROM bill_extra WHERE bill_id=? ORDER BY sort,id",
            arrayOf(id.toString())
        ).use { c ->
            while (c.moveToNext()) extras += BillExtra(c.str("name"), c.dbl("amount"))
        }
        val bottles = mutableListOf<BillBottle>()
        db.rawQuery(
            "SELECT type_id,kind,qty,unit_price FROM bill_bottle WHERE bill_id=? ORDER BY id",
            arrayOf(id.toString())
        ).use { c ->
            while (c.moveToNext()) {
                bottles += BillBottle(c.lng("type_id"), c.str("kind"), c.int("qty"), c.dbl("unit_price"))
            }
        }
        return h.copy(lines = lines, returns = ret, extras = extras, bottles = bottles)
    }

    /** 把一单的额外收费写进去；改单时先整批删再整批写 */
    private fun insertExtras(db: SQLiteDatabase, billId: Long, extras: List<BillExtra>) {
        extras.filter { it.amount > 0 }.forEachIndexed { i, e ->
            db.insert("bill_extra", null, ContentValues().apply {
                put("bill_id", billId)
                put("name", e.name)
                put("amount", e.amount)
                put("sort", i)
            })
        }
    }

    /** 一单里押出去 / 卖断的瓶，数量只记正数 */
    private fun insertBottles(db: SQLiteDatabase, billId: Long, bottles: List<BillBottle>) {
        bottles.filter { it.qty > 0 }.forEach { b ->
            db.insert("bill_bottle", null, ContentValues().apply {
                put("bill_id", billId)
                put("type_id", b.typeId)
                put("kind", b.kind)
                put("qty", b.qty)
                // 押瓶价 / 卖瓶价按开单当时的价存死，以后改瓶种价也不动这张单
                put("unit_price", b.unitPrice)
            })
        }
    }

    fun updateBill(
        id: Long,
        lines: List<BillLine>,
        cash: Double,
        wechat: Double,
        alipay: Double,
        returns: Map<Long, Int>,
        note: String,
        extras: List<BillExtra> = emptyList(),
        bottles: List<BillBottle> = emptyList(),
        delivered: Boolean? = null
    ) {
        val old = bill(id) ?: return
        val total = lines.sumOf { it.amount } + extras.sumOf { it.amount } +
            bottles.sumOf { it.amount }
        val paid = cash + wechat + alipay
        val credit = (total - paid).coerceAtLeast(0.0)
        val db = w()
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            // 送气时间：本来就是已送气的单保留原来的；预售单这次确认送气了，就记成「现在」
            val oldAt = old.deliveredAt
            var newAt = oldAt
            val cv = ContentValues().apply {
                put("total", total)
                put("cash", cash)
                put("wechat", wechat)
                put("alipay", alipay)
                put("credit", credit)
                put("note", note)
                // 改单时顺手确认「已送气」也走这里：从预售转成正常单，库存才开始扣
                if (delivered != null) {
                    put("delivered", if (delivered) 1 else 0)
                    if (delivered) {
                        newAt = if (oldAt > 0) oldAt else now
                        put("delivered_at", newAt)
                    } else {
                        newAt = 0L
                        putNull("delivered_at")
                    }
                }
            }
            db.update("bill", cv, "id=?", arrayOf(id.toString()))
            db.delete("bill_item", "bill_id=?", arrayOf(id.toString()))
            db.delete("empty_return", "bill_id=?", arrayOf(id.toString()))
            db.delete("bill_extra", "bill_id=?", arrayOf(id.toString()))
            db.delete("bill_bottle", "bill_id=?", arrayOf(id.toString()))
            insertExtras(db, id, extras)
            insertBottles(db, id, bottles)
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
                    // 收瓶发生在送气那一刻：预售单补送气时，空瓶算在送气那天
                    put("ts", if (newAt > 0) newAt else old.ts)
                    put("bill_id", id)
                }
                db.insert("empty_return", null, retCv)
            }
            // 收款日、旧送气日、新送气日都要重算：预售转正常等于把货从「没算」挪到某一天
            rebuildDay(db, old.ts)
            if (oldAt > 0) rebuildDay(db, oldAt)
            if (newAt > 0) rebuildDay(db, newAt)
            rebuildCustomer(db, old.customerId)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            invalidate()
        }
    }

    fun deleteBill(id: Long) {
        val db = w()
        db.beginTransaction()
        try {
            // 删之前把客户和日期记下来，删完才知道该重算哪一行汇总
            var cid = 0L
            var ts = 0L
            var at = 0L
            db.rawQuery("SELECT customer_id,ts,delivered_at FROM bill WHERE id=?", arrayOf(id.toString())).use { c ->
                if (c.moveToFirst()) {
                    cid = c.getLong(0)
                    ts = c.getLong(1)
                    at = if (c.isNull(2)) 0L else c.getLong(2)
                }
            }
            db.delete("bill_item", "bill_id=?", arrayOf(id.toString()))
            db.delete("empty_return", "bill_id=?", arrayOf(id.toString()))
            db.delete("bill_extra", "bill_id=?", arrayOf(id.toString()))
            db.delete("bill_bottle", "bill_id=?", arrayOf(id.toString()))
            // 这一单收过的钱不删，只是不再挂在单上，变成冲总欠款
            db.update(
                "repay",
                ContentValues().apply { putNull("bill_id") },
                "bill_id=?", arrayOf(id.toString())
            )
            db.delete("bill", "id=?", arrayOf(id.toString()))
            if (cid > 0L) {
                rebuildDay(db, ts)
                if (at > 0L) rebuildDay(db, at)
                rebuildCustomer(db, cid)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            invalidate()
        }
    }

    /** 删一条收款记录（记错了才用），删完欠款会自动回算 */
    fun deleteRepay(id: Long) {
        val db = w()
        db.beginTransaction()
        try {
            var cid = 0L
            var ts = 0L
            db.rawQuery("SELECT customer_id,ts FROM repay WHERE id=?", arrayOf(id.toString())).use { c ->
                if (c.moveToFirst()) {
                    cid = c.getLong(0)
                    ts = c.getLong(1)
                }
            }
            db.delete("repay", "id=?", arrayOf(id.toString()))
            if (cid > 0L) {
                rebuildDay(db, ts)
                rebuildCustomer(db, cid)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            invalidate()
        }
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
                db.delete("bill_extra", "bill_id=?", arrayOf(bid))
            }
            db.delete("bill", "customer_id=?", arrayOf(customerId.toString()))
            db.delete("empty_return", "customer_id=?", arrayOf(customerId.toString()))
            db.delete("repay", "customer_id=?", arrayOf(customerId.toString()))
            db.delete("customer_phone", "customer_id=?", arrayOf(customerId.toString()))
            db.delete("customer_addr", "customer_id=?", arrayOf(customerId.toString()))
            db.delete("customer", "id=?", arrayOf(customerId.toString()))
            // 这个人的单子散在很多天，逐天重算不如整份重建（几千条也就几十毫秒）
            rebuildStatsOn(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            invalidate()
        }
    }

    /**
     * 开单列表。默认按收款日（[BillRow.ts]）筛；
     * [byDelivery] = true 时改按送气日筛（预售单隔天送气时，「那天卖了什么」要按送气日看），
     * 并且只取已经送气的单——没出库的气不属于任何一天的卖气。
     */
    fun bills(
        customerId: Long?,
        limit: Int = 30,
        from: Long = 0L,
        to: Long = Long.MAX_VALUE,
        byDelivery: Boolean = false
    ): List<BillRow> {
        val timeCol = if (byDelivery) "COALESCE(b.delivered_at,b.ts)" else "b.ts"
        val conds = mutableListOf<String>()
        if (customerId != null) conds += "b.customer_id=$customerId"
        if (byDelivery) conds += "b.delivered=1"
        if (from > 0L) conds += "$timeCol>=$from"
        if (to != Long.MAX_VALUE) conds += "$timeCol<$to"
        val where = if (conds.isEmpty()) "" else "WHERE " + conds.joinToString(" AND ")
        val sql = """
            SELECT b.id,b.customer_id,c.name,b.ts,b.total,
              b.cash+b.wechat+b.alipay AS paid,b.credit,b.note AS bnote,
              COALESCE((SELECT SUM(r.amount) FROM repay r WHERE r.bill_id=b.id),0) AS repaid,
              COALESCE((SELECT MAX(r.ts) FROM repay r WHERE r.bill_id=b.id),0) AS rts,
              (SELECT GROUP_CONCAT(t.name||'×'||i.qty,' ')
                 FROM bill_item i JOIN bottle_type t ON t.id=i.type_id
                 WHERE i.bill_id=b.id) AS s,
              (SELECT COALESCE(SUM(qty),0) FROM bill_item WHERE bill_id=b.id) AS qty,
              (SELECT COALESCE(SUM(qty),0) FROM empty_return WHERE bill_id=b.id) AS ret,
              (SELECT COALESCE(SUM(qty),0) FROM bill_bottle WHERE bill_id=b.id) AS loose,
              COALESCE((SELECT SUM(x.amount) FROM bill_extra x WHERE x.bill_id=b.id),0) AS examt,
              COALESCE((SELECT GROUP_CONCAT(x.name,'、')
                 FROM bill_extra x WHERE x.bill_id=b.id),'') AS exs,
              COALESCE((SELECT GROUP_CONCAT(bb.kind||' '||t2.name||' '||bb.qty||' 只',' ')
                 FROM bill_bottle bb JOIN bottle_type t2 ON t2.id=bb.type_id
                 WHERE bb.bill_id=b.id),'') AS bbs,
              b.delivered,b.delivered_at
            FROM bill b JOIN customer c ON c.id=b.customer_id
            $where
            ORDER BY $timeCol DESC LIMIT $limit
        """.trimIndent()
        val out = mutableListOf<BillRow>()
        r().rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                out += BillRow(
                    c.lng("id"), c.lng("customer_id"), c.str("name"), c.lng("ts"),
                    c.dbl("total"), c.dbl("paid"), c.dbl("credit"), c.str("s"),
                    c.dbl("repaid"), c.int("qty"), c.int("ret"), c.str("bnote"),
                    c.dbl("examt"), c.str("bbs"), c.int("loose"), c.str("exs"),
                    c.lng("rts"), c.int("delivered") != 0,
                    if (c.isNull(c.getColumnIndexOrThrow("delivered_at"))) 0L else c.lng("delivered_at")
                )
            }
        }

        // 客户页「收回空瓶」记的瓶没有挂单：按时间先补最早的单，
        // 这样「这一单还欠几只瓶」才和客户总欠瓶对得上。
        // 范围必须是「这个客户到查询上界为止的所有单」，不能只看当前这一段，
        // 否则昨天还的空瓶会把今天新开的单补成「瓶已还清」。
        var res: List<BillRow> = out
        val freeQty = HashMap<Long, Int>()
        r().rawQuery(
            "SELECT customer_id,SUM(qty) FROM empty_return WHERE bill_id IS NULL GROUP BY customer_id",
            null
        ).use { c ->
            while (c.moveToNext()) freeQty[c.getLong(0)] = c.getInt(1)
        }
        if (freeQty.isNotEmpty()) {
            val addQ = HashMap<Long, Int>()
            val qtySql = """
                SELECT b.id,b.customer_id,
                  (SELECT COALESCE(SUM(qty),0) FROM bill_item i WHERE i.bill_id=b.id)
                    - (SELECT COALESCE(SUM(qty),0) FROM bill_bottle bb WHERE bb.bill_id=b.id)
                    - (SELECT COALESCE(SUM(qty),0) FROM empty_return e WHERE e.bill_id=b.id) AS need
                FROM bill b
                WHERE b.delivered=1${if (to != Long.MAX_VALUE) " AND b.ts<$to" else ""}
                ORDER BY b.ts
            """.trimIndent()
            r().rawQuery(qtySql, null).use { c ->
                while (c.moveToNext()) {
                    val cid = c.getLong(1)
                    val left = freeQty[cid] ?: 0
                    if (left <= 0) continue
                    val need = c.getInt(2)
                    if (need <= 0) continue
                    val take = minOf(left, need)
                    addQ[c.getLong(0)] = take
                    freeQty[cid] = left - take
                }
            }
            if (addQ.isNotEmpty()) {
                res = out.map { b ->
                    val extra = addQ[b.id] ?: 0
                    if (extra == 0) b else b.copy(retQty = b.retQty + extra)
                }
            }
        }

        // 「冲总欠款」的收款没有挂单：按时间先冲最早的单，
        // 不然单据上一直写着"还欠"，客户总欠却已经冲掉了，两处对不上。
        // 同样要把范围放到「这个客户到查询上界为止的所有单」：
        // 只看当前这一段的话，客户还昨天旧账的钱会把今天新开的挂账单冲成「已结清」。
        // 收款也逐笔留着（时间 + 余额），这样能说清这单是哪天收清的，而不只是一个金额。
        val free = HashMap<Long, MutableList<DoubleArray>>()
        r().rawQuery(
            "SELECT customer_id,ts,amount FROM repay WHERE bill_id IS NULL ORDER BY ts",
            null
        ).use { c ->
            while (c.moveToNext()) {
                free.getOrPut(c.getLong(0)) { mutableListOf() }
                    .add(doubleArrayOf(c.getDouble(1), c.getDouble(2)))
            }
        }
        if (free.isEmpty()) return res
        val addById = HashMap<Long, Double>()
        val atById = HashMap<Long, Long>()
        val moneySql = """
            SELECT b.id,b.customer_id,b.credit,b.ts,
              COALESCE((SELECT SUM(r.amount) FROM repay r WHERE r.bill_id=b.id),0) AS repaid,
              COALESCE((SELECT MAX(r.ts) FROM repay r WHERE r.bill_id=b.id),0) AS rts
            FROM bill b
            ${if (to != Long.MAX_VALUE) "WHERE b.ts<$to" else ""}
            ORDER BY b.ts
        """.trimIndent()
        r().rawQuery(moneySql, null).use { c ->
            while (c.moveToNext()) {
                val cid = c.getLong(1)
                val queue = free[cid] ?: continue
                var need = (c.getDouble(2) - c.getDouble(4)).coerceAtLeast(0.0)
                if (need <= 0.001) continue
                var taken = 0.0
                var lastTs = 0L
                for (e in queue) {
                    if (need <= 0.001) break
                    if (e[1] <= 0.001) continue
                    val take = minOf(e[1], need)
                    e[1] = e[1] - take
                    need -= take
                    taken += take
                    lastTs = e[0].toLong()
                }
                if (taken > 0.001) {
                    val bid = c.getLong(0)
                    addById[bid] = taken
                    atById[bid] = lastTs
                }
            }
        }
        if (addById.isEmpty()) return res
        return res.map { b ->
            val extra = addById[b.id] ?: 0.0
            if (extra <= 0.0) b else b.copy(
                repaid = b.repaid + extra,
                // 这单一共收清的日期：冲总欠款的那几笔和直接挂在这单上的收款，取最晚的
                repaidAt = maxOf(b.repaidAt, atById[b.id] ?: 0L)
            )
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

    /** 某段时间内的收款流水（收回欠款那些笔），首页「实收」点开看来源用 */
    fun repaysBetween(from: Long, to: Long, limit: Int = 300): List<RepayFlow> {
        val out = mutableListOf<RepayFlow>()
        r().rawQuery(
            """SELECT r.customer_id,COALESCE(c.name,'（已删客户）') AS name,r.amount,
                      COALESCE(r.way,'') AS way,r.ts,COALESCE(r.bill_id,0) AS bill_id
               FROM repay r LEFT JOIN customer c ON c.id=r.customer_id
               WHERE r.ts>=? AND r.ts<? ORDER BY r.ts DESC LIMIT $limit""",
            arrayOf(from.toString(), to.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += RepayFlow(
                    c.lng("customer_id"), c.str("name"), c.dbl("amount"),
                    c.str("way"), c.lng("ts"), c.lng("bill_id")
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
        val now = System.currentTimeMillis()
        val db = w()
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("customer_id", customerId)
                put("amount", amount)
                put("ts", now)
                put("note", note)
                put("way", way)
                if (billId != null) put("bill_id", billId)
            }
            db.insert("repay", null, cv)
            rebuildDay(db, now)
            rebuildCustomer(db, customerId)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            invalidate()
        }
    }

    /**
     * 一次收几张单的钱：把总额按单的时间先后一张张冲（旧账先清），每张单各记一笔收款，
     * 多出来的部分再记一笔「冲总欠款」。
     * 客户一趟把几单一起结掉时不用来回点好几次，单据上的「未结」也一起清干净。
     */
    fun saveRepayMulti(
        customerId: Long,
        total: Double,
        note: String = "",
        way: String = "现金",
        billIds: List<Long>
    ) {
        if (billIds.isEmpty()) return saveRepay(customerId, total, note, null, way)
        val now = System.currentTimeMillis()
        val db = w()
        db.beginTransaction()
        try {
            // 每张单还欠多少：开单挂了多少，减去已经收在这张单上的
            val owes = LinkedHashMap<Long, Double>()
            db.rawQuery(
                """SELECT b.id,
                          b.credit - COALESCE((SELECT SUM(r.amount) FROM repay r WHERE r.bill_id=b.id),0)
                   FROM bill b WHERE b.id IN (${billIds.joinToString(",")}) ORDER BY b.ts""",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val left = c.getDouble(1)
                    if (left > 0.001) owes[c.getLong(0)] = left
                }
            }
            var left = total
            for ((id, owe) in owes) {
                if (left <= 0.001) break
                val take = minOf(left, owe)
                db.insert("repay", null, ContentValues().apply {
                    put("customer_id", customerId)
                    put("amount", take)
                    put("ts", now)
                    put("note", note)
                    put("way", way)
                    put("bill_id", id)
                })
                left -= take
            }
            if (left > 0.001) {
                db.insert("repay", null, ContentValues().apply {
                    put("customer_id", customerId)
                    put("amount", left)
                    put("ts", now)
                    put("note", note)
                    put("way", way)
                })
            }
            rebuildDay(db, now)
            rebuildCustomer(db, customerId)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            invalidate()
        }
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
            rebuildDay(db, ts)
            rebuildCustomer(db, customerId)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            invalidate()
        }
    }

    fun deleteEmptyReturn(id: Long) {
        val db = w()
        db.beginTransaction()
        try {
            var cid = 0L
            var ts = 0L
            db.rawQuery("SELECT customer_id,ts FROM empty_return WHERE id=?", arrayOf(id.toString()))
                .use { c ->
                    if (c.moveToFirst()) {
                        cid = c.getLong(0)
                        ts = c.getLong(1)
                    }
                }
            db.delete("empty_return", "id=?", arrayOf(id.toString()))
            if (cid > 0L) {
                rebuildDay(db, ts)
                rebuildCustomer(db, cid)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            invalidate()
        }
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
            val now = System.currentTimeMillis()
            val cv = ContentValues().apply {
                put("ts", now)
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
            rebuildDay(db, now)
            db.setTransactionSuccessful()
            return fillId
        } finally {
            db.endTransaction()
            invalidate()
        }
    }

    /** 充气记录：气站、金额、付了多少、带了什么瓶 */
    fun fills(
        limit: Int = 20,
        from: Long = 0L,
        to: Long = Long.MAX_VALUE
    ): List<FillRow> {
        val conds = mutableListOf<String>()
        if (from > 0L) conds += "f.ts>=$from"
        if (to != Long.MAX_VALUE) conds += "f.ts<$to"
        val where = if (conds.isEmpty()) "" else "WHERE " + conds.joinToString(" AND ")
        val out = mutableListOf<FillRow>()
        r().rawQuery(
            """SELECT f.id,f.ts,f.station,f.amount,f.paid,f.credit,f.note,
                 (SELECT GROUP_CONCAT(t.name||' 充'||i.qty_in||' 带'||i.qty_out,'，')
                    FROM fill_item i JOIN bottle_type t ON t.id=i.type_id
                    WHERE i.fill_id=f.id) AS items
               FROM fill f $where ORDER BY f.ts DESC LIMIT $limit""",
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
            var ts = 0L
            db.rawQuery("SELECT ts FROM fill WHERE id=?", arrayOf(id.toString())).use { c ->
                if (c.moveToFirst()) ts = c.getLong(0)
            }
            db.delete("fill_item", "fill_id=?", arrayOf(id.toString()))
            db.delete("fill", "id=?", arrayOf(id.toString()))
            if (ts > 0L) rebuildDay(db, ts)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            invalidate()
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
        invalidate()
    }

    fun deleteCashDay(day: Long) {
        w().delete("cash_day", "day=?", arrayOf(day.toString()))
        invalidate()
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
        invalidate()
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

    /** 某段时间里记的开销明细，首页「实收」点开要看是哪几笔 */
    fun cashOutsBetween(from: Long, to: Long = Long.MAX_VALUE): List<CashOut> {
        val out = mutableListOf<CashOut>()
        r().rawQuery(
            "SELECT id,ts,day,amount,note FROM cash_out WHERE ts>=? AND ts<? ORDER BY ts DESC, id DESC",
            arrayOf(from.toString(), to.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += CashOut(c.getLong(0), c.getLong(1), c.getLong(2), c.getDouble(3), c.getString(4))
            }
        }
        return out
    }

    fun deleteCashOut(id: Long) {
        w().delete("cash_out", "id=?", arrayOf(id.toString()))
        invalidate()
    }

    /**
     * 改一笔已记的开销：金额、备注、记在哪天都能动。
     * 换日期时保留原来那笔的钟点（14:18 改到前天还是 14:18），只换「哪一天」，
     * 不然明细里同一笔的时间会跳到当前时刻，自己对账时都认不出是同一笔。
     */
    fun updateCashOut(id: Long, amount: Double, note: String, day: Long) {
        var offset = 0L
        r().rawQuery("SELECT ts,day FROM cash_out WHERE id=?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) {
                offset = (c.getLong(0) - c.getLong(1)).coerceIn(0L, 86399999L)
            }
        }
        w().update(
            "cash_out",
            ContentValues().apply {
                put("ts", day + offset)
                put("day", day)
                put("amount", amount)
                put("note", note)
            },
            "id=?", arrayOf(id.toString())
        )
        invalidate()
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
    ): DayReport = memo("report|$from|$to") {
        val range = arrayOf(from.toString(), to.toString())
        val dayRange = arrayOf(from.toString(), to.toString())

        // 卖气、实收、赊账、收回旧账、充气这几项全从 daily_stat 取：
        // 一天一行，查「今天」「本月」「全部」都是几十到几百行，不再扫全表
        var count = 0
        var saleTotal = 0.0
        var cash = 0.0
        var wechat = 0.0
        var alipay = 0.0
        var newCredit = 0.0
        var soldQty = 0
        var repayCash = 0.0
        var repayWechat = 0.0
        var repayAlipay = 0.0
        var fillAmount = 0.0
        var fillPaid = 0.0
        var fillCredit = 0.0
        var fillIn = 0
        var fillOut = 0
        r().rawQuery(
            """SELECT COALESCE(SUM(bill_cnt),0),COALESCE(SUM(sale),0),COALESCE(SUM(cash),0),
                      COALESCE(SUM(wechat),0),COALESCE(SUM(alipay),0),COALESCE(SUM(credit),0),
                      COALESCE(SUM(sold_qty),0),
                      COALESCE(SUM(repay_cash),0),COALESCE(SUM(repay_wechat),0),
                      COALESCE(SUM(repay_alipay),0),
                      COALESCE(SUM(fill_amount),0),COALESCE(SUM(fill_paid),0),
                      COALESCE(SUM(fill_credit),0),COALESCE(SUM(fill_in),0),
                      COALESCE(SUM(fill_out),0)
               FROM daily_stat WHERE day>=? AND day<?""",
            dayRange
        ).use { c ->
            if (c.moveToFirst()) {
                count = c.getInt(0)
                saleTotal = c.getDouble(1)
                cash = c.getDouble(2)
                wechat = c.getDouble(3)
                alipay = c.getDouble(4)
                newCredit = c.getDouble(5)
                soldQty = c.getInt(6)
                repayCash = c.getDouble(7)
                repayWechat = c.getDouble(8)
                repayAlipay = c.getDouble(9)
                fillAmount = c.getDouble(10)
                fillPaid = c.getDouble(11)
                fillCredit = c.getDouble(12)
                fillIn = c.getInt(13)
                fillOut = c.getInt(14)
            }
        }

        // 卖出去的分瓶种数量，例如「大瓶 15 · 小瓶 4」。
        // 这张按瓶种拆的数没有进汇总表（进的话每加一个瓶种都要多维护一列），
        // 但它只在有单的那几天有数据，走 idx_bill_ts 只扫这段时间的单。
        // 日期按送气日：跟上面从 daily_stat 取的 sold_qty 同一口径，别一个按开单日一个按送气日
        val soldMixParts = mutableListOf<String>()
        r().rawQuery(
            """SELECT COALESCE(t.name,'已删瓶种') AS n,SUM(i.qty) AS q
               FROM bill_item i JOIN bill b ON b.id=i.bill_id
               LEFT JOIN bottle_type t ON t.id=i.type_id
               WHERE COALESCE(b.delivered_at,b.ts)>=CAST(? AS INTEGER)
                 AND COALESCE(b.delivered_at,b.ts)<CAST(? AS INTEGER) AND b.delivered=1
               GROUP BY i.type_id ORDER BY q DESC""",
            range
        ).use { c ->
            while (c.moveToNext()) soldMixParts += "${c.getString(0)} ${c.getInt(1)}"
        }

        // 客户总欠款：直接读余额表，一个客户一行
        var debtTotal = 0.0
        var debtCount = 0
        r().rawQuery(
            "SELECT COALESCE(SUM(debt),0),COUNT(*) FROM cust_balance WHERE debt>0.001", null
        ).use { c ->
            if (c.moveToFirst()) {
                debtTotal = c.getDouble(0)
                debtCount = c.getInt(1)
            }
        }

        val st = stock()
        DayReport(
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
            // 记账单里的开销按 ts 落在这一天里算，跟「实收」扣的是同一段
            cashOut = cashOutSum(from, to),
            fullLeft = st.sumOf { it.full },
            emptyLeft = st.sumOf { it.empty },
            atCustomer = st.sumOf { it.atCustomer },
            debtTotal = debtTotal,
            debtCount = debtCount,
            soldMix = soldMixParts.joinToString(" · "),
            fillInQty = fillIn,
            fillOutQty = fillOut,
            bottleFlow = bottleFlow(from, to)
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
            // 柱子上的是卖气（货），按送气日算，跟「今日统计」的卖气、库存扣减同一口径
            r().rawQuery(
                "SELECT COALESCE(SUM(total),0) FROM bill" +
                    " WHERE COALESCE(delivered_at,ts)>=CAST(? AS INTEGER)" +
                    " AND COALESCE(delivered_at,ts)<CAST(? AS INTEGER) AND delivered=1",
                arrayOf(s.toString(), e.toString())
            ).use { cu ->
                if (cu.moveToFirst()) total = cu.getDouble(0)
            }
            // 现收 / 赊账是钱，按收款日算
            r().rawQuery(
                "SELECT COALESCE(SUM(cash+wechat+alipay),0),COALESCE(SUM(credit),0)" +
                    " FROM bill WHERE ts>=? AND ts<?",
                arrayOf(s.toString(), e.toString())
            ).use { cu ->
                if (cu.moveToFirst()) {
                    paid = cu.getDouble(0)
                    credit = cu.getDouble(1)
                }
            }
            var repay = 0.0
            r().rawQuery(
                "SELECT COALESCE(SUM(amount),0) FROM repay WHERE ts>=? AND ts<?",
                arrayOf(s.toString(), e.toString())
            ).use { cu -> if (cu.moveToFirst()) repay = cu.getDouble(0) }

            // 当天卖了几个瓶、分别是什么瓶种（预售单还没出库，不算；按送气日归天）
            var qty = 0
            val mixParts = mutableListOf<String>()
            r().rawQuery(
                """SELECT COALESCE(t.name,'已删瓶种') AS n,SUM(i.qty) AS q
                   FROM bill_item i JOIN bill b ON b.id=i.bill_id
                   LEFT JOIN bottle_type t ON t.id=i.type_id
                   WHERE COALESCE(b.delivered_at,b.ts)>=CAST(? AS INTEGER)
                     AND COALESCE(b.delivered_at,b.ts)<CAST(? AS INTEGER) AND b.delivered=1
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
                 WHERE bb.customer_id=c.id AND bb.ts>=? AND bb.delivered=1) AS q,
              (SELECT COALESCE(SUM(credit),0) FROM bill b2 WHERE b2.customer_id=c.id)
                - (SELECT COALESCE(SUM(amount),0) FROM repay rp WHERE rp.customer_id=c.id) AS debt
            FROM bill b JOIN customer c ON c.id=b.customer_id
            WHERE b.ts>=? AND b.delivered=1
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
        // 总用气只算已送气的单，和客户欠瓶、库存口径保持一致
        var qty = 0
        r().rawQuery(
            """SELECT COALESCE(SUM(i.qty),0) FROM bill_item i JOIN bill b ON b.id=i.bill_id
               WHERE b.customer_id=? AND b.delivered=1""",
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
               WHERE b.customer_id=? AND b.delivered=1 GROUP BY i.type_id""",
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
                    WHERE b.customer_id=? AND i.type_id=t.id AND b.delivered=1)
               - (SELECT COALESCE(SUM(qty),0) FROM bill_bottle bb JOIN bill b2 ON b2.id=bb.bill_id
                    WHERE b2.customer_id=? AND bb.type_id=t.id AND b2.delivered=1)
               - (SELECT COALESCE(SUM(qty),0) FROM empty_return
                    WHERE customer_id=? AND type_id=t.id) AS q
               FROM bottle_type t WHERE t.active=1 ORDER BY t.sort,t.id""",
            arrayOf(customerId.toString(), customerId.toString(), customerId.toString())
        ).use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = c.getInt(1)
        }
        return out
    }

    // ---------- 汇总表维护（daily_stat / cust_balance） ----------
    //
    // 这两张表只是「算好的缓存」，真数据永远在 bill / repay / fill 这些原表里。
    // 所以写入原则很简单：改了哪天的数据就重算那一天，动了哪个客户就重算那个客户。
    // 导入、迁移这种大动作走 [rebuildStatsOn] 整份重建，几百毫秒就能补齐。

    private val DAY_MS = 86400000L

    /** 重算某一天（按任意时间戳定位到当天 0 点） */
    private fun rebuildDay(db: android.database.sqlite.SQLiteDatabase, anyTs: Long) {
        val start = dayStartOf(anyTs)
        val end = start + DAY_MS
        val a = start.toString()
        val b = end.toString()

        val cv = ContentValues().apply { put("day", start) }
        fun put(key: String, v: Any?) {
            when (v) {
                is Int -> cv.put(key, v)
                is Long -> cv.put(key, v)
                is Double -> cv.put(key, v)
                else -> cv.put(key, 0)
            }
        }

        fun one(sql: String, apply: (Cursor) -> Unit) {
            db.rawQuery(sql, arrayOf(a, b)).use { c -> if (c.moveToFirst()) apply(c) }
        }

        // 收款按所有单算：预售单的钱当天确实进了抽屉，结余不能少这一笔
        one("SELECT COALESCE(SUM(cash),0),COALESCE(SUM(wechat),0)," +
            "COALESCE(SUM(alipay),0),COALESCE(SUM(credit),0)" +
            " FROM bill WHERE ts>=? AND ts<?") { c ->
            put("cash", c.getDouble(0))
            put("wechat", c.getDouble(1))
            put("alipay", c.getDouble(2))
            put("credit", c.getDouble(3))
        }
        // 卖气只算已经送气的单，并落在「送气那天」：12月28日收钱预售、30日才送，
        // 这 145 块 28 日已经进了抽屉（上面那笔），但 1 只气是 30 日才出的库。
        // 注意 CAST：rawQuery 的具名参数是按字符串绑的，而 COALESCE(...) 这种表达式没有列亲和性，
        // 不 CAST 的话整数和字符串比大小永远为假，整天都会被算成 0
        one("SELECT COUNT(*),COALESCE(SUM(total),0) FROM bill" +
            " WHERE COALESCE(delivered_at,ts)>=CAST(? AS INTEGER)" +
            " AND COALESCE(delivered_at,ts)<CAST(? AS INTEGER) AND delivered=1") { c ->
            put("bill_cnt", c.getInt(0))
            put("sale", c.getDouble(1))
        }
        // 卖出去的只数同样按送气日算
        one("SELECT COALESCE(SUM(i.qty),0) FROM bill_item i JOIN bill bl ON bl.id=i.bill_id" +
            " WHERE COALESCE(bl.delivered_at,bl.ts)>=CAST(? AS INTEGER)" +
            " AND COALESCE(bl.delivered_at,bl.ts)<CAST(? AS INTEGER)" +
            " AND bl.delivered=1") { c -> put("sold_qty", c.getInt(0)) }
        // 收款按方式拆开：和报表里「收回旧账」那一行的口径保持一致
        var repayAll = 0.0
        var rc = 0.0
        var rw = 0.0
        var ra = 0.0
        db.rawQuery(
            "SELECT COALESCE(way,''),COALESCE(SUM(amount),0) FROM repay" +
                " WHERE ts>=? AND ts<? GROUP BY 1",
            arrayOf(a, b)
        ).use { c ->
            while (c.moveToNext()) {
                val way = c.getString(0)
                val amt = c.getDouble(1)
                repayAll += amt
                when {
                    way.contains("微信") -> rw += amt
                    way.contains("支付宝") -> ra += amt
                    else -> rc += amt
                }
            }
        }
        put("repay_amount", repayAll)
        put("repay_cash", rc)
        put("repay_wechat", rw)
        put("repay_alipay", ra)

        one("SELECT COALESCE(SUM(amount),0),COALESCE(SUM(paid),0),COALESCE(SUM(credit),0)" +
            " FROM fill WHERE ts>=? AND ts<?") { c ->
            put("fill_amount", c.getDouble(0))
            put("fill_paid", c.getDouble(1))
            put("fill_credit", c.getDouble(2))
        }
        one("SELECT COALESCE(SUM(i.qty_in),0),COALESCE(SUM(i.qty_out),0)" +
            " FROM fill_item i JOIN fill f ON f.id=i.fill_id WHERE f.ts>=? AND f.ts<?") { c ->
            put("fill_in", c.getInt(0))
            put("fill_out", c.getInt(1))
        }
        one("SELECT COALESCE(SUM(qty),0) FROM empty_return WHERE ts>=? AND ts<?") { c ->
            put("er_qty", c.getInt(0))
        }
        var adjFull = 0
        var adjEmpty = 0
        one("SELECT COALESCE(SUM(full_delta),0),COALESCE(SUM(empty_delta),0)" +
            " FROM stock_adj WHERE ts>=? AND ts<?") { c ->
            adjFull = c.getInt(0)
            adjEmpty = c.getInt(1)
        }
        // 押/卖断的只数：已经并进 sold_qty（算卖气），这里单独记一份，
        // 结存倒推和「客户欠瓶」要把这几只扣掉
        one("SELECT COALESCE(SUM(bb.qty),0) FROM bill_bottle bb JOIN bill b ON b.id=bb.bill_id" +
            " WHERE COALESCE(b.delivered_at,b.ts)>=CAST(? AS INTEGER)" +
            " AND COALESCE(b.delivered_at,b.ts)<CAST(? AS INTEGER)" +
            " AND b.delivered=1") { c -> put("loose_qty", c.getInt(0)) }
        put("adj_full", adjFull)
        put("adj_empty", adjEmpty)

        db.delete("daily_stat", "day=?", arrayOf(a))
        db.insertOrThrow("daily_stat", null, cv)
    }

    /** 重算一个客户的欠款 / 欠瓶 */
    private fun rebuildCustomer(db: android.database.sqlite.SQLiteDatabase, customerId: Long) {
        val id = arrayOf(customerId.toString())
        var debt = 0.0
        var bottles = 0
        db.rawQuery(
            """SELECT
                 (SELECT COALESCE(SUM(credit),0) FROM bill WHERE customer_id=?)
               - (SELECT COALESCE(SUM(amount),0) FROM repay WHERE customer_id=?)""",
            arrayOf(customerId.toString(), customerId.toString())
        ).use { c -> if (c.moveToFirst()) debt = c.getDouble(0) }
        db.rawQuery(
            """SELECT
                 (SELECT COALESCE(SUM(qty),0) FROM bill_item i JOIN bill b ON b.id=i.bill_id
                    WHERE b.customer_id=? AND b.delivered=1)
               - (SELECT COALESCE(SUM(bb.qty),0) FROM bill_bottle bb JOIN bill b2 ON b2.id=bb.bill_id
                    WHERE b2.customer_id=? AND b2.delivered=1)
               - (SELECT COALESCE(SUM(qty),0) FROM empty_return WHERE customer_id=?)""",
            arrayOf(customerId.toString(), customerId.toString(), customerId.toString())
        ).use { c -> if (c.moveToFirst()) bottles = c.getInt(0) }
        db.insertWithOnConflict(
            "cust_balance", null,
            ContentValues().apply {
                put("customer_id", customerId)
                put("debt", debt)
                put("bottles", bottles)
            },
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    /** 整份重算。迁移、导入、删客户之后用；几万条也就几十毫秒。 */
    fun rebuildStatsOn(db: android.database.sqlite.SQLiteDatabase) {
        db.execSQL("DELETE FROM daily_stat")
        val days = HashSet<Long>()
        db.rawQuery(
            """SELECT ts FROM bill UNION SELECT ts FROM fill
               UNION SELECT delivered_at FROM bill WHERE delivered_at IS NOT NULL
               UNION SELECT ts FROM empty_return UNION SELECT ts FROM stock_adj
               UNION SELECT ts FROM repay""",
            null
        ).use { c ->
            while (c.moveToNext()) days += dayStartOf(c.getLong(0))
        }
        days.forEach { rebuildDay(db, it) }

        db.execSQL("DELETE FROM cust_balance")
        val ids = mutableListOf<Long>()
        db.rawQuery("SELECT id FROM customer", null).use { c ->
            while (c.moveToNext()) ids += c.getLong(0)
        }
        ids.forEach { rebuildCustomer(db, it) }
    }

    /** 对外入口：自己开事务整份重算 */
    fun rebuildStats() {
        val db = w()
        db.beginTransaction()
        try {
            rebuildStatsOn(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        invalidate()
    }

    /**
     * 启动时补一次：老库升级上来、或者哪次导入没算全，汇总表可能缺行。
     * 检查很便宜（两个 COUNT），真的缺了才整份重建。
     */
    fun ensureStats() {
        try {
            val db = w()
            val custMissing = db.rawQuery(
                """SELECT COUNT(*) FROM customer c
                   LEFT JOIN cust_balance b ON b.customer_id=c.id WHERE b.customer_id IS NULL""",
                null
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            val custExtra = db.rawQuery(
                """SELECT COUNT(*) FROM cust_balance b
                   LEFT JOIN customer c ON c.id=b.customer_id WHERE c.id IS NULL""",
                null
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            val dayReal = db.rawQuery(
                """SELECT COUNT(*) FROM (
                     SELECT date(ts/1000,'unixepoch','localtime') d FROM bill
                     UNION SELECT date(delivered_at/1000,'unixepoch','localtime') FROM bill
                       WHERE delivered_at IS NOT NULL
                     UNION SELECT date(ts/1000,'unixepoch','localtime') FROM fill
                     UNION SELECT date(ts/1000,'unixepoch','localtime') FROM empty_return
                     UNION SELECT date(ts/1000,'unixepoch','localtime') FROM stock_adj
                     UNION SELECT date(ts/1000,'unixepoch','localtime') FROM repay)""",
                null
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            val dayStat = db.rawQuery("SELECT COUNT(*) FROM daily_stat", null)
                .use { if (it.moveToFirst()) it.getInt(0) else 0 }
            if (custMissing > 0 || custExtra > 0 || dayReal != dayStat) rebuildStats()
        } catch (e: Exception) {
        }
    }
}
