package com.gzucm.pocket.ui.power

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gzucm.pocket.core.PowerInfo
import com.gzucm.pocket.ui.components.CenterDialog
import com.gzucm.pocket.ui.components.DialogPrimaryButton
import com.gzucm.pocket.ui.components.DialogSecondaryButton

/**
 * 为什么这次同步后要提示「去微信小程序绑定宿舍」。
 *
 * 2026-12-23 致辉定稿：同步结束后**没拿到有效余额**，或者**余额是 0 度**，
 * 先弹一个居中小对话框说明可能是宿舍还没在小程序里绑定，再引导去 4 步教程。
 *
 * 判断规则抽成纯函数，方便单测：
 *   · info == null / 解析失败            → UNKNOWN
 *   · balanceKnown = false（解析不到数字）→ UNKNOWN
 *   · balanceKnown = true 且 balance == 0 → ZERO
 *   · 其他（含真实欠费负数）              → 不需要提示
 *
 * 注意：**负数不是异常**，欠费必须按真实余额正常保存和显示，不能走到这里。
 */
enum class PowerBindReason {
    /** 彻底没查到（失败 / 解析不到数字） */
    UNKNOWN,

    /** 查到了，但余额是 0.0 度 —— 一律按可疑未绑定处理 */
    ZERO,
}

object PowerBindPrompt {

    /** 这次同步结果要不要弹绑定指引；不需要时返回 null */
    fun reasonFor(info: PowerInfo?): PowerBindReason? = when {
        info == null -> PowerBindReason.UNKNOWN
        !info.balanceKnown -> PowerBindReason.UNKNOWN
        info.balance == 0.0 -> PowerBindReason.ZERO
        else -> null
    }
}

/**
 * 「没查到电费 / 电费为 0 度」的居中提示。
 *
 * 按钮：
 *   · 查看绑定方法 → 关闭本弹窗、打开 [RebindGuideSheet] 的 4 步教程
 *   · 知道了       → 只关弹窗
 */
@Composable
fun PowerBindDialog(
    reason: PowerBindReason,
    onOpenGuide: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val isZero = reason == PowerBindReason.ZERO
    CenterDialog(
        title = if (isZero) "电费显示为 0 度" else "没查到电费",
        onDismiss = onDismiss,
        buttons = {
            DialogPrimaryButton("查看绑定方法", onOpenGuide)
            DialogSecondaryButton("知道了", onDismiss)
        },
    ) {
        Text(
            if (isZero) {
                "这次同步查到的余额是 0 度。可能是宿舍还没在微信小程序「广州中医药大学一卡通」里绑定 —— " +
                    "只选了宿舍、没点「交费」的话，绑定不会生效。"
            } else {
                "这次同步没查到电费余额。可能是宿舍还没在微信小程序「广州中医药大学一卡通」里绑定 —— " +
                    "只选了宿舍、没点「交费」的话，绑定不会生效。"
            },
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = scheme.onSurface,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            if (isZero) {
                "如果确实刚用完电，忽略即可；不确定的话点「查看绑定方法」照着做一遍。"
            } else {
                "如果已经绑好，可以在小程序电费页把「交费」再点一遍，回来重新同步。"
            },
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = scheme.onSurfaceVariant,
        )
    }
}
