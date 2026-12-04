package com.spatialweather.weatherdesk.weather

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class CitySearchResult(val places: List<City>, val failed: Boolean)

/** Province/city/county identity comes from the catalogue; geocoding only fills missing coordinates. */
class CitySearchRepository(private val context: Context) {
    suspend fun search(query: String): CitySearchResult = withContext(Dispatchers.IO) {
        val index = AdministrativeCatalog.load(context)
        val matched = index.search(query.trim().take(40))
        val matches = matched.places
        if (matches.isEmpty() && !matched.provinceScoped) return@withContext searchTaiwanAdministrativePlace(query)
        val ready = matches.filter { it.latitude != null && it.longitude != null }.map { it.asCity() }
        val pending = matches.filter { it.latitude == null || it.longitude == null }
        val limit = Semaphore(3)
        val resolved = withTimeoutOrNull(12_000) {
            coroutineScope { pending.map { p -> async { limit.withPermit { resolve(p, index) } } }.awaitAll() }
        }.orEmpty().filterNotNull()
        val byId = (ready + resolved).associateBy { it.id }
        val result = matches.mapNotNull { p -> byId.values.firstOrNull { city -> city.id == "cn${p.code}" ||
            (sameAdministrativeName(city.name, p.name) && city.id in cities.map { it.id }) } }
        Log.i("WeatherDesk", "administrative search ready results=${result.size} catalogueMatches=${matches.size}")
        CitySearchResult(result, matches.isNotEmpty() && result.isEmpty())
    }

    private suspend fun resolve(place: AdministrativePlace, index: AdministrativeIndex): City? {
        val names = listOf(place.name) + place.aliases.filter { it != place.name && it.any { c -> c.code in 0x3400..0x9FFF } }.take(1)
        for (name in names) {
            currentCoroutineContext().ensureActive()
            val connection = URL("https://geocoding-api.open-meteo.com/v1/search?name=" +
                URLEncoder.encode(name, "UTF-8") + "&count=20&language=zh&format=json").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 6000; connection.readTimeout = 6000
                check(connection.responseCode == 200)
                val bytes = connection.inputStream.use { it.readNBytes(524_288) }; check(bytes.size < 524_288)
                val rows = JSONObject(bytes.toString(Charsets.UTF_8)).optJSONArray("results") ?: continue
                val accepted = (0 until rows.length()).map { rows.getJSONObject(it) }.filter { row ->
                    acceptsAdministrativeCoordinate(place, row.getString("name"), row.optString("admin1"),
                        row.optString("country_code"), row.optString("feature_code"), row.optLong("population", 0), index.provinces)
                }
                // Ambiguous coordinates never become an arbitrarily selected first match.
                if (accepted.size == 1) {
                    val row = accepted.single()
                    return place.asCity(row.getDouble("latitude"), row.getDouble("longitude"))
                }
            } catch (e: Exception) {
                Log.w("WeatherDesk", "administrative coordinate lookup failed type=${e.javaClass.simpleName}")
            } finally { connection.disconnect() }
        }
        return null
    }

    // The mainland administrative snapshot does not contain Taiwan. Preserve city lookup
    // there with explicit jurisdiction/type checks instead of accepting all populated places.
    private suspend fun searchTaiwanAdministrativePlace(query: String): CitySearchResult {
        val names = listOf(query.trim(), query.trim() + "市").distinct()
        val result = mutableListOf<City>()
        var succeeded = false
        for (name in names) {
            currentCoroutineContext().ensureActive()
            val connection = URL("https://geocoding-api.open-meteo.com/v1/search?name=" +
                URLEncoder.encode(name, "UTF-8") + "&count=20&language=zh&format=json").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 6000; connection.readTimeout = 6000
                check(connection.responseCode == 200)
                val bytes = connection.inputStream.use { it.readNBytes(524_288) }; check(bytes.size < 524_288)
                succeeded = true
                val rows = JSONObject(bytes.toString(Charsets.UTF_8)).optJSONArray("results") ?: continue
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    if (row.optString("country_code") != "TW") continue
                    val feature = row.optString("feature_code")
                    val label = row.getString("name").replace("臺", "台").replace("縣", "县").replace("區", "区")
                    val administrative = feature in setOf("PPLC", "PPLA", "PPLA2", "PPLA3", "ADM2", "ADM3")
                    if (!administrative && !(feature == "PPL" && label.endsWith("市") && row.optLong("population") >= 50_000)) continue
                    result.add(City("twGeo${row.getLong("id")}", label, row.getDouble("latitude"), row.getDouble("longitude"), "台湾"))
                }
            } catch (e: Exception) {
                Log.w("WeatherDesk", "external administrative lookup failed type=${e.javaClass.simpleName}")
            } finally { connection.disconnect() }
        }
        return CitySearchResult(result.distinctBy { it.id }, !succeeded)
    }
}
