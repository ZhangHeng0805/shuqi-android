package cn.zhangheng.shuqi.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class BottleType(
    val id: Long,
    val name: String,
    val weight: Double,
    val sellPrice: Double,
    val fillPrice: Double,
    val active: Boolean = true,
    /** 押瓶价：客户押一只满瓶要付的钱，退瓶时退给他 */
    val depositPrice: Double = 0.0,
    /** 卖瓶价：这只瓶卖断给客户（不用退瓶）收的钱 */
    val outPrice: Double = 0.0
)

data class PhoneItem(val id: Long, val phone: String, val label: String)

data class AddrItem(
    val id: Long,
    val addr: String,
    val label: String,
    val lat: Double? = null,
    val lng: Double? = null
) {
    val hasCoord: Boolean get() = lat != null && lng != null
}

/** 编辑客户时的地址草稿：文字可手写，坐标由定位带入 */
data class AddrInput(
    val addr: String,
    val label: String = "",
    val lat: Double? = null,
    val lng: Double? = null
)

data class CustomerBrief(
    val id: Long,
    val name: String,
    val phone: String,
    val debt: Double,
    val bottles: Int,
    /** 最近一次开单时间；还没开过单是 0。列表里没欠款时用来顶替「不欠款」那行字 */
    val lastAt: Long = 0L,
    val note: String = "",
    /** 还没送气的预售单：单数和已收的钱。这类客户也算「未结算」，方便回头找到要补送的那几单 */
    val pendingCnt: Int = 0,
    val pendingAmt: Double = 0.0
)

data class CustomerDetail(
    val id: Long,
    val name: String,
    val note: String,
    val phones: List<PhoneItem>,
    val addrs: List<AddrItem>,
    val debt: Double,
    val bottles: Int,
    /** 还没送气的预售单：单数与已收金额 */
    val pendingCnt: Int = 0,
    val pendingAmt: Double = 0.0
)

data class BillLine(val typeId: Long, val qty: Int, val price: Double) {
    val amount: Double get() = qty * price
}

/** 开单时另收的一笔，比如装管阀、上楼费、换减压阀，名称自己写、金额自己填 */
data class BillExtra(val name: String, val amount: Double)

/**
 * 开单时顺手押出去 / 卖断的瓶。
 * 这两种都算卖气（气钱按气价算进这一单，进今日卖气），只是瓶子不用还，
 * 所以单独记一笔「这一单里不算客户欠瓶的只数」。
 * unitPrice 是押瓶价 / 卖瓶价（开单时从瓶种带过来，成交价跟着单子存死），
 * 这部分钱也进这一单的合计，跟气钱一起收。
 */
data class BillBottle(
    val typeId: Long,
    val kind: String,
    val qty: Int,
    val unitPrice: Double = 0.0
) {
    val amount: Double get() = qty * unitPrice
    companion object {
        const val DEPOSIT = "押瓶"
        const val SOLD = "卖瓶"
    }
}

data class BillRow(
    val id: Long,
    val customerId: Long,
    val customerName: String,
    val ts: Long,
    val total: Double,
    val paid: Double,
    val credit: Double,
    val summary: String,
    /** 这笔单已经被指定的收款金额（不含冲总欠款的那种） */
    val repaid: Double = 0.0,
    /** 这一单卖了几只瓶，各种加起来 */
    val qty: Int = 0,
    /** 这一单的空瓶已经收回几只（含按时间补到这张单上的） */
    val retQty: Int = 0,
    /** 开单时随手写的备注，比如「6 楼没电梯」「下次带个转接头」 */
    val note: String = "",
    /** 这一单的额外收费（装管阀、上楼费这类）合计 */
    val extra: Double = 0.0,
    /** 这一单押出去 / 卖断的瓶，形如「押瓶 大瓶 1 只」，没有就是空 */
    val deposit: String = "",
    /** 上面押/卖断的那几只：qty 里含它们，但它们不用还，算欠瓶时要扣掉 */
    val loose: Int = 0,
    /** 额外收费的明细，形如「装管阀 ¥20.00 · 上楼费 ¥10.00」，没有就是空 */
    val extraText: String = "",
    /** 这单的钱是哪天收清的：挂单收款或冲总欠款里最后一笔的时间，0 表示还没收 */
    val repaidAt: Long = 0L,
    /** 气是不是已经送出去了。预售单（钱先收、气还没送）为 false */
    val delivered: Boolean = true,
    /** 真正送气的时间；0 表示还没送。跟 ts（收款日）不是一天时，卖气和库存算在这一天 */
    val deliveredAt: Long = 0L
) {
    val remain: Double get() = (credit - repaid).coerceAtLeast(0.0)
    val settled: Boolean get() = remain <= 0.001

    /** 实收比合计还多的那部分：改价改低了实收没跟着改，单子上要能看出来 */
    val over: Double get() = (paid - total).coerceAtLeast(0.0)

    /** 这单还欠几只空瓶没还（押/卖断的那几只不算欠；预售单还没送货，一只都不欠） */
    val dueQty: Int get() = if (!delivered) 0 else (qty - loose - retQty).coerceAtLeast(0)

    /** 钱和瓶都清了才算真结清 */
    val allSettled: Boolean get() = settled && dueQty == 0
}

