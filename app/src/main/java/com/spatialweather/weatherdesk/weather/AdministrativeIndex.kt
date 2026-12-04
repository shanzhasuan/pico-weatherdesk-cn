package com.spatialweather.weatherdesk.weather

import java.util.Locale

data class AdministrativeProvince(val code: String, val name: String, val aliases: List<String>, val isCity: Boolean)
data class AdministrativePlace(
    val code: String, val name: String, val provinceCode: String, val province: String,
    val city: String, val level: Int, val provinceChoice: Boolean, val aliases: List<String>,
    val latitude: Double?, val longitude: Double?,
)
data class AdministrativeMatch(val places: List<AdministrativePlace>, val provinceScoped: Boolean)

/** Only official city/county records are searchable; provider populated places are not options. */
class AdministrativeIndex(val provinces: List<AdministrativeProvince>, entries: List<AdministrativePlace>) {
    val places = entries.filter { it.level in 1..3 && (it.level != 1 || it.provinceChoice) }

    fun search(query: String): AdministrativeMatch {
        val key = searchKey(query)
        provinces.firstOrNull { p -> p.aliases.any { searchKey(it) == key } }?.let { province ->
            return AdministrativeMatch(places.filter { it.provinceCode == province.code && it.provinceChoice }, true)
        }
        val prefixes = provinces.flatMap { p -> p.aliases.map { searchKey(it) to p } }.sortedByDescending { it.first.length }
        val qualifier = prefixes.firstOrNull { (prefix, _) -> key.startsWith(prefix) && key.length - prefix.length >= 2 }
        val name = qualifier?.let { key.removePrefix(it.first) } ?: key
        val pool = places.filter { qualifier == null || it.provinceCode == qualifier.second.code }
        val exact = pool.filter { it.aliases.any { alias -> searchKey(alias) == name } }
        val cityQualified = if (exact.isEmpty()) pool.filter { place ->
            place.city.isNotBlank() && listOf(place.city, place.city.removeSuffix("市")).any { city ->
                val prefix = searchKey(city)
                name.startsWith(prefix) && place.aliases.any { searchKey(it) == name.removePrefix(prefix) }
            }
        } else emptyList()
        val matches = if (exact.isNotEmpty()) exact else if (cityQualified.isNotEmpty()) cityQualified
            else pool.filter { it.aliases.any { alias -> searchKey(alias).startsWith(name) } }
        return AdministrativeMatch(matches.sortedWith(compareBy<AdministrativePlace> { it.level }.thenBy { it.code }), qualifier != null)
    }

    fun savedSelection(name: String, region: String): AdministrativePlace? {
        val candidates = places.filter { p -> p.aliases.any { searchKey(it) == searchKey(name) } &&
            provinces.first { it.code == p.provinceCode }.aliases.any { searchKey(region).contains(searchKey(it)) } }
        return candidates.sortedBy { it.level }.firstOrNull()
    }
}

fun searchKey(value: String): String = value.trim().lowercase(Locale.ROOT)
    .replace("臺", "台").replace("灣", "湾").replace("門", "门").replace("縣", "县").replace("區", "区")
    .replace(Regex("[\\s·・,，'’‘－/-]+"), "")

fun sameAdministrativeName(a: String, b: String): Boolean =
    searchKey(a).removeSuffix("市").removeSuffix("县").removeSuffix("区") ==
        searchKey(b).removeSuffix("市").removeSuffix("县").removeSuffix("区")

fun administrativeLabel(name: String, region: String): String =
    (region.split('·').map { it.trim() }.filter { it.isNotEmpty() } + name)
        .distinctBy { searchKey(it) }.joinToString("－")

fun acceptsAdministrativeCoordinate(
    place: AdministrativePlace, providerName: String, providerProvince: String,
    countryCode: String, featureCode: String, population: Long,
    provinces: List<AdministrativeProvince>,
): Boolean {
    if (countryCode !in listOf("CN", "HK", "MO", "TW")) return false
    val province = provinces.first { it.code == place.provinceCode }
    val special = (place.provinceCode == "810000" && countryCode == "HK") ||
        (place.provinceCode == "820000" && countryCode == "MO")
    if (!special && province.aliases.none { sameAdministrativeName(it, providerProvince) }) return false
    if (place.aliases.none { sameAdministrativeName(it, providerName) }) return false
    return featureCode in setOf("PPLC", "PPLA", "PPLA2", "PPLA3", "ADM2", "ADM3") ||
        (featureCode == "PPL" && place.provinceChoice && population >= 50_000)
}
