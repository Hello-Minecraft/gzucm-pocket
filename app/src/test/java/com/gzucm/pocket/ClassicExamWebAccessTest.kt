package com.gzucm.pocket

import android.net.Uri
import com.gzucm.pocket.core.CampusAppKind
import com.gzucm.pocket.core.CampusApps
import com.gzucm.pocket.core.CampusDefaultCommon
import com.gzucm.pocket.core.ClassicExam
import com.gzucm.pocket.ui.workbench.isAllowedServiceHost
import com.gzucm.pocket.ui.workbench.isExamHost
import com.gzucm.pocket.ui.workbench.shouldBlockNavigation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 经典等级考：内置浏览器的域名白名单 + 工作台入口。
 *
 * 白名单是安全边界：只多放 tcmtest.org.cn / oumakspt.com 两家及其子域，
 * 仿冒域名（差一个点、多一段后缀）必须照样拦。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClassicExamWebAccessTest {

    private fun blocked(url: String): Boolean = shouldBlockNavigation(Uri.parse(url))

    @Test
    fun `考试认证相关域名放行`() {
        // 成绩查询登录页（https + 非标端口 9200）
        assertFalse(blocked(ClassicExam.QUERY_URL))
        // 考生服务平台导航页 / 其它子域
        assertFalse(blocked("https://zyjdbm.oumakspt.com:9200/examfrontM1/login/link.htm"))
        assertFalse(blocked("https://oumakspt.com/"))
        // 官网及子域
        assertFalse(blocked("https://www.tcmtest.org.cn/category/111"))
        assertFalse(blocked("https://tcmtest.org.cn/"))
        assertFalse(blocked("https://WWW.TCMTEST.ORG.CN/"))
        // 原校内规则不受影响
        assertFalse(blocked("https://gzucm.edu.cn/"))
        assertFalse(blocked("https://i.gzucm.edu.cn/portal/"))
        assertTrue(isExamHost("zyjdbm.oumakspt.com"))
        assertTrue(isAllowedServiceHost("www.tcmtest.org.cn"))
    }

    @Test
    fun `仿冒域名与非 http 一律拦截`() {
        // 仿冒 tcmtest：前缀粘连、后缀追加
        assertTrue(blocked("https://eviltcmtest.org.cn/"))
        assertTrue(blocked("https://tcmtest.org.cn.evil.com/"))
        assertTrue(blocked("https://tcmtest.org.cn.cn/"))
        // 仿冒 oumakspt：前缀粘连、换顶级域
        assertTrue(blocked("https://eviloumakspt.com/"))
        assertTrue(blocked("https://oumakspt.com.cn/"))
        assertTrue(blocked("https://oumakspt.com.evil.com/"))
        // 原规则仍生效
        assertTrue(blocked("http://notgzucm.edu.cn/"))
        assertTrue(blocked("https://evil-gzucm.edu.cn/"))
        // 其它域一律拦
        assertTrue(blocked("https://www.example.com/"))
        assertTrue(blocked("https://tcmtest.org/"))
        // 非 http/https 仍拦（intent://、wxwork://、tel: 交给 WebView 会白屏）
        assertTrue(blocked("intent://scan/#Intent;scheme=zxing;end"))
        assertTrue(blocked("wxwork://jump?target=workbench"))
        assertTrue(blocked("tel:10086"))
        // 没有主机名的畸形地址也拦
        assertTrue(blocked("https:///no-host"))
    }

    @Test
    fun `工作台有经典等级考入口且直达成绩查询页`() {
        val app = CampusApps.firstOrNull { it.id == "classicexam" }
        assertNotNull("工作台应有 classicexam 入口", app)
        app!!
        assertEquals("经典等级考", app.name)
        assertEquals("https://zyjdbm.oumakspt.com:9200/examfrontM1/score/initializeCX.htm", app.url)
        assertEquals(CampusAppKind.WEB, app.kind)
        assertFalse("内置 WebView 打开，不走外部浏览器", app.external)
        assertTrue("查询页没有 viewport meta，按桌面宽度渲染再缩放", app.desktopMode)
        assertFalse("不塞进默认常用", "classicexam" in CampusDefaultCommon)

        // 工作台搜索按名字 contains 匹配：「经典」「等级考」都能搜到
        assertTrue(CampusApps.any { it.name.contains("经典", ignoreCase = true) })
        assertTrue(CampusApps.any { it.name.contains("等级考", ignoreCase = true) })
        // 原有入口一条没少
        assertTrue(CampusApps.any { it.id == "library" })
        assertTrue(CampusApps.any { it.id == "hall" })
    }
}