data class RepayRow(
    val id: Long,
    val ts: Long,
    val amount: Double,
    val note: String,
    val billId: Long?,
    val billTs: Long?,
    /** 现金 / 微信 / 支付宝，老数据为空 */
    val way: String = ""
)

/** 一笔收款流水，带客户名：首页「实收」点开看来源用 */
data class RepayFlow(
    val customerId: Long,
    val customerName: String,
    val amount: Double,
    /** 现金 / 微信 / 支付宝，老数据为空 */
    val way: String,
    val ts: Long,
    /** 挂着的那张单；0 表示直接冲总欠款 */
    val billId: Long
)

/** 客户退回来的一笔空瓶（可能挂在某一单上，也可能是单独退的） */
data class ReturnRow(
    val id: Long,
    val ts: Long,
    val typeId: Long,
    val typeName: String,
    val qty: Int,
    /** 来自哪一单；单独退瓶时为空 */
    val billId: Long? = null,
    val billTs: Long? = null
)

data class BillDetail(
    val id: Long,
    val customerId: Long,
    val ts: Long,
    val note: String,
    val cash: Double,
    val wechat: Double,
    val alipay: Double,
    val lines: List<BillLine>,
    val returns: Map<Long, Int>,
    /** 另收的那几笔（装管阀之类），没有就是空表 */
    val extras: List<BillExtra> = emptyList(),
    /** 这一单押出去 / 卖断的瓶，没有就是空表 */
    val bottles: List<BillBottle> = emptyList(),
    /** 气是不是已经送出去了。预售单（钱先收、气还没送）为 false：不扣库存、不算欠瓶 */
    val delivered: Boolean = true,
    /** 真正送气的时间；0 表示还没送 */
    val deliveredAt: Long = 0L
)

data class StockLine(
    val type: BottleType,
    val full: Int,
    val empty: Int,
    val atCustomer: Int
)

/** 库存变动：买瓶 / 退瓶 / 押瓶 / 卖瓶 / 报废 */
data class StockAdj(
    val id: Long,
    val ts: Long,
    val typeName: String,
    val fullDelta: Int,
    val emptyDelta: Int,
    val kind: String,
    val note: String,
    /** 这一笔的钱（正数）；买瓶、退瓶是花出去，押瓶、卖瓶是收进来。老记录是 0 */
    val amount: Double = 0.0,
    /**
     * 这条是从哪张单上来的（开单时押瓶 / 卖瓶）。这种记录不进 stock_adj 表，
     * 数量已经由 bill_bottle 算进库存，这里只是拼进列表给人看，所以不能单独删；
     * 手记的买瓶 / 退瓶 / 报废是 0。
     */
    val billId: Long = 0
)

/**
 * 一段时间里的瓶进出：买瓶 / 退瓶 加库存，押瓶 / 卖瓶 减库存。
 * 数量都是正数，钱也都是正数，方向看是哪一类。
 */
data class BottleFlow(
    val buyQty: Int = 0,
    val buyAmount: Double = 0.0,
    val backQty: Int = 0,
    val backAmount: Double = 0.0,
    val depositQty: Int = 0,
    val depositAmount: Double = 0.0,
    val sellQty: Int = 0,
    val sellAmount: Double = 0.0,
    /** 按瓶种拆开的明细（大瓶在前），给首页那几行用 */
    val byType: List<BottleFlowType> = emptyList()
) {
    /** 买瓶 + 退瓶 花出去的钱 */
    val payOut: Double get() = buyAmount + backAmount

    /** 押瓶 + 卖瓶 收回来的钱 */
    val takeIn: Double get() = depositAmount + sellAmount

    /** 这段时间瓶进出的净额，正数=钱进来了 */
    val net: Double get() = takeIn - payOut

    val qtyIn: Int get() = buyQty + backQty
    val qtyOut: Int get() = depositQty + sellQty

    val isEmpty: Boolean
        get() = buyQty == 0 && backQty == 0 && depositQty == 0 && sellQty == 0

    /** 按瓶种拆开的明细，只留真有动过的；大瓶在前 */
    val types: List<BottleFlowType> get() = byType.filter { !it.isEmpty }
}

/**
 * [BottleFlow] 里某一种瓶的进出，口径跟总数一致，只是把瓶种分开。
 */
data class BottleFlowType(
    val typeName: String = "",
    val buyQty: Int = 0,
    val buyAmount: Double = 0.0,
    val backQty: Int = 0,
    val backAmount: Double = 0.0,
    val depositQty: Int = 0,
    val depositAmount: Double = 0.0,
    val sellQty: Int = 0,
    val sellAmount: Double = 0.0
) {
    val takeIn: Double get() = depositAmount + sellAmount
    val payOut: Double get() = buyAmount + backAmount
    val net: Double get() = takeIn - payOut

    val isEmpty: Boolean
        get() = buyQty == 0 && backQty == 0 && depositQty == 0 && sellQty == 0
}

/** 某一天收工时的库存瓶数，历史翻看用 */
data class StockDay(
    /** 那天零点的时间戳 */
    val dayStart: Long,
    val full: Int,
    val empty: Int,
    val atCustomer: Int
)

/** 某一种瓶每天的结存，报表里按瓶种拆开看用 */
data class TypeStockDays(
    val type: BottleType,
    /** 天零点 → 那天的结存；跟 [StockDay] 的天一一对应 */
    val byDay: Map<Long, StockDay>
) {
    fun on(dayStart: Long): StockDay? = byDay[dayStart]
}

data class DayReport(
    val billCount: Int = 0,
    val saleTotal: Double = 0.0,
    val soldQty: Int = 0,
    val cash: Double = 0.0,
    val wechat: Double = 0.0,
    val alipay: Double = 0.0,
    val newCredit: Double = 0.0,
    /** 今天收回的旧账（按收款方式分） */
    val repayCash: Double = 0.0,
    val repayWechat: Double = 0.0,
    val repayAlipay: Double = 0.0,
    val fillAmount: Double = 0.0,
    val fillPaid: Double = 0.0,
    val fillCredit: Double = 0.0,
    /** 记账单里这段时间记的开销（买烟、加油、修车这类） */
    val cashOut: Double = 0.0,
    val fullLeft: Int = 0,
    val emptyLeft: Int = 0,
    val atCustomer: Int = 0,
    val debtTotal: Double = 0.0,
    val debtCount: Int = 0,
    /** 卖出去的瓶数按瓶种拆，例如「大瓶 15 · 小瓶 4」 */
    val soldMix: String = "",
    /** 这段时间拉回气站的满瓶合计 */
    val fillInQty: Int = 0,
    /** 这段时间拉去气站的空瓶合计 */
    val fillOutQty: Int = 0,
    /** 这段时间的瓶进出（买 / 退 / 押 / 卖），连同金额 */
    val bottleFlow: BottleFlow = BottleFlow()
) {
    val repayTotal: Double get() = repayCash + repayWechat + repayAlipay
}

/** 某一天的经营数据，给首页 / 报表的趋势图用 */data class TrendPoint(
    val dayStart: Long = 0L,
    val total: Double = 0.0,
    val paid: Double = 0.0,
    val credit: Double = 0.0,
    val repay: Double = 0.0,
    /** 当天卖了几个瓶 */
    val qty: Int = 0,
    /** 当天卖的瓶按瓶种拆，例如「大瓶 3 · 小瓶 1」 */
    val mix: String = ""
)

/** 一条充气记录 */
data class FillRow(
    val id: Long,
    val ts: Long,
    val station: String,
    val amount: Double,
    val paid: Double,
    val credit: Double,
    val note: String,
    /** 摘要，例如「大瓶 充10 带2，小瓶 充3 带0」 */
    val items: String
)

