package com.gzucm.pocket.ui.grades

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import com.gzucm.pocket.ui.components.G3CornerShape
import com.gzucm.pocket.ui.components.micaPanel
import com.gzucm.pocket.ui.components.micaPanelColor
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gzucm.pocket.core.ClassicExam
import com.gzucm.pocket.core.ClassicExamSession
import com.gzucm.pocket.core.CourseGrade
import com.gzucm.pocket.core.FitnessGrade
import com.gzucm.pocket.core.LevelGrade
import com.gzucm.pocket.ui.components.CenterDialog
import com.gzucm.pocket.ui.components.DialogPrimaryButton
import com.gzucm.pocket.ui.components.DialogSecondaryButton
import com.gzucm.pocket.ui.components.Fmt
import com.gzucm.pocket.ui.components.LocalFloatingBarInset
import com.gzucm.pocket.ui.icons.AppIcons

internal enum class Tab(val label: String) {
    Course("课程成绩"), Level("考级"), Fitness("体测")
}

@Composable
fun GradesScreen(
    grades: List<CourseGrade>,
    levels: List<LevelGrade>,
    fitness: List<FitnessGrade>,
    loading: Boolean,
    progressDone: Int = 0,
    progressTotal: Int = 0,
    stage: String? = null,
    /** 上次成功抓取的时间戳，0 表示还没成功过 */
    updatedAt: Long = 0L,
    onRefresh: () -> Unit,
    /** 登录已失效：成绩空着不是「没有成绩」，是看不了 */
    needLogin: Boolean = false,
    onOpenLogin: () -> Unit = {},
    /**
     * 非空时在顶部显示「← 工作台」。
     *
     * 成绩原来是底部 Tab 之一，点一下直达、没有返回这回事；
     * 2026-11-21 收进工作台的一张卡片之后，它是从一个二级入口进去的，
     * 必须给一条明确的退路 —— 否则用户只能靠系统返回手势猜。
     */
    onBack: (() -> Unit)? = null,
    /** 「工作台默认打开成绩页」开关的当前值 */
    defaultOpenGrades: Boolean = false,
    onDefaultOpenChange: (Boolean) -> Unit = {},
    /**
     * 初始标签页索引：0=课程成绩 1=考级 2=体测。
     *
     * 用 Int 而不是 Tab：Tab 是 private enum，公开函数的参数不能用它
     * （编译报 "Function 'public' exposes its 'internal' parameter type"）。
     * 给截图测试切到体测页用，正常运行保持默认 0。
     */
    initialTabIndex: Int = 0,
    /**
     * 此刻正处于查询窗口内的「中医药经典能力等级考试」（窗口外 / 已过期传 null）。
     *
     * 默认 null：截图测试、预览这些老调用点不会突然多出横幅和弹窗。
     * 由 RootScreen 用 `ClassicExam.activeAt(now)` 现算后传进来 ——
     * 窗口期外为 null，横幅和弹窗都不出现。
     */
    examSession: ClassicExamSession? = null,
    /**
     * 本期是否已经点过「不再提醒」。
     *
     * **只决定要不要弹窗**，不影响考级页横幅：用户确认过「不再提醒」之后
     * 考级页顶部那条滚动横幅仍然保留，直到窗口关闭。
     */
    examDismissed: Boolean = false,
    /** 点横幅 / 弹窗主按钮「去查询」：打开内置浏览器查成绩（不记「不再提醒」） */
    onOpenExamQuery: () -> Unit = {},
    /** 弹窗次按钮「不再提醒」：记下本期 id，下次进成绩页不再弹 */
    onExamNeverRemind: () -> Unit = {},
) {
    var tab by remember { mutableStateOf(Tab.entries.getOrElse(initialTabIndex) { Tab.Course }) }

    /*
     * 弹窗「每次进入成绩页最多弹一次」。
     *
     * 初值按**期次 id** 算（remember(examSession?.id)）：
     *   · 进入成绩页时窗口已开着 → 初值 true（没点过不再提醒的话）立即弹；
     *   · 进入时还没到窗口 / 远端期次配置还没拉回来（examSession == null），
     *     之后云端配置到达、activeAt 算出非空 → id 从 null 变成 "2027H1"，
     *     remember 重新初始化，照样补弹一次（2026-12-23 云端化后必须处理这个时序）；
     *   · 同一期次内重组、加载状态变化不会重算；点遮罩 / 返回 / 两个按钮都只是把
     *     本地开关置 false，不写「不再提醒」；窗口关闭（id → null）自然复位；
     *   · 离开成绩页（切走 Tab 或退出成绩页）组合销毁，下次再进重新判定。
     */
    var examDialogOpen by remember(examSession?.id) {
        mutableStateOf(examSession != null && !examDismissed)
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        if (onBack != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, top = 6.dp)
                    .clip(G3CornerShape(10.dp))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.Icon(
                    com.gzucm.pocket.ui.icons.AppIcons.ArrowBack,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    "工作台",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                /*
                 * 「默认打开」开关放在这一行右边，不额外占高度。
                 *
                 * 只在从工作台进来时才出现（onBack != null）—— 老的一级 Tab 形态没有这个概念。
                 */
                Text(
                    "默认打开",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(2.dp))
                androidx.compose.material3.Switch(
                    checked = defaultOpenGrades,
                    onCheckedChange = onDefaultOpenChange,
                    modifier = Modifier
                        .scale(0.72f)
                        .padding(end = 0.dp),
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tab.entries.forEach { t ->
                val active = tab == t
                Box(
                    Modifier
                        .clip(G3CornerShape(9.dp))
                        .background(
                            if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            else Color.Transparent,
                        )
                        .border(
                            0.6.dp,
                            if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                            else MaterialTheme.colorScheme.outlineVariant,
                            G3CornerShape(9.dp),
                        )
                        .clickable { tab = t }
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                ) {
                    Text(
                        t.label,
                        fontSize = 12.5.sp,
                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            if (updatedAt > 0) {
                Text(
                    java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                        .format(java.util.Date(updatedAt)),
                    fontSize = 9.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                )
                Spacer(Modifier.width(4.dp))
            }
            Row(
                Modifier
                    .clip(G3CornerShape(8.dp))
                    .clickable(enabled = !loading) { onRefresh() }
                    .padding(horizontal = 7.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(11.dp), strokeWidth = 1.5.dp)
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    if (loading) "更新中" else "更新",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        /*
         * 考级页顶部滚动横幅：只要窗口开着就显示，与「不再提醒」无关。
         *
         * 放在这里而不是 LevelTab 里面：LevelTab 在考级成绩为空时直接 return
         * EmptyBox —— 而教务系统里通常压根没有这个国家考试的成绩，横幅必须
         * 在「暂无考级成绩」之上照样看得到。放在 when 之前也顺带盖住了
         * 「课程成绩还在加载」那一刻切到考级页的情形。
         */
        if (tab == Tab.Level && examSession != null) {
            ExamBanner(
                session = examSession,
                onClick = onOpenExamQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 8.dp),
            )
        }

        when {
            loading && grades.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        if (progressTotal > 0) {
                            Spacer(Modifier.height(14.dp))
                            Text(
                                "正在获取 $progressDone/$progressTotal",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (!stage.isNullOrBlank()) {
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    stage,
                                    fontSize = 10.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                )
                            }
                            // 与课表一致的细进度条
                            Spacer(Modifier.height(10.dp))
                            Box(
                                Modifier
                                    .width(120.dp)
                                    .height(3.dp)
                                    .clip(G3CornerShape(2.dp))
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)),
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(progressDone.toFloat() / progressTotal)
                                        .height(3.dp)
                                        .clip(G3CornerShape(2.dp))
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                            }
                        }
                    }
                }
            }

            tab == Tab.Course -> CourseTab(grades, needLogin, onOpenLogin)
            tab == Tab.Level -> LevelTab(levels, needLogin, onOpenLogin)
            else -> FitnessTab(fitness, needLogin, onOpenLogin)
        }
    }

    /*
     * 成绩页弹窗提醒。Dialog 自己是一个独立窗口，不受上面 Column 的布局约束。
     *
     * 三个出口的语义（2026-12-23 用户定稿）：
     *   · 点遮罩 / 返回键 → 只关弹窗，不写任何标记（本次进入不再弹，下次进来还会弹）
     *   · 主按钮「去查询」 → 关弹窗 + 内置浏览器打开官方查询页，同样不写标记
     *   · 次按钮「不再提醒」 → 关弹窗 + 记下本期 id；考级页横幅仍保留到窗口结束
     */
    if (examDialogOpen && examSession != null) {
        ExamReminderDialog(
            session = examSession,
            onDismiss = { examDialogOpen = false },
            onQuery = {
                examDialogOpen = false
                onOpenExamQuery()
            },
            onNeverRemind = {
                examDialogOpen = false
                onExamNeverRemind()
            },
        )
    }
}

/**
 * 经典等级考成绩已出：居中弹窗。
 *
 * 正文三行各司其职：
 *   1. 查询时间（主色加粗）—— 用户最先要确认的就是「现在还能不能查」
 *   2. 用户原话提醒（[ClassicExam.NOTICE_TEXT] 原样，别改字）—— 为什么这里查不到
 *   3. 官方补充（通过分数、关闭时间、保存报告单）—— 比时间字号再小一档
 */
@Composable
private fun ExamReminderDialog(
    session: ClassicExamSession,
    onDismiss: () -> Unit,
    onQuery: () -> Unit,
    onNeverRemind: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    CenterDialog(
        title = session.title,
        onDismiss = onDismiss,
        buttons = {
            DialogPrimaryButton("去查询", onClick = onQuery)
            DialogSecondaryButton("不再提醒", onClick = onNeverRemind)
        },
        body = {
            Text(
                session.timeText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = scheme.primary,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                ClassicExam.NOTICE_TEXT,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                color = scheme.onSurfaceVariant,
            )
            if (session.closingNote.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    session.closingNote,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }
        },
    )
}

/**
 * 考级页顶部滚动横幅（跑马灯）。
 *
 * 整条可点 → 打开查询页；窗口期外由调用方传 null 隐藏。
 * 一行高度：左侧一个主色提示点 + 中间跑马灯文案 + 右侧箭头，
 * 长文案靠 [basicMarquee] 循环滚动，不换行不挤压。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExamBanner(
    session: ClassicExamSession,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = G3CornerShape(11.dp)
    Row(
        modifier
            .clip(shape)
            .background(scheme.primary.copy(alpha = 0.12f))
            .border(0.6.dp, scheme.primary.copy(alpha = 0.35f), shape)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(scheme.primary),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            session.bannerText,
            modifier = Modifier
                .weight(1f)
                .basicMarquee(iterations = Int.MAX_VALUE),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = scheme.primary,
            maxLines = 1,
        )
        Spacer(Modifier.width(2.dp))
        Icon(
            AppIcons.ChevronRight,
            contentDescription = null,
            tint = scheme.primary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun CourseTab(
    grades: List<CourseGrade>,
    needLogin: Boolean = false,
    onOpenLogin: () -> Unit = {},
) {
    if (grades.isEmpty()) {
        EmptyBox("暂无成绩", needLogin, onOpenLogin)
        return
    }
    // 这三处原本每次重组都重算：分组排序、三个统计量。
    // 用 remember 挂在 grades 上，列表不变就不重算。
    val byTerm = remember(grades) {
        grades.groupBy { it.term }.toList().sortedByDescending { it.first }
    }
    // 排序结果单独缓存，避免 LazyColumn 每次重组重新排序
    val sortedByTerm = remember(grades) {
        byTerm.associate { (term, list) -> term to list.sortedByDescending { it.score } }
    }
    val summary = remember(grades) {
        // 绩点按「必修 + 限选」算（任选不计）；
        // 但「已修学分」显示全部及格学分，那是实打实修完的，不该被口径裁掉
        val (gpa, _) = com.gzucm.pocket.core.Gpa.weighted(grades)
        val passedCredit = grades.filter { it.passed }.sumOf { it.credit }
        val avgScore = if (grades.isNotEmpty()) grades.sumOf { it.score } / grades.size else 0.0
        Triple(passedCredit, gpa, avgScore)
    }
    // 哪张卡展开着：0=无 1=绩点折线 2=成绩柱状 3=学分构成
    var expanded by remember { mutableStateOf(0) }
    // 学分卡片看哪一面：false = 按课程大类（全部学分），true = 只看公选课的分类学分
    var publicOnly by remember { mutableStateOf(false) }
    val totalCredit = summary.first
    val weightedGpa = summary.second
    val avgScore = summary.third

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth >= 840.dp
    val hPad = if (wide) 32.dp else 18.dp

    /*
     * 宽屏：左列 40% 放指标卡 + 展开的图表 + 学分构成，右列单独滚动成绩列表。
     *
     * 这样右列可以长条滚下去翻各学期的课，左列那些「总览性质」的内容
     * 一直留在视野里 —— 翻到 2024 学期时还能看见加权绩点是多少。
     *
     * 两列各自 LazyColumn 独立滚动。外层套 verticalScroll 再镶 LazyColumn
     * 会因无限高度约束直接崩，所以分栏时不能有外层滚动。
     */
    if (wide) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            LazyColumn(
                Modifier.weight(0.4f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    top = 2.dp, bottom = LocalFloatingBarInset.current + 12.dp,
                ),
            ) {
                item(key = "summary") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        StatPill(
                            "加权绩点", Fmt.d2(weightedGpa), Modifier.weight(1f),
                            onClick = { expanded = if (expanded == 1) 0 else 1 },
                            selected = expanded == 1,
                        )
                        StatPill(
                            "平均分", Fmt.trim1(avgScore), Modifier.weight(1f),
                            onClick = { expanded = if (expanded == 2) 0 else 2 },
                            selected = expanded == 2,
                        )
                    }
                }
                item(key = "credit") {
                    StatPill(
                        "已修学分", Fmt.trim1(totalCredit), Modifier.fillMaxWidth(),
                        onClick = { expanded = if (expanded == 3) 0 else 3 },
                        selected = expanded == 3,
                    )
                }
                // 展开的内容放在指标卡下方，同一时间只开一个
                if (expanded == 1) {
                    item(key = "chart_gpa") { GpaTrendCard(grades) }
                }
                if (expanded == 2) {
                    item(key = "chart_score") { ScoreBarCard(grades) }
                }
                if (expanded == 3) {
                    item(key = "breakdown") {
                        Spacer(Modifier.height(10.dp))
                        CategoryBreakdown(grades, publicOnly) { publicOnly = it }
                    }
                }
            }

            LazyColumn(
                Modifier.weight(0.6f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    top = 2.dp, bottom = LocalFloatingBarInset.current + 12.dp,
                ),
            ) {
                byTerm.forEach { (term, list) ->
                    item(key = "h_$term") {
                        TermHeader(term, list)
                    }
                    itemsIndexed(
                        items = sortedByTerm[term].orEmpty(),
                        key = { i, g -> "$term|$i|${g.name}|${g.credit}" },
                    ) { _, g ->
                        GradeRow(g)
                    }
                    item(key = "s_$term") { Spacer(Modifier.height(14.dp)) }
                }
            }
        }
    } else {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = hPad, end = hPad, top = 2.dp,
                bottom = LocalFloatingBarInset.current + 12.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            item(key = "summary") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    StatPill(
                        "加权绩点", Fmt.d2(weightedGpa), Modifier.weight(1f),
                        onClick = { expanded = if (expanded == 1) 0 else 1 },
                        selected = expanded == 1,
                    )
                    StatPill(
                        "平均分", Fmt.trim1(avgScore), Modifier.weight(1f),
                        onClick = { expanded = if (expanded == 2) 0 else 2 },
                        selected = expanded == 2,
                    )
                    StatPill(
                        "已修学分", Fmt.trim1(totalCredit), Modifier.weight(1f),
                        onClick = { expanded = if (expanded == 3) 0 else 3 },
                        selected = expanded == 3,
                    )
                }

                if (expanded == 1) GpaTrendCard(grades)
                if (expanded == 2) ScoreBarCard(grades)
                if (expanded == 3) {
                    Spacer(Modifier.height(10.dp))
                    CategoryBreakdown(grades, publicOnly) { publicOnly = it }
                }
            }
            byTerm.forEach { (term, list) ->
                item(key = "h_$term") {
                    TermHeader(term, list)
                }
                itemsIndexed(
                    items = sortedByTerm[term].orEmpty(),
                    // 稳定的 key 让 LazyColumn 能复用 item，滚动时不重建；
                    // 带下标是因为同学期可能有同名同学分的课（重修/补考），重复 key 会崩
                    key = { i, g -> "$term|$i|${g.name}|${g.credit}" },
                ) { _, g ->
                    GradeRow(g)
                }
                item(key = "s_$term") { Spacer(Modifier.height(14.dp)) }
            }
        }
    }
    } // BoxWithConstraints
}

