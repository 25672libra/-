package app.yuliang.core.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveBrandGuideTest {

    @Test
    fun detectsChineseRomsAndFallbackAccurately() {
        assertEquals(DeviceBrand.XIAOMI, KeepAliveBrandGuide.detectBrand("Xiaomi", "Redmi"))
        assertEquals(DeviceBrand.XIAOMI, KeepAliveBrandGuide.detectBrand("Xiaomi", "POCO"))
        assertEquals(DeviceBrand.HUAWEI, KeepAliveBrandGuide.detectBrand("HUAWEI", "HUAWEI"))
        assertEquals(DeviceBrand.HONOR, KeepAliveBrandGuide.detectBrand("HONOR", "HONOR"))
        // 早期部分荣耀设备 manufacturer 为 HUAWEI、brand 为 HONOR，必须优先归类为 HONOR
        assertEquals(DeviceBrand.HONOR, KeepAliveBrandGuide.detectBrand("HUAWEI", "HONOR"))
        assertEquals(DeviceBrand.OPPO, KeepAliveBrandGuide.detectBrand("OPPO", "OPPO"))
        assertEquals(DeviceBrand.OPPO, KeepAliveBrandGuide.detectBrand("OnePlus", "OnePlus"))
        assertEquals(DeviceBrand.OPPO, KeepAliveBrandGuide.detectBrand("realme", "realme"))
        assertEquals(DeviceBrand.VIVO, KeepAliveBrandGuide.detectBrand("vivo", "iQOO"))
        assertEquals(DeviceBrand.OTHER, KeepAliveBrandGuide.detectBrand("Google", "google"))
        assertEquals(DeviceBrand.OTHER, KeepAliveBrandGuide.detectBrand("samsung", "samsung"))
    }

    @Test
    fun everyBrandProfileHasCompleteStepsAndMajorBrandsIncludeAutoStartAndBattery() {
        val allBrands = KeepAliveBrandGuide.allSelectableBrands()
        assertEquals(DeviceBrand.entries.size, allBrands.size)

        for (brand in allBrands) {
            val profile = KeepAliveBrandGuide.profileFor(brand)
            assertEquals(brand, profile.brand)
            assertTrue(profile.displayName.isNotBlank())
            assertTrue(profile.summary.isNotBlank())
            assertTrue(profile.steps.size >= 3)
            val ids = profile.steps.map { it.id }
            assertEquals(ids.size, ids.toSet().size)
            assertTrue(profile.steps.all { it.title.isNotBlank() && it.detail.isNotBlank() })
        }

        for (oem in listOf(DeviceBrand.XIAOMI, DeviceBrand.HUAWEI, DeviceBrand.HONOR, DeviceBrand.OPPO, DeviceBrand.VIVO)) {
            val actions = KeepAliveBrandGuide.profileFor(oem).steps.map { it.actionType }.toSet()
            assertTrue("$oem should guide AUTO_START", KeepAliveActionType.AUTO_START in actions)
            assertTrue("$oem should guide BATTERY_OPTIMIZATION", KeepAliveActionType.BATTERY_OPTIMIZATION in actions)
        }
        assertFalse(
            KeepAliveBrandGuide.profileFor(DeviceBrand.OTHER).steps.any { it.actionType == KeepAliveActionType.AUTO_START },
        )
    }
}
