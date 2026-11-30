package app.yuliang.core

import org.junit.Assert.assertEquals
import org.junit.Test

class DomainSmokeTest {
    @Test
    fun domainConstantsAreConsistent() {
        assertEquals("yuliang", DomainInfo.APP_ID)
        assertEquals("CNY", DomainInfo.CURRENCY_CNY)
        assertEquals(1, DomainInfo.SCHEMA_VERSION)
    }
}
