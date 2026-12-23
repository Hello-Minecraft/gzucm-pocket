package com.gzucm.pocket.ui.power

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import com.gzucm.pocket.ui.components.G3CornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import com.gzucm.pocket.ui.adaptive.AdaptiveSheet
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 换宿舍怎么办。
 *
 * 为什么不在 App 里做：实测一卡通页面在 WebView 里点不动支付。
 * 绑定房间的最后一步要走微信支付（一分钱验证），WebView 里点支付按钮没反应，
 * 流程卡在那里，房间永远绑不上。这不是参数问题，是微信支付在 WebView 里的限制。
 *
 * 所以这里只做「说清楚去哪做、做完怎么回来」。不去猜小程序的具体菜单路径 ——
 * 猜错了反而让人更困惑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RebindGuideSheet(
    onDismiss: () -> Unit,
    /**
     * 显隐。由调用方传真实状态、**外层不要再包 if**。
     *
     * 包 if 的话组件第一次进组合时 visible 就已经是 true，
     * AnimatedVisibility 认为「初始就可见」，进入动画不播、
     * 退场时整棵子树被直接摘掉 —— 面板会「啪」地出现，
     * 平板侧栏完全没有滑动效果。
     */
    visible: Boolean = true,
    /**
     * 标题。默认是「换宿舍了怎么办」；从「没查到电费 / 0 度」的绑定提示进来时
     * 调用方可以换成「在小程序里绑定宿舍」—— 步骤和注意点完全一样。
     */
    heading: String = "换宿舍了怎么办",
    /** 开头那句说明；null 用默认的改绑说明 */
    intro: String? = null,
    /** 平板侧栏 / 面板标题，默认沿用「换宿舍怎么办」 */
    paneTitle: String = "换宿舍怎么办",
) {
    val scheme = MaterialTheme.colorScheme
    AdaptiveSheet(
        visible = visible,
        onDismiss = onDismiss,
        paneTitle = paneTitle,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                heading,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                intro ?: ("改绑宿舍只能在小程序里完成 —— 最后一步要点「交费」，" +
                    "在 App 的浏览器里点不动支付"),
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                color = scheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(20.dp))

            Step(
                1, "在微信里打开一卡通小程序",
                "搜「广州中医药大学一卡通」，进电费。",
            )
            Step(
                2, "重新绑定宿舍",
                "校区、楼栋、宿舍号都要选对，缺一个都查不到电。",
            )
            Step(
                3, "充值一个小金额",
                /*
                 * 措辞按致辉 2026-11-01 的实际经历改过。
                 *
                 * 原来的写法是「可以不用真的付款 —— 进付款页再退出来就行」，
                 * 说得太绝对：学校那边是**点了交费才算完成绑定**，
                 * 不点就一直绑在旧宿舍上。至于是不是必须付成功，
                 * 实测进到付款页就能绑上，但别把话说死 ——
                 * 万一哪天学校改成必须付成功，用户会以为是我们骗他。
                 */
                "要点进「交费」走一遍，房间才会绑上。" +
                    "只选宿舍不点交费的话，还是绑在旧宿舍上。",
            )
            Step(
                4, "回 App 点「更新」",
                "电费页点一下「更新」。房间号会立刻换成新的；" +
                    "余额要是还显示旧数字，说明这次没读成功，再点一次或晚点再看。",
            )

            Spacer(Modifier.height(8.dp))

            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(G3CornerShape(12.dp))
                    .background(scheme.tertiary.copy(alpha = 0.12f))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                Text(
                    "小程序里显示已绑对、但 App 还是 0 度：多半是只选了宿舍没点交费，" +
                        "回去把交费点一遍就能绑上。",
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                    color = scheme.tertiary,
                )
            }

            Spacer(Modifier.height(20.dp))

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(G3CornerShape(12.dp))
                    .background(scheme.primary)
                    .clickable(onClick = onDismiss)
                    .padding(vertical = 13.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    "知道了",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = scheme.onPrimary,
                )
            }
        }
    }
}

/** 带序号的一步 */
@Composable
private fun Step(index: Int, title: String, body: String) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.padding(bottom = 16.dp)) {
        Box(
            Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(scheme.primary.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$index",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = scheme.primary,
            )
        }
        Spacer(Modifier.width(11.dp))
        Column {
            Text(
                title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = scheme.onSurface,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                body,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}