/**
 * 公选课每个模块要修满的学分。
 * 23 级铁涛班的培养计划是每类 4 学分；别的年级不一样，所以只拿它当进度条分母的
 * 下限，不拿它判定谁「修够了还是没修够」。
 */
private const val PUBLIC_ELECTIVE_FULL = 4.0

/** 公共选修课。教务里写作「公共选修课」，有的年级叫「通识选修」 */
private val CourseGrade.isPublicElective: Boolean
    get() = category.contains("公共选修") || category.contains("通识选修")

/**
 * 学分卡片，两种视角：
 * - 总学分：按课程大类（公共必修课 / 专业基础课 …）汇总，就是原来的样子；
 * - 公选：只看公共选修课，按教务的 `kcflmc`（美育类、科学技术与文明类 …）汇总。
 *
 * 分类名只有一部分课带值，没带的归「未分类」而不是丢掉 —— 丢掉的话
 * 各类加起来对不上总数，会让人以为漏算了几门。
 */
@Composable
private fun CategoryBreakdown(
    grades: List<CourseGrade>,
    publicOnly: Boolean = false,
    onToggle: (Boolean) -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    /*
     * 口径跟上面那张「已修学分」保持一致：只算及格的。
     * 挂了课学分没拿到，算进去会让各项加起来比卡片上的数字大，
     * 点开就对不上，反而让人怀疑哪里算错了。
     */
    val passed = remember(grades) { grades.filter { it.passed } }
    val grouped = remember(passed, publicOnly) {
        val list = if (publicOnly) passed.filter { it.isPublicElective } else passed
        list.groupBy {
            if (publicOnly) it.classify.ifBlank { "未分类" } else it.category.ifBlank { "其他" }
        }
            .mapValues { (_, v) -> v.sumOf { it.credit } }
            .toList()
            .sortedByDescending { it.second }
    }
    val courseCount = remember(passed, publicOnly) {
        if (publicOnly) passed.count { it.isPublicElective } else passed.size
    }
    val sum = remember(grouped) { grouped.sumOf { it.second } }
    /*
     * 进度条的分母。
     *
     * 总学分视角：按各类加起来的总量画，看的是「学分都花在哪了」。
     * 公选视角：按「每个模块 4 学分算满」画 —— 条填满就等于这个模块修够了，
     * 一眼能看出哪一类还差。要是有人某一类修到 5 分（真的会有人多选），
     * 分母就退到那一类的学分，免得进度条冲出格子。
     */
    val barMax = remember(grouped, publicOnly) {
        if (publicOnly) {
            maxOf(PUBLIC_ELECTIVE_FULL, grouped.maxOfOrNull { it.second } ?: 0.0)
        } else {
            sum
        }.coerceAtLeast(0.1)
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .micaPanel(14.dp)
            .padding(horizontal = 16.dp, vertical = 15.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (publicOnly) "公选学分" else "学分构成",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.weight(1f))
            ScopeChip("总学分", selected = !publicOnly) { onToggle(false) }
            Spacer(Modifier.width(4.dp))
            ScopeChip("公选", selected = publicOnly) { onToggle(true) }
        }
        Spacer(Modifier.height(if (publicOnly) 3.dp else 10.dp))
        if (publicOnly) {
            Text(
                if (courseCount == 0) "还没有公共选修课成绩"
                else "$courseCount 门 · 合计 ${formatCredit(sum)} 学分",
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
        }
        if (grouped.isEmpty() && !publicOnly) {
            Text("暂无成绩", fontSize = 12.sp, color = scheme.onSurfaceVariant)
        }
        grouped.forEach { (cat, credit) ->
            val ratio = (credit / barMax).toFloat()
            Column(Modifier.padding(vertical = 5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(cat, fontSize = 12.sp, color = scheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text(
                        formatCredit(credit),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.height(5.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(G3CornerShape(2.dp))
                        .background(scheme.outlineVariant.copy(alpha = 0.5f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(ratio)
                            .height(4.dp)
                            .clip(G3CornerShape(2.dp))
                            .background(scheme.primary.copy(alpha = 0.75f)),
                    )
                }
            }
        }
        // 各类别到底要修满多少，各年级培养计划不一样 —— 不猜、不判达标，只提醒去查
        if (publicOnly && courseCount > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                "公选学分需求请自行查培养计划",
                fontSize = 10.5.sp,
                color = scheme.onSurfaceVariant.copy(alpha = 0.6f),
            )
        }
    }
}

/** 卡片标题右侧的小切换块 */
@Composable
private fun ScopeChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text,
        fontSize = 11.sp,
        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        color = if (selected) scheme.primary else scheme.onSurfaceVariant,
        modifier = Modifier
            .clip(G3CornerShape(8.dp))
            .background(if (selected) scheme.primary.copy(alpha = 0.13f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
    )
}

@Composable
private fun TermHeader(term: String, list: List<CourseGrade>) {
    val gpa = remember(list) { com.gzucm.pocket.core.Gpa.weighted(list).first }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            term,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "${list.size} 门 · 绩点 ${Fmt.d2(gpa)}",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun GradeRow(g: CourseGrade) {
    val scheme = MaterialTheme.colorScheme
    // 格式化结果缓存：滚动时 LazyColumn 复用 item，不重复拼字符串
    val scoreText = remember(g.score) { Fmt.trim1(g.score) }
    val creditText = remember(g.credit) { Fmt.trim1(g.credit) }
    val gpaText = remember(g.gpa) { Fmt.d1(g.gpa) }
    val color = remember(g.score) {
        scoreColor(g.score, scheme.primary, scheme.error, scheme.onSurfaceVariant)
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(G3CornerShape(11.dp))
            .background(scheme.surface)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                g.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row {
                if (g.category.isNotBlank()) {
                    Text(
                        g.category,
                        fontSize = 10.5.sp,
                        color = scheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }
                if (g.credit > 0) {
                    Text(
                        "  ·  $creditText 学分",
                        fontSize = 10.5.sp,
                        color = scheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }
                if (g.gpa > 0) {
                    Text(
                        "  ·  绩点 $gpaText",
                        fontSize = 10.5.sp,
                        color = scheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }
            }
        }
        Text(
            scoreText,
            fontSize = 19.sp,
            fontWeight = FontWeight.Medium,
            color = color,
        )
    }
}

private fun formatCredit(v: Double): String = Fmt.trim1(v)

private fun formatScore(v: Double): String = Fmt.trim1(v)

private fun scoreColor(v: Double, primary: Color, error: Color, muted: Color): Color = when {
    v >= 90 -> primary
    v >= 60 -> Color(0xFF7FA8FF)
    else -> error
}


/**
 * 各学期加权绩点折线图。
 *
 * 量程固定上限 5、下限取「最低绩点 − 1」（不低于 0）：
 * 全都画在 0–4 的话，2.8–3.3 的起伏会被压成一条近乎水平的线，看不出趋势。
 * 按个人数据裁剪纵轴，变化才明显。
 *
 * 支持左右滑动选中某个学期，日期与数值显示在图上方（同电费折线图）。
 */
@Composable
private fun GpaTrendCard(grades: List<CourseGrade>) {
    val scheme = MaterialTheme.colorScheme
    val series = remember(grades) {
        grades.filter { it.passed }
            .groupBy { it.term }
            .toSortedMap()
            .map { (term, list) -> term to com.gzucm.pocket.core.Gpa.weighted(list).first }
    }
    var sel by remember(series) { mutableIntStateOf(-1) }
    val picked = series.getOrNull(sel)

    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .micaPanel(14.dp)
            .padding(horizontal = 12.dp, vertical = 14.dp),
    ) {
        // 顶部读数
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (picked != null) {
                Text(picked.first, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Text(
                    Fmt.d2(picked.second),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = scheme.primary,
                )
            } else {
                Text(
                    "各学期加权绩点",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "左右滑动查看",
                    fontSize = 9.5.sp,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.6f),
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        if (series.size < 2) {
            Text(
                "只有一个学期的数据，画不出趋势",
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant,
            )
            return@Column
        }

        // 量程跟着个人数据走：上限 = 最高 + 0.5，下限 = 最低 − 0.5（不低于 0）
        // 固定 0–5 或 0–4 都会把 2.8–3.3 这种起伏压平，看不出趋势
        val minGpa = series.minOf { it.second }
        val maxGpa = series.maxOf { it.second }
        val bottom = (minGpa - 0.5).coerceAtLeast(0.0)
        var top = maxGpa + 0.5
        // 全部学期一样高时给个最小跨度，避免除零把线画到画布外
        if (top - bottom < 0.2) top = bottom + 0.2

        Canvas(
            Modifier
                .fillMaxWidth()
                .height(150.dp)
                .pointerInput(series) {
                    // 与绘制保持一致：x = leftPad(8) + stepX * i，stepX = (w - 8 - 10) / (n - 1)
                    fun pick(x: Float, w: Int) {
                        if (series.size < 2 || w <= 0) return
                        val step = (w - 8f - 10f) / (series.size - 1)
                        if (step <= 0f) return
                        sel = ((x - 8f) / step).roundToInt().coerceIn(0, series.lastIndex)
                    }
                    detectHorizontalDragGestures(
                        onDragStart = { off -> pick(off.x, size.width) },
                        onHorizontalDrag = { ch, _ -> pick(ch.position.x, size.width); ch.consume() },
                    )
                }
                .pointerInput(series) {
                    detectTapGestures { off ->
                        if (series.size < 2) return@detectTapGestures
                        val step = (size.width - 8f - 10f) / (series.size - 1)
                        if (step <= 0f) return@detectTapGestures
                        val i = ((off.x - 8f) / step).roundToInt().coerceIn(0, series.lastIndex)
                        sel = if (sel == i) -1 else i
                    }
                },
        ) {
            val leftPad = 8f
            val rightPad = 10f
            val topPad = 10f
            val bottomPad = 8f
            val w = size.width - leftPad - rightPad
            val h = size.height - topPad - bottomPad
            val span = (top - bottom).toFloat()

            fun yOf(v: Double) = topPad + h - ((v - bottom).toFloat() / span * h)
            val stepX = w / (series.size - 1)

            // 4 条横向参考线
            for (i in 0..3) {
                val v = bottom + span * i / 3
                val y = yOf(v)
                drawLine(
                    color = scheme.onSurfaceVariant.copy(alpha = 0.12f),
                    start = Offset(leftPad, y), end = Offset(leftPad + w, y),
                    strokeWidth = 1f,
                )
            }

            val path = Path()
            series.forEachIndexed { i, (_, v) ->
                val x = leftPad + stepX * i
                val y = yOf(v)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, scheme.primary, style = Stroke(width = 2f))

            series.forEachIndexed { i, (_, v) ->
                drawCircle(scheme.primary, radius = 2.8f, center = Offset(leftPad + stepX * i, yOf(v)))
            }

            if (picked != null) {
                val x = leftPad + stepX * sel
                val y = yOf(picked.second)
                drawLine(
                    color = scheme.primary.copy(alpha = 0.45f),
                    start = Offset(x, topPad), end = Offset(x, topPad + h),
                    strokeWidth = 1.2f,
                )
                drawCircle(scheme.primary.copy(alpha = 0.18f), radius = 7f, center = Offset(x, y))
                drawCircle(scheme.primary, radius = 3.4f, center = Offset(x, y))
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            series.forEach { (term, _) ->
                Text(
                    term.removePrefix("20").replace("-20", "-"),
                    fontSize = 8.sp,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.6f),
                )
            }
        }
    }
}

/**
 * 每门课成绩的柱状图，从高到低排。
 *
 * 80 多门课挤一屏，柱子本身承担「分布」的职责，不标课程名；
 * 左右滑动选中某根柱子，课程名与分数显示在图上方。
 */
@Composable
private fun ScoreBarCard(grades: List<CourseGrade>) {
    val scheme = MaterialTheme.colorScheme
    val sorted = remember(grades) { grades.sortedByDescending { it.score } }
    var sel by remember(sorted) { mutableIntStateOf(-1) }
    val picked = sorted.getOrNull(sel)

    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .micaPanel(14.dp)
            .padding(horizontal = 12.dp, vertical = 14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (picked != null) {
                Text(
                    picked.name,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    Fmt.trim1(picked.score),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = scheme.primary,
                )
            } else {
                Text("每门课成绩 · 从高到低", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(
                    "左右滑动查看",
                    fontSize = 9.5.sp,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.6f),
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        Canvas(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .pointerInput(sorted) {
                    fun pick(x: Float, w: Int) {
                        if (sorted.isEmpty() || w <= 0) return
                        val slot = w.toFloat() / sorted.size
                        sel = (x / slot).toInt().coerceIn(0, sorted.lastIndex)
                    }
                    detectHorizontalDragGestures(
                        onDragStart = { off -> pick(off.x, size.width) },
                        onHorizontalDrag = { ch, _ -> pick(ch.position.x, size.width); ch.consume() },
                    )
                }
                .pointerInput(sorted) {
                    detectTapGestures { off ->
                        if (sorted.isEmpty()) return@detectTapGestures
                        val slot = size.width.toFloat() / sorted.size
                        val i = (off.x / slot).toInt().coerceIn(0, sorted.lastIndex)
                        sel = if (sel == i) -1 else i
                    }
                },
        ) {
            if (sorted.isEmpty()) return@Canvas
            val n = sorted.size
            val gap = 1.2f
            val barW = ((size.width - gap * (n - 1)) / n).coerceAtLeast(1f)
            val h = size.height

            sorted.forEachIndexed { i, g ->
                val ratio = (g.score / 100.0).coerceIn(0.0, 1.0).toFloat()
                val bh = h * ratio
                val x = i * (barW + gap)
                val alpha = if (sel == i) 1f else 0.35f + 0.45f * ratio
                drawRoundRect(
                    color = (if (g.score < 60) scheme.error else scheme.primary).copy(alpha = alpha),
                    topLeft = Offset(x, h - bh),
                    size = Size(barW, bh),
                    cornerRadius = CornerRadius(barW / 3f, barW / 3f),
                )
            }
            // 60 分线
            drawLine(
                color = scheme.onSurfaceVariant.copy(alpha = 0.22f),
                start = Offset(0f, h * 0.4f), end = Offset(size.width, h * 0.4f),
                strokeWidth = 1f,
            )
        }

        Spacer(Modifier.height(8.dp))
        val top1 = sorted.firstOrNull()
        val low1 = sorted.lastOrNull()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "最高 ${top1?.let { Fmt.trim1(it.score) } ?: "—"}",
                fontSize = 9.5.sp,
                color = scheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
            Text(
                "最低 ${low1?.let { Fmt.trim1(it.score) } ?: "—"}",
                fontSize = 9.5.sp,
                color = scheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}

/**
 * 统计卡片。
 *
 * 可点的那两个（加权绩点 / 平均分）加了一圈描边 + 点击涟漪，
 * 否则跟「已修学分」长得一样，没人知道能点。
 * 描边用 Material3 的 outline 语义色，选中时换成主色并加深。
 */
@Composable
private fun StatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    selected: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val clickable = if (onClick != null) {
        Modifier
            .clip(G3CornerShape(14.dp))
            .clickable(onClick = onClick)
    } else Modifier

    Column(
        modifier
            /*
             * ⚠️ 顺序：micaPanel 必须在 clickable **之前**。
             *
             * clickable 那一层自带 `clip(G3CornerShape(14.dp))`，而 clip 会裁剪
             * 后续所有绘制 —— 把带阴影的 micaPanel 放在它后面，阴影会被整圈裁掉，
             * 看起来就是"加了阴影但一点效果都没有"。阴影必须在裁剪层之外。
             *
             * 选中态用 lerp 把主色混进面板底色，而不是叠一层半透明 primary：
             * 半透明底会把面板后面的背景透上来，深色下失去 Mica 的提亮。
             *
             * 未选中态**不画 outlineVariant 描边**（2026-11-19 云母化）：
             * 边界交给阴影。选中态那 0.9dp 主色描边保留 —— 它是状态信号，不是装饰。
             */
            .micaPanel(
                14.dp,
                color = if (selected) {
                    androidx.compose.ui.graphics.lerp(micaPanelColor(), scheme.primary, 0.10f)
                } else {
                    micaPanelColor()
                },
            )
            .then(clickable)
            .then(
                if (selected) {
                    Modifier.border(
                        width = 0.9.dp,
                        color = scheme.primary.copy(alpha = 0.55f),
                        shape = G3CornerShape(14.dp),
                    )
                } else {
                    Modifier
                },
            )
            .padding(vertical = 13.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            value,
            fontSize = 21.sp,
            fontWeight = FontWeight.Medium,
            color = scheme.primary,
        )
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 10.5.sp, color = scheme.onSurfaceVariant)
            // 可点的小三角，进一步暗示能展开
            if (onClick != null) {
                Spacer(Modifier.width(2.dp))
                Text(
                    if (selected) "▴" else "▾",
                    fontSize = 8.sp,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
        }
    }
}

@Composable
private fun LevelTab(
    levels: List<LevelGrade>,
    needLogin: Boolean = false,
    onOpenLogin: () -> Unit = {},
    /**
     * 非空时在顶部显示「← 工作台」。
     *
     * 成绩原来是底部 Tab 之一，点一下直达、没有返回这回事；
     * 2026-11-21 收进工作台的一张卡片之后，它是从一个二级入口进去的，
     * 必须给一条明确的退路 —— 否则用户只能靠系统返回手势猜。
     */
    onBack: (() -> Unit)? = null,
    /** 「工作台默认打开成绩页」开关的当前值 */
    defaultOpenGrades: Boolean = false,
    onDefaultOpenChange: (Boolean) -> Unit = {},
) {
    if (levels.isEmpty()) {
        EmptyBox("暂无考级成绩", needLogin, onOpenLogin)
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 18.dp, end = 18.dp, top = 2.dp,
            bottom = LocalFloatingBarInset.current + 12.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        itemsIndexed(levels.reversed(), key = { i, l -> "$i|" + l.name + l.term + l.date }) { _, l ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(G3CornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        l.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (l.total > 0) formatScore(l.total) else l.level.ifBlank { "-" },
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    listOf(l.term, l.date, l.level).filter { it.isNotBlank() }.joinToString("  ·  "),
                    fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (l.parts.isNotEmpty()) {
                    Spacer(Modifier.height(9.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        l.parts.forEach { (k, v) ->
                            Column {
                                Text(
                                    k,
                                    fontSize = 9.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                )
                                Text(v, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FitnessTab(
    fitness: List<FitnessGrade>,
    needLogin: Boolean = false,
    onOpenLogin: () -> Unit = {},
    /**
     * 非空时在顶部显示「← 工作台」。
     *
     * 成绩原来是底部 Tab 之一，点一下直达、没有返回这回事；
     * 2026-11-21 收进工作台的一张卡片之后，它是从一个二级入口进去的，
     * 必须给一条明确的退路 —— 否则用户只能靠系统返回手势猜。
     */
    onBack: (() -> Unit)? = null,
    /** 「工作台默认打开成绩页」开关的当前值 */
    defaultOpenGrades: Boolean = false,
    onDefaultOpenChange: (Boolean) -> Unit = {},
) {
    if (fitness.isEmpty()) {
        EmptyBox("暂无体测成绩", needLogin, onOpenLogin)
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 18.dp, end = 18.dp, top = 2.dp,
            bottom = LocalFloatingBarInset.current + 12.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        itemsIndexed(fitness.reversed(), key = { i, f -> "$i|" + f.term + f.total }) { _, f ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(G3CornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        f.term.ifBlank { "体测" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (f.total.isNotBlank()) {
                        Text(
                            f.total,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (f.level.isNotBlank()) {
                        Spacer(Modifier.width(7.dp))
                        Box(
                            Modifier
                                .clip(G3CornerShape(6.dp))
                                .background(levelColor(f.level).copy(alpha = 0.18f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                f.level,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = levelColor(f.level),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                /*
                 * 体测项两列排布。
                 *
                 * 关键点：**项目名不要用 weight(1f) 撑满**。
                 *
                 * 之前写成 `Text(label, Modifier.weight(1f))` + 值 ——
                 * 标签被推到最左、值被推到最右。单看一项没问题，
                 * 但两列并排时，左项的值正好顶在右项的项目名上：
                 *     「身高        172体重        62.3」
                 * 手机和平板都这样，平板因为列更宽还更明显。
                 *
                 * 现在让标签和值紧挨着成组（中间只隔 6dp），
                 * 右列靠内边距拉开距离。视觉上一项是「一对数据」，
                 * 而不是被拉到两端的两个孤立文字。
                 */
                f.items.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        pair.forEachIndexed { col, item ->
                            Row(
                                Modifier
                                    .weight(1f)
                                    // 右列左侧留 20dp，两列之间才有明显分隔
                                    .padding(start = if (col == 0) 0.dp else 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    item.label,
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    item.value,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                                if (item.score.isNotBlank()) {
                                    Text(
                                        " (${item.score})",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private fun levelColor(level: String): Color = when {
    level.contains("优秀") -> Color(0xFF4ADE9B)
    level.contains("良好") -> Color(0xFF7FA8FF)
    level.contains("及格") -> Color(0xFFF5B454)
    level.contains("不及格") -> Color(0xFFFF8A72)
    else -> Color(0xFF9AA3AE)
}

@Composable
private fun EmptyBox(
    text: String,
    needLogin: Boolean = false,
    onOpenLogin: () -> Unit = {},
    /**
     * 非空时在顶部显示「← 工作台」。
     *
     * 成绩原来是底部 Tab 之一，点一下直达、没有返回这回事；
     * 2026-11-21 收进工作台的一张卡片之后，它是从一个二级入口进去的，
     * 必须给一条明确的退路 —— 否则用户只能靠系统返回手势猜。
     */
    onBack: (() -> Unit)? = null,
    /** 「工作台默认打开成绩页」开关的当前值 */
    defaultOpenGrades: Boolean = false,
    onDefaultOpenChange: (Boolean) -> Unit = {},
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (needLogin) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "登录状态掉了，去登录",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(G3CornerShape(9.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                        .clickable(onClick = onOpenLogin)
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                )
            }
        }
    }
}