/** 客户用气排行的一行：一段时间内开了几单、几只、多少钱 */
data class CustRank(
    val customerId: Long,
    val name: String,
    val bills: Int,
    val qty: Int,
    val amount: Double,
    val firstTs: Long,
    val lastTs: Long,
    val debt: Double = 0.0
) {
    /** 平均多少天来一次；只来过一次就是 0 */
    val gapDays: Float
        get() = if (bills > 1) ((lastTs - firstTs) / 86400000f) / (bills - 1) else 0f
}

/** 单个客户的全部用气情况，客户详情页顶部用 */
data class CustStats(
    val bills: Int = 0,
    val qty: Int = 0,
    val amount: Double = 0.0,
    /** 开单时当场付掉的钱（现金+微信+支付宝） */
    val paid: Double = 0.0,
    /** 后来补交的欠款合计 */
    val repaid: Double = 0.0,
    val firstTs: Long = 0L,
    val lastTs: Long = 0L,
    /** 欠瓶还没退的空瓶 */
    val bottles: Int = 0
) {
    val gapDays: Float
        get() = if (bills > 1) ((lastTs - firstTs) / 86400000f) / (bills - 1) else 0f

    /** 总共交到手上的钱：当场付 + 后来补 */
    val totalIn: Double get() = paid + repaid
}

/** 一天算完账的现金结存：现金 / 微信 / 支付宝分开记，amount 是三者合计 */
data class CashDay(
    val day: Long,
    val amount: Double,
    val cash: Double,
    val wechat: Double,
    val alipay: Double,
    val note: String,
    val ts: Long
)

/** 一笔开销 */
data class CashOut(
    val id: Long,
    val ts: Long,
    val day: Long,
    val amount: Double,
    val note: String
)

/**
 * 一条来电记录。
 * customerId 为空 = 没认出来（陌生号码）；debt / bottles 是当时的欠款欠瓶快照，
 * 事后客户还了钱也还能看出「那天他来电时欠多少」。
 */
data class CallLogRow(
    val id: Long,
    val ts: Long,
    val number: String,
    val customerId: Long?,
    val name: String,
    val debt: Double,
    val bottles: Int
) {
    val known: Boolean get() = (customerId != null && customerId > 0L) || name.isNotBlank()
}

/** 来电记录的条数统计 */
data class CallLogStat(val total: Int, val known: Int, val today: Int) {
    val unknown: Int get() = (total - known).coerceAtLeast(0)
}

class DbHelper(ctx: Context) : SQLiteOpenHelper(ctx, "gas.db", null, 17) {

    init {
        // 读写分开排队：报表/详情页要一口气查好几张表，写入（保存开单、同步导入）时
        // 还能继续读，不必互相等；也让每次提交的 fsync 少一些
        setWriteAheadLoggingEnabled(true)
    }

    /**
     * 库打不开（断电写坏、存储坏块）时不再直接崩：
     * 把坏库改名留证，重建一个空库让 App 先能跑，之后可以从 auto-backup 的快照恢复。
     * 修过之后 [repairedAt] 会大于 0，首页据此弹提示。
     */
    override fun getWritableDatabase(): SQLiteDatabase = safeOpen { super.getWritableDatabase() }

    private fun safeOpen(open: () -> SQLiteDatabase): SQLiteDatabase = try {
        open()
    } catch (e: android.database.SQLException) {
        if (repairedAt > 0L) throw e      // 刚修完还打不开，别再兜第二次
        repairBrokenDatabase() ?: throw e
    }

