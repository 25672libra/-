package app.yuliang.android

import app.yuliang.core.DomainInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class AppSmokeTest {
    @Test
    fun appLinksToCoreDomain() {
        assertEquals("yuliang", DomainInfo.APP_ID)
    }
}
