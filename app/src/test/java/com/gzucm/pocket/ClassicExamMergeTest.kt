package com.gzucm.pocket

import com.gzucm.pocket.core.ClassicExam
import com.gzucm.pocket.core.ClassicExamSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime

/**
 * 经典等级考期次云端化：远端 exams 与内置兜底的合并规则 + 合并后的 activeAt。
 * 纯 JVM（ClassicExam 只有 java.time）。
 */
class ClassicExamMergeTest {

    private val local2026 = ClassicExam.localSessions.last()

    private fun remote(
        id: String,
        periodName: String,
        opens: LocalDateTime,
        closes: LocalDateTime,
        url: String = ClassicExam.QUERY_URL,
    ) = ClassicExamSession(
        id = id,
        periodName = periodName,
        opensAt = opens,
        closesAt = closes,
        queryUrl = url,
        queryWindowText = "窗口",
    )

    /** 2027 上半年（只在云端的新期次） */
    private val remote2027 = remote(
        id = "2027H1",
        periodName = "2027年上半年",
        opens = LocalDateTime.of(2027, 6, 20, 16, 0),
        closes = LocalDateTime.of(2027, 7, 2, 10, 0),
    )

    @Test
    fun `没有远端配置时期次与行为完全不变`() {
        assertEquals(ClassicExam.localSessions, ClassicExam.mergedSessions(emptyList()))
        assertEquals("2026H2", ClassicExam.current.id)
        // 默认参数只用本地兜底（现有测试 / 调用方不受影响）
        val start2026 = Instant.parse("2026-12-22T08:00:00Z").toEpochMilli()
        assertEquals("2026H2", ClassicExam.activeAt(start2026)?.id)
        assertEquals("2026H2", ClassicExam.activeAt(start2026, ClassicExam.localSessions)?.id)
        // 2027 的窗口只有云端才知道，没远端时命中不了
        val start2027 = Instant.parse("2027-06-20T08:00:00Z").toEpochMilli()
        assertNull(ClassicExam.activeAt(start2027))
    }

    @Test
    fun `同 id 远端覆盖本地_位置不变`() {
        val override = remote(
            id = "2026H2",
            periodName = "2026年下半年（延后）",
            opens = LocalDateTime.of(2026, 12, 23, 16, 0),
            closes = LocalDateTime.of(2027, 1, 5, 10, 0),
        )
        val merged = ClassicExam.mergedSessions(listOf(override))
        assertEquals(ClassicExam.localSessions.size, merged.size)
        assertEquals("同 id 远端覆盖本地", override, merged.first { it.id == "2026H2" })
        assertEquals("位置不变（本地顺序保留）", 0, merged.indexOfFirst { it.id == "2026H2" })

        // 原开始时刻（12-22 16:00）按远端已被推迟 → 不命中；12-23 16:00 才命中
        val oldStart = Instant.parse("2026-12-22T08:00:00Z").toEpochMilli()
        assertNull(ClassicExam.activeAt(oldStart, merged))
        val newStart = Instant.parse("2026-12-23T08:00:00Z").toEpochMilli()
        assertEquals("2026H2", ClassicExam.activeAt(newStart, merged)?.id)
    }

    @Test
    fun `远端新期次追加_合并后 activeAt 可命中`() {
        val merged = ClassicExam.mergedSessions(listOf(remote2027))
        assertEquals(ClassicExam.localSessions.size + 1, merged.size)
        assertEquals("新期次追加在末尾", "2027H1", merged.last().id)
        assertEquals("2026H2", merged.first().id)

        val start2027 = Instant.parse("2027-06-20T08:00:00Z").toEpochMilli()   // 北京时间 16:00
        val end2027 = Instant.parse("2027-07-02T02:00:00Z").toEpochMilli()     // 北京时间 10:00

        assertNull("只用本地兜底时不知道 2027H1", ClassicExam.activeAt(start2027))
        assertEquals("合并后命中新期次", "2027H1", ClassicExam.activeAt(start2027, merged)?.id)
        assertEquals("2027H1", ClassicExam.activeAt(start2027, merged)?.id)
        assertEquals("2027H1", ClassicExam.activeAt(end2027 - 1, merged)?.id)
        assertNull("含起不含止：结束时刻不命中", ClassicExam.activeAt(end2027, merged))
        // 旧期次在合并列表里照常命中
        val start2026 = Instant.parse("2026-12-22T08:00:00Z").toEpochMilli()
        assertEquals("2026H2", ClassicExam.activeAt(start2026, merged)?.id)
        assertTrue(ClassicExam.isOpen(start2026, merged))
        assertTrue(!ClassicExam.isOpen(end2027, merged))
    }

    @Test
    fun `远端重复 id 以最后一条为准且不会重复追加`() {
        val first = remote2027.copy(periodName = "第一版")
        val second = remote2027.copy(periodName = "第二版")
        val merged = ClassicExam.mergedSessions(listOf(first, second))
        assertEquals(ClassicExam.localSessions.size + 1, merged.size)
        assertEquals("第二版", merged.last().periodName)
        assertEquals(1, merged.count { it.id == "2027H1" })
    }

    @Test
    fun `多处远端覆盖与追加混合`() {
        val override = remote2027.copy(id = "2026H2", periodName = "覆盖")
        val extra1 = remote2027
        val extra2 = remote2027.copy(id = "2027H2", periodName = "2027年下半年")
        val merged = ClassicExam.mergedSessions(listOf(override, extra1, extra2))
        assertEquals(listOf("2026H2", "2027H1", "2027H2"), merged.map { it.id })
        assertEquals("覆盖", merged[0].periodName)
    }
}
