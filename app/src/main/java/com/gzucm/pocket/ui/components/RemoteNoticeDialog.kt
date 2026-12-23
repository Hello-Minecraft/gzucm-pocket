package com.gzucm.pocket.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gzucm.pocket.core.NoticeAction
import com.gzucm.pocket.core.NoticeItem
import com.gzucm.pocket.core.NoticeSeverity
import com.gzucm.pocket.core.NoticeTarget

/**
 * 云端通用通知的居中弹窗（`placement == "dialog"`）。
 *
 * 只负责画和把按钮点击回传给调用方（RootScreen），「关掉 / 执行动作 / 记不再提醒」
 * 这些状态变化都在 RootScreen + AppViewModel 里 —— 这里不碰存储、不碰导航。
 *
 * 按钮排布规则（都由配置的 `actions` 决定，不写死在代码里）：
 * - 非 DISMISS 动作排前面：第一个是主按钮（整宽填充），其余是次按钮；
 * - DISMISS 动作（「不再提醒」等）排后面，一律次按钮；`dismissible: false` 的
 *   通知在解析阶段就已经把 DISMISS 动作丢掉了，这里不用再判；
 * - 一个动作都没有 → 给一个「知道了」次按钮（= 只关本次，不写标记）。
 *
 * 点遮罩 / 返回键走 [onDismiss]（只关本次，同一次运行内不再弹，重启还会弹）。
 *
 * @param onAction 点了某个配置动作（由调用方决定执行并关闭 / 记不再提醒）
 * @param onDismiss 点遮罩 / 返回 / 默认「知道了」
 */
@Composable
fun RemoteNoticeDialog(
    notice: NoticeItem,
    onAction: (NoticeAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val openActions = notice.actions.filter { it.target !is NoticeTarget.Dismiss }
    val dismissActions = notice.actions.filter { it.target is NoticeTarget.Dismiss }

    CenterDialog(
        title = notice.title.ifBlank { "通知" },
        onDismiss = onDismiss,
        buttons = {
            var primaryUsed = false
            openActions.forEach { action ->
                if (!primaryUsed) {
                    DialogPrimaryButton(action.label, onClick = { onAction(action) })
                    primaryUsed = true
                } else {
                    DialogSecondaryButton(action.label, onClick = { onAction(action) })
                }
            }
            dismissActions.forEach { action ->
                DialogSecondaryButton(action.label, onClick = { onAction(action) })
            }
            if (openActions.isEmpty() && dismissActions.isEmpty()) {
                DialogSecondaryButton("知道了", onClick = onDismiss)
            }
        },
        body = {
            if (notice.body.isNotBlank()) {
                Text(
                    notice.body,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    // severity 只影响配色：warn 用错误色，info 用常规次要文字色
                    color = if (notice.severity == NoticeSeverity.WARN) scheme.error
                    else scheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(2.dp))
            }
        },
    )
}