    private fun repairBrokenDatabase(): SQLiteDatabase? {
        return try {
            try {
                close()
            } catch (e: Exception) {
            }
            val ctx = Repo.appContext()
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.CHINA)
                .format(java.util.Date())
            listOf("gas.db", "gas.db-wal", "gas.db-shm").forEach { name ->
                val f = ctx.getDatabasePath(name)
                if (f.exists()) f.renameTo(java.io.File(f.parentFile, "$name.broken-$stamp"))
            }
            repairedAt = System.currentTimeMillis()
            try {
                ctx.getSharedPreferences("backup", Context.MODE_PRIVATE).edit()
                    .putLong("dbRepairedAt", repairedAt).apply()
            } catch (e: Exception) {
            }
            super.getWritableDatabase()
        } catch (e: Exception) {
            null
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        try {
            db.execSQL("PRAGMA synchronous=NORMAL")
        } catch (e: Exception) {
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE bottle_type(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                weight REAL NOT NULL DEFAULT 0,
                sell_price REAL NOT NULL DEFAULT 0,
                fill_price REAL NOT NULL DEFAULT 0,
                sort INTEGER NOT NULL DEFAULT 0,
                active INTEGER NOT NULL DEFAULT 1,
                deposit_price REAL NOT NULL DEFAULT 0,
                out_price REAL NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE customer(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                note TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL)"""
        )
        db.execSQL(
            """CREATE TABLE customer_phone(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                customer_id INTEGER NOT NULL,
                phone TEXT NOT NULL,
                label TEXT NOT NULL DEFAULT '',
                sort INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE customer_addr(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                customer_id INTEGER NOT NULL,
                addr TEXT NOT NULL,
                label TEXT NOT NULL DEFAULT '',
                lat REAL,
                lng REAL,
                sort INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE bill(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                customer_id INTEGER NOT NULL,
                ts INTEGER NOT NULL,
                total REAL NOT NULL,
                cash REAL NOT NULL DEFAULT 0,
                wechat REAL NOT NULL DEFAULT 0,
                alipay REAL NOT NULL DEFAULT 0,
                credit REAL NOT NULL DEFAULT 0,
                note TEXT NOT NULL DEFAULT '',
                delivered INTEGER NOT NULL DEFAULT 1,
                delivered_at INTEGER)"""
        )
        db.execSQL(
            """CREATE TABLE bill_item(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                bill_id INTEGER NOT NULL,
                type_id INTEGER NOT NULL,
                qty INTEGER NOT NULL,
                unit_price REAL NOT NULL)"""
        )
        db.execSQL(BILL_EXTRA_SQL)
        db.execSQL(BILL_BOTTLE_SQL)
        db.execSQL(
            """CREATE TABLE empty_return(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                customer_id INTEGER NOT NULL,
                type_id INTEGER NOT NULL,
                qty INTEGER NOT NULL,
                ts INTEGER NOT NULL,
                bill_id INTEGER)"""
        )
        db.execSQL(
            """CREATE TABLE repay(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                customer_id INTEGER NOT NULL,
                amount REAL NOT NULL,
                ts INTEGER NOT NULL,
                note TEXT NOT NULL DEFAULT '',
                bill_id INTEGER,
                way TEXT NOT NULL DEFAULT '')"""
        )
        db.execSQL(
            """CREATE TABLE fill(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                station TEXT NOT NULL DEFAULT '',
                amount REAL NOT NULL,
                paid REAL NOT NULL DEFAULT 0,
                credit REAL NOT NULL DEFAULT 0,
                note TEXT NOT NULL DEFAULT '')"""
        )
        db.execSQL(
            """CREATE TABLE fill_item(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                fill_id INTEGER NOT NULL,
                type_id INTEGER NOT NULL,
                qty_in INTEGER NOT NULL DEFAULT 0,
                qty_out INTEGER NOT NULL DEFAULT 0,
                unit_price REAL NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE opening(
                type_id INTEGER PRIMARY KEY,
                full_qty INTEGER NOT NULL DEFAULT 0,
                empty_qty INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE stock_adj(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                type_id INTEGER NOT NULL,
                full_delta INTEGER NOT NULL DEFAULT 0,
                empty_delta INTEGER NOT NULL DEFAULT 0,
                kind TEXT NOT NULL DEFAULT '',
                note TEXT NOT NULL DEFAULT '',
                amount REAL NOT NULL DEFAULT 0)"""
        )

        db.execSQL("INSERT INTO bottle_type(name,weight,sell_price,fill_price,sort) VALUES('大瓶',15,95,68,0)")
        db.execSQL("INSERT INTO bottle_type(name,weight,sell_price,fill_price,sort) VALUES('小瓶',5,45,32,1)")
        db.execSQL(CALL_LOG_SQL)
        createCashTables(db)
        createStatTables(db)
        createIndexes(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v2：收款可以指定是哪一单收的（老库补一列，历史收款当成冲总欠款）
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE repay ADD COLUMN bill_id INTEGER")
        }
        // v3：收款要记收款方式，日报的现金/微信/支付宝才能和实收对上
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE repay ADD COLUMN way TEXT NOT NULL DEFAULT ''")
        }
        // v4：库存可以有新增（新买的瓶）和报废（锈穿、检测不合格、丢失）
        if (oldVersion < 4) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS stock_adj(
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts INTEGER NOT NULL,
                    type_id INTEGER NOT NULL,
                    full_delta INTEGER NOT NULL DEFAULT 0,
                    empty_delta INTEGER NOT NULL DEFAULT 0,
                    kind TEXT NOT NULL DEFAULT '',
                    note TEXT NOT NULL DEFAULT '')"""
            )
        }
        // v5：记账单（每天手中现金 + 开销）
        if (oldVersion < 5) createCashTables(db)
        // v6：日结要按现金 / 微信 / 支付宝分开记，老记录整笔算现金
        if (oldVersion < 6) {
            listOf("cash", "wechat", "alipay").forEach { col ->
                db.execSQL("ALTER TABLE cash_day ADD COLUMN $col REAL NOT NULL DEFAULT 0")
            }
            db.execSQL("UPDATE cash_day SET cash=amount WHERE cash=0 AND amount<>0")
        }
        // v7：补索引。客户列表要给每户算欠款/欠瓶，详情页要按客户翻单据，
        // 没有索引时每户都是全表扫一遍，客户和单据一多就明显发涩
        if (oldVersion < 7) createIndexes(db)
        // v8：每日汇总表 + 客户余额表。以前每进一次库存页、报表页都要把全表聚合一遍，
        // 数据攒到几万条后单次要几十毫秒；现在写单时顺带算好，读的时候只看汇总
        if (oldVersion < 8) {
            createStatTables(db)
            // 老库补齐：按现有数据整份重建一次（几万条也就几十毫秒）
            Repo.rebuildStatsOn(db)
        }
        // v9：开单可以另收几笔（装管阀、上楼费），单独一张表，一单能挂多条
        if (oldVersion < 9) db.execSQL(BILL_EXTRA_SQL)
        // v10：库存变动要记钱。买瓶、退瓶是花出去，押瓶、卖瓶是收回来
        if (oldVersion < 10) {
            db.execSQL("ALTER TABLE stock_adj ADD COLUMN amount REAL NOT NULL DEFAULT 0")
        }
        // v11：开单时押瓶/卖瓶要跟着动库存，数量和单据绑在一起（改单、删单能一起回滚）
        if (oldVersion < 11) {
            db.execSQL(BILL_BOTTLE_SQL)
            createIndexes(db)
        }
        // v12：押瓶、卖断的瓶也要算卖气（气钱进这一单、进今日卖气），只是不欠瓶。
        // 所以把它们并进 bill_item.qty，bill_bottle 改为「这一单里不算欠瓶的只数」。
        // 老库里那几只单独记的，这里补进明细，库存、欠瓶、卖气只数才对得上。
        if (oldVersion < 12) {
            // 老库（<8）上一步是拿当前建表语句建的，已经带 loose_qty，直接 ALTER 会报重名列
            addColumnIfMissing(db, "daily_stat", "loose_qty", "INTEGER NOT NULL DEFAULT 0")
            db.execSQL(BILL_BOTTLE_SQL)
            db.rawQuery(
                """SELECT bill_id,type_id,SUM(qty) FROM bill_bottle GROUP BY bill_id,type_id""",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val billId = c.getLong(0)
                    val typeId = c.getLong(1)
                    val q = c.getInt(2)
                    if (q == 0) continue
                    db.rawQuery(
                        "SELECT id,qty FROM bill_item WHERE bill_id=? AND type_id=?",
                        arrayOf(billId.toString(), typeId.toString())
                    ).use { ic ->
                        if (ic.moveToFirst()) {
                            db.execSQL(
                                "UPDATE bill_item SET qty=qty+? WHERE id=?",
                                arrayOf<Any>(q, ic.getLong(0))
                            )
                        } else {
                            db.execSQL(
                                "INSERT INTO bill_item(bill_id,type_id,qty,unit_price)" +
                                    " VALUES(?,?,?,(SELECT COALESCE(sell_price,0) FROM bottle_type WHERE id=?))",
                                arrayOf<Any>(billId, typeId, q, typeId)
                            )
                        }
                    }
                }
            }
            Repo.rebuildStatsOn(db)
        }
        // v13：来电识别留个记录，回头能查谁打过电话、当时欠多少
        if (oldVersion < 13) {
            db.execSQL(CALL_LOG_SQL)
            createIndexes(db)
        }
        // v14：预售开单。客户先把气钱付了、气还没送、瓶也没收，
        // 这种单只记收款，不扣满瓶库存、不算客户欠瓶，等确认送气才出库
        if (oldVersion < 14) {
            addColumnIfMissing(db, "bill", "delivered", "INTEGER NOT NULL DEFAULT 1")
        }
        // v15：预售单真正送气那天单独记一笔 delivered_at。
        // 卖气、库存、欠瓶、结存按送气日算，钱还留在开单日（收款日）。
        // 老单都是「开单即送气」，直接拿开单时间补齐，历史统计一分不变。
        if (oldVersion < 15) {
            addColumnIfMissing(db, "bill", "delivered_at", "INTEGER")
            db.execSQL("UPDATE bill SET delivered_at=ts WHERE delivered=1 AND delivered_at IS NULL")
            Repo.rebuildStatsOn(db)
        }
        // v16：v15 那次重算把「卖气/只数」按送气日筛时，日期参数按字符串绑、
        // 表达式没有列亲和性，导致历史各天被算成 0。这里整份重算一次补回来
        if (oldVersion < 16) {
            Repo.rebuildStatsOn(db)
        }
        // v17：瓶种加「押瓶价 / 卖瓶价」，开单押卖瓶时直接带出价格，不用再手写进额外收费。
        // 成交价跟着单子存（bill_bottle.unit_price），以后改瓶种价不会改旧单
        if (oldVersion < 17) {
            addColumnIfMissing(db, "bottle_type", "deposit_price", "REAL NOT NULL DEFAULT 0")
            addColumnIfMissing(db, "bottle_type", "out_price", "REAL NOT NULL DEFAULT 0")
            addColumnIfMissing(db, "bill_bottle", "unit_price", "REAL NOT NULL DEFAULT 0")
        }
    }

    /** 加列前先看一眼，已经有了就跳过：老库从上上个版本一路升上来时不会撞重名列 */
    private fun addColumnIfMissing(
        db: SQLiteDatabase,
        table: String,
        column: String,
        def: String
    ) {
        val has = db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            var found = false
            while (c.moveToNext()) {
                if (column.equals(c.getString(1), ignoreCase = true)) {
                    found = true
                    break
                }
            }
            found
        }
        if (!has) db.execSQL("ALTER TABLE $table ADD COLUMN $column $def")
    }

    /** 常用查询路径上的索引；都是 IF NOT EXISTS，重复执行无害 */
    private fun createIndexes(db: SQLiteDatabase) {
        listOf(
            "CREATE INDEX IF NOT EXISTS idx_bill_cust ON bill(customer_id, ts)",
            "CREATE INDEX IF NOT EXISTS idx_bill_ts ON bill(ts)",
            "CREATE INDEX IF NOT EXISTS idx_item_bill ON bill_item(bill_id)",
            "CREATE INDEX IF NOT EXISTS idx_repay_cust ON repay(customer_id, ts)",
            "CREATE INDEX IF NOT EXISTS idx_repay_bill ON repay(bill_id)",
            "CREATE INDEX IF NOT EXISTS idx_er_cust ON empty_return(customer_id, ts)",
            "CREATE INDEX IF NOT EXISTS idx_er_bill ON empty_return(bill_id)",
            "CREATE INDEX IF NOT EXISTS idx_phone_cust ON customer_phone(customer_id, sort)",
            "CREATE INDEX IF NOT EXISTS idx_addr_cust ON customer_addr(customer_id, sort)",
            "CREATE INDEX IF NOT EXISTS idx_fill_ts ON fill(ts)",
            "CREATE INDEX IF NOT EXISTS idx_fillitem_fill ON fill_item(fill_id)",
            "CREATE INDEX IF NOT EXISTS idx_adj_ts ON stock_adj(ts)",
            "CREATE INDEX IF NOT EXISTS idx_bb_bill ON bill_bottle(bill_id)",
            "CREATE INDEX IF NOT EXISTS idx_bb_type ON bill_bottle(type_id)",
            "CREATE INDEX IF NOT EXISTS idx_cashout_day ON cash_out(day, ts)",
            "CREATE INDEX IF NOT EXISTS idx_call_ts ON call_log(ts)"
        ).forEach {
            try {
                db.execSQL(it)
            } catch (e: Exception) {
            }
        }
    }

    /**
     * 汇总表：每天一行 + 每个客户一行。
     *
     * 库存页的「每日结存」、报表页的「全部时间」、客户列表的欠款和欠瓶，
     * 原来都是每次进页面就把 bill / bill_item / repay / empty_return / fill_item 全表扫一遍聚合。
     * 数据攒到几万条时单次要几十毫秒，手机上就是一次明显卡顿。
     * 现在写单的时候顺手把受影响的那一天、那一个客户重算好（成本是常数级），
     * 读的时候只查这张小表。
     */
    private fun createStatTables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS daily_stat(
                day INTEGER PRIMARY KEY,
                bill_cnt INTEGER NOT NULL DEFAULT 0,
                sale REAL NOT NULL DEFAULT 0,
                cash REAL NOT NULL DEFAULT 0,
                wechat REAL NOT NULL DEFAULT 0,
                alipay REAL NOT NULL DEFAULT 0,
                credit REAL NOT NULL DEFAULT 0,
                sold_qty INTEGER NOT NULL DEFAULT 0,
                loose_qty INTEGER NOT NULL DEFAULT 0,
                repay_amount REAL NOT NULL DEFAULT 0,
                repay_cash REAL NOT NULL DEFAULT 0,
                repay_wechat REAL NOT NULL DEFAULT 0,
                repay_alipay REAL NOT NULL DEFAULT 0,
                fill_amount REAL NOT NULL DEFAULT 0,
                fill_paid REAL NOT NULL DEFAULT 0,
                fill_credit REAL NOT NULL DEFAULT 0,
                fill_in INTEGER NOT NULL DEFAULT 0,
                fill_out INTEGER NOT NULL DEFAULT 0,
                er_qty INTEGER NOT NULL DEFAULT 0,
                adj_full INTEGER NOT NULL DEFAULT 0,
                adj_empty INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS cust_balance(
                customer_id INTEGER PRIMARY KEY,
                debt REAL NOT NULL DEFAULT 0,
                bottles INTEGER NOT NULL DEFAULT 0)"""
        )
    }

    /** 记账单的两张表：日结现金、每笔开销 */    private fun createCashTables(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS cash_day(
                day INTEGER PRIMARY KEY,
                amount REAL NOT NULL DEFAULT 0,
                cash REAL NOT NULL DEFAULT 0,
                wechat REAL NOT NULL DEFAULT 0,
                alipay REAL NOT NULL DEFAULT 0,
                note TEXT NOT NULL DEFAULT '',
                ts INTEGER NOT NULL)"""
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS cash_out(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                day INTEGER NOT NULL,
                amount REAL NOT NULL DEFAULT 0,
                note TEXT NOT NULL DEFAULT '')"""
        )
    }

    companion object {
        /** 本进程里修复坏库的时间；0 表示没修过。首页据此提示用户去备份页恢复快照 */
        var repairedAt: Long = 0L
            private set

        /** 开单的额外收费：名称自己写，一单能挂多条 */
        internal const val BILL_EXTRA_SQL =
            """CREATE TABLE IF NOT EXISTS bill_extra(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                bill_id INTEGER NOT NULL,
                name TEXT NOT NULL DEFAULT '',
                amount REAL NOT NULL DEFAULT 0,
                sort INTEGER NOT NULL DEFAULT 0)"""

        /** 开单时押出去 / 卖断的瓶：kind 是「押瓶」或「卖瓶」，数量只记正数 */
        internal const val BILL_BOTTLE_SQL =
            """CREATE TABLE IF NOT EXISTS bill_bottle(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                bill_id INTEGER NOT NULL,
                type_id INTEGER NOT NULL,
                kind TEXT NOT NULL DEFAULT '押瓶',
                qty INTEGER NOT NULL DEFAULT 0,
                unit_price REAL NOT NULL DEFAULT 0)"""

        /**
         * 来电记录：每通来电留一行，认出客户就带上客户 id 和当时的欠款/欠瓶快照。
         * 号码只留数字（和 customer_phone 用同一套归一规则），方便按号码搜。
         */
        internal const val CALL_LOG_SQL =
            """CREATE TABLE IF NOT EXISTS call_log(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                number TEXT NOT NULL DEFAULT '',
                customer_id INTEGER,
                name TEXT NOT NULL DEFAULT '',
                debt REAL NOT NULL DEFAULT 0,
                bottles INTEGER NOT NULL DEFAULT 0)"""
    }
}
