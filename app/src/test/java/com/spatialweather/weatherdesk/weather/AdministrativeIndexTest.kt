package com.spatialweather.weatherdesk.weather

import org.junit.Assert.*
import org.junit.Test

class AdministrativeIndexTest {
    private val provinces = listOf(
        AdministrativeProvince("410000", "河南省", listOf("河南省", "河南"), false),
        AdministrativeProvince("110000", "北京市", listOf("北京市", "北京"), true),
        AdministrativeProvince("210000", "辽宁省", listOf("辽宁省", "辽宁"), false),
        AdministrativeProvince("630000", "青海省", listOf("青海省", "青海"), false),
    )
    private fun place(code: String, name: String, province: String, level: Int, listed: Boolean,
        aliases: List<String> = listOf(name)) = AdministrativePlace(code, name, province,
        provinces.first { it.code == province }.name, "", level, listed, aliases, 34.7, 113.6)
    private val zhengzhou = place("410100", "郑州市", "410000", 2, true, listOf("郑州市", "郑州"))
    private val beijing = place("110000", "北京市", "110000", 1, true, listOf("北京市", "北京"))
    private val index = AdministrativeIndex(provinces, listOf(zhengzhou,
        place("419001", "济源市", "410000", 3, true), beijing,
        place("110105", "朝阳区", "110000", 3, true, listOf("朝阳区", "朝阳")),
        place("211300", "朝阳市", "210000", 2, true, listOf("朝阳市", "朝阳")),
        place("632324", "河南蒙古族自治县", "630000", 3, false),
        place("410105", "金水区", "410000", 3, false, listOf("金水区", "金水")).copy(city = "郑州市"),
        place("village", "河南", "110000", 4, false)))

    @Test fun provinceSearchNeverIncludesSameNamedVillageInAnotherProvince() {
        for (query in listOf("河南", "河南省")) {
            val result = index.search(query)
            assertTrue(result.provinceScoped)
            assertEquals(listOf("郑州市", "济源市"), result.places.map { it.name })
            assertTrue(result.places.all { it.provinceCode == "410000" })
        }
    }
    @Test fun municipalitySearchReturnsTheCityAndQualifiedDistrictRemainsSearchable() {
        assertTrue(index.search("北京").places.all { it.provinceCode == "110000" })
        assertEquals(setOf("北京市", "朝阳区"), index.search("北京").places.map { it.name }.toSet())
        assertEquals(listOf("110105"), index.search("北京市朝阳区").places.map { it.code })
        assertEquals(setOf("110105", "211300"), index.search("朝阳").places.map { it.code }.toSet())
    }
    @Test fun qualifiedProvinceSearchCannotCrossProvinceBoundaries() {
        assertEquals(listOf("郑州市"), index.search("河南郑州").places.map { it.name })
        assertTrue(index.search("河南北京市").places.isEmpty())
        assertEquals(listOf("郑州市"), index.search("河南省-郑州市").places.map { it.name })
        assertEquals(listOf("金水区"), index.search("河南省－郑州市－金水区").places.map { it.name })
        assertEquals(listOf("河南蒙古族自治县"), index.search("青海河南蒙古族自治县").places.map { it.name })
    }
    @Test fun oldIncorrectSelectionAndVillageCoordinatesAreRejected() {
        assertNull(index.savedSelection("河南", "北京市"))
        assertFalse(acceptsAdministrativeCoordinate(zhengzhou, "河南", "北京市", "CN", "PPL", 0, provinces))
        assertFalse(acceptsAdministrativeCoordinate(zhengzhou, "郑州", "河南", "CN", "PPLA4", 0, provinces))
        assertFalse(acceptsAdministrativeCoordinate(zhengzhou, "郑州", "河南", "CN", "PPL", 0, provinces))
        assertTrue(acceptsAdministrativeCoordinate(zhengzhou, "郑州", "河南", "CN", "PPLA", 6_650_532, provinces))
        assertFalse(acceptsAdministrativeCoordinate(beijing, "北京", "重庆市", "CN", "PPLC", 18_960_744, provinces))
    }
    @Test fun resultLabelsStartWithProvinceThenCityAndDistrict() {
        assertEquals("河南省－驻马店市", administrativeLabel("驻马店市", "河南省"))
        assertEquals("河南省－驻马店市－驿城区", administrativeLabel("驿城区", "河南省 · 驻马店市"))
        assertEquals("北京市－朝阳区", administrativeLabel("朝阳区", "北京市"))
        assertEquals("北京市", administrativeLabel("北京市", ""))
    }
}
