package cn.zhangheng.shuqi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.zhangheng.shuqi.data.TrendPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 近 N 天卖气柱状图：柱高=当天卖气总额。
 * 头部同时给出这几天的总瓶数（可按瓶种拆），底下每个柱子标当天的瓶数。
 * 只用布局画，不引第三方图表库。
 */
@Composable
fun TrendCard(
    points: List<TrendPoint>,
    title: String = "近 7 天卖气",
    mix: String = "",
    onDayClick: ((TrendPoint) -> Unit)? = null
) {
    val max = points.maxOfOrNull { it.total } ?: 0.0
    val sum = points.sumOf { it.total }
    val sumQty = points.sumOf { it.qty }
    val days = points.count { it.total > 0.001 }

    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = InkDark)
            Spacer(Modifier.weight(1f))
            Text(
                if (sum > 0) "合计 ¥${money2(sum)}" else "还没开单",
                fontSize = 11.sp,
                color = if (sum > 0) Ink2 else Sub
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            if (sumQty > 0) "共 $sumQty 只" + (if (mix.isNotBlank()) "（$mix）" else "")
            else if (max > 0) "单日最高 ¥${money2(max)}" else "这几天没有记录",
            fontSize = 10.5.sp,
            color = Sub
        )
        Spacer(Modifier.height(12.dp))

        Row(
            Modifier
                .fillMaxWidth()
                .height(118.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            points.forEach { p ->
                // 只按卖气总额画柱，不再拆「当天挂了多少」，挂账看的是未结余额
                val f = if (max <= 0) 0f else (p.total / max).toFloat()
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(
                            if (onDayClick != null) Modifier.clickable { onDayClick.invoke(p) }
                            else Modifier
                        ),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Column(
                        Modifier
                            .width(18.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp)),
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        if (f > 0.004f) {
                            Box(
                                Modifier
                                    .weight(f)
                                    .fillMaxWidth()
                                    .background(if (p.dayStart == points.last().dayStart) Blue else Blue.copy(alpha = 0.62f))
                            )
                        } else {
                            Box(
                                Modifier
                                    .height(3.dp)
                                    .fillMaxWidth()
                                    .background(Color(0xFFE9EDF4))
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            val fmt = SimpleDateFormat("M/d", Locale.CHINA)
            points.forEachIndexed { i, p ->
                Text(
                    if (i == points.size - 1) "今天" else fmt.format(Date(p.dayStart)),
                    fontSize = 9.sp,
                    color = if (i == points.size - 1) Blue else Sub,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
        // 每个柱子下面标当天卖了几只
        if (sumQty > 0) {
            Spacer(Modifier.height(2.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                points.forEach { p ->
                    Text(
                        if (p.qty > 0) "${p.qty}只" else "—",
                        fontSize = 9.sp,
                        color = if (p.qty > 0) Ink2 else Sub.copy(alpha = 0.6f),
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LegendDot(Blue, "当天卖气")
            Spacer(Modifier.weight(1f))
            Text(
                if (onDayClick != null) "点柱子看当天明细 ›" else "挂账看未结余额，还了钱就少 ›",
                fontSize = 10.sp,
                color = Sub
            )
        }
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(4.dp))
        Text(text, fontSize = 10.sp, color = Sub)
    }
}

/** 今日收款构成：一条横向比例条 + 两行图例，看钱主要从哪个口子进来的 */
@Composable
fun PayMixCard(
    cash: Double,
    wechat: Double,
    alipay: Double,
    repay: Double
) {
    val total = cash + wechat + alipay + repay
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("今日收款构成", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = InkDark)
            Spacer(Modifier.weight(1f))
            Text("合计 ¥${money2(total)}", fontSize = 11.sp, color = if (total > 0) Ink2 else Sub)
        }
        Spacer(Modifier.height(10.dp))

        if (total <= 0.001) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFFF1F3F7))
            )
            Spacer(Modifier.height(8.dp))
            Text("今天还没收到钱", fontSize = 10.5.sp, color = Sub)
            return@CardBox
        }

        Row(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(RoundedCornerShape(6.dp))
        ) {
            if (cash > 0.001) {
                Box(Modifier.weight(cash.toFloat()).fillMaxHeight().background(Blue))
            }
            if (wechat > 0.001) {
                Box(Modifier.weight(wechat.toFloat()).fillMaxHeight().background(Ok))
            }
            if (alipay > 0.001) {
                Box(Modifier.weight(alipay.toFloat()).fillMaxHeight().background(Violet))
            }
            if (repay > 0.001) {
                Box(Modifier.weight(repay.toFloat()).fillMaxHeight().background(Warn))
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            PayItem("现金", cash, Blue)
            PayItem("微信", wechat, Ok)
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            PayItem("支付宝", alipay, Violet)
            PayItem("收回欠款", repay, Warn)
        }
    }
}

@Composable
private fun PayItem(label: String, value: Double, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            "$label ¥${money2(value)}",
            fontSize = 11.sp,
            color = if (value > 0.001) Ink2 else Sub
        )
    }
}
