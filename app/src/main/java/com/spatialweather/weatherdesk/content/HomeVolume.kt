package com.spatialweather.weatherdesk.content

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.TextFieldDefaults
import com.spatialweather.weatherdesk.weather.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Ink = Color.White
private val Muted = Color(0xFFD0E5F5)
private val Sky = Color(0xFF86E6FF)
private val LocalDayContrast = staticCompositionLocalOf { true }
private data class SearchRequest(val text: String, val revision: Int)

@Composable
fun HomeVolume(experience: WeatherExperienceState? = null) {
    val weather = experience?.weather
    val dayContrast = weather?.isDay != false && weather?.let {
        weatherKind(it.code) !in listOf(WeatherKind.RAIN, WeatherKind.STORM)
    } != false
    CompositionLocalProvider(LocalDayContrast provides dayContrast) { WeatherDeskContent(experience) }
}

@Composable
private fun WeatherDeskContent(experience: WeatherExperienceState?) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val repository = remember { WeatherRepository(context) }
    var city by remember { mutableStateOf(repository.selectedCity()) }
    var resetNotice by remember { mutableStateOf(repository.selectionWasReset) }
    var refresh by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf(WeatherResult(repository.cached(city), true, false)) }
    var loading by remember { mutableStateOf(true) }
    val citySearch = remember { CitySearchRepository(context) }
    var searchText by remember { mutableStateOf("") }
    var searchRequest by remember { mutableStateOf<SearchRequest?>(null) }
    var searchRevision by remember { mutableIntStateOf(0) }
    var showSearch by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var searchResult by remember { mutableStateOf(CitySearchResult(emptyList(), false)) }
    fun chooseCity(next: City) {
        repository.selectCity(next)
        city = next
        resetNotice = false
        showSearch = false
        searchRequest = null
        searching = false
    }
    fun submitSearch() {
        if (searchText.trim().length < 2) return
        focusManager.clearFocus()
        searchRequest = SearchRequest(searchText.trim(), ++searchRevision)
        showSearch = true
    }
    LaunchedEffect(searchRequest) {
        val request = searchRequest ?: return@LaunchedEffect
        searching = true
        searchResult = CitySearchResult(emptyList(), false)
        searchResult = citySearch.search(request.text)
        searching = false
    }

    LaunchedEffect(city.id, refresh) {
        repository.selectCity(city)
        loading = true
        result = WeatherResult(repository.cached(city), cached = true, failed = false)
        try {
            val fetched = withContext(Dispatchers.IO) { repository.fetch(city) }
            // LaunchedEffect cancellation prevents an old city request from updating this UI.
            result = fetched
            loading = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        }
    }
    val weather = result.weather?.takeIf { it.city.id == city.id }
    LaunchedEffect(weather, result.cached) {
        experience?.let { it.weather = weather; it.weatherCached = result.cached }
    }
    val emptyFailed = result.failed && !loading && weather == null
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    var forecastTop by remember { mutableIntStateOf(0) }
    Column(
        Modifier.size(1120.dp, 760.dp)
            .onSizeChanged { Log.i("WeatherDesk", "desk viewport pixels=${it.width}x${it.height}") }
            .verticalScroll(scrollState)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                WeatherText("空间天气台", fontSize = 38.sp, color = Ink)
                WeatherText("把此刻的天气，放在眼前", fontSize = 22.sp, color = Muted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { scope.launch { scrollState.animateScrollTo(forecastTop) } },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF233C56), contentColor = Ink)) {
                Text("未来五日", fontSize = 24.sp)
            }
            if (experience != null) Button(onClick = { experience.toggleMute() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF233C56), contentColor = Ink)) {
                Text(if (experience.muted) "雨声：静音" else "雨声：开启", fontSize = 24.sp)
            }
            Button(onClick = { refresh++ }, enabled = !loading,
                modifier = Modifier.semantics { contentDescription = "刷新天气" },
                colors = ButtonDefaults.buttonColors(containerColor = Sky, contentColor = Color(0xFF082B44))) {
                Text(if (loading) "更新中…" else "刷新天气", fontSize = 24.sp)
            }
            }
        }
        experience?.error?.let { WeatherText(it, fontSize = 16.sp, color = Muted) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            cities.take(3).forEach { candidate ->
                Button(onClick = { chooseCity(candidate) },
                    modifier = Modifier.semantics { selected = city.id == candidate.id; contentDescription = "切换到${candidate.name}" },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (city.id == candidate.id) Sky else Color(0xFF233C56),
                        contentColor = if (city.id == candidate.id) Color(0xFF082B44) else Ink)) {
                    Text(candidate.name, fontSize = 24.sp)
                }
            }
            TextField(value = searchText, onValueChange = {
                val next = it.take(40)
                if (next != searchText) {
                    searchText = next; searchRequest = null; searching = false; showSearch = false
                }
            }, modifier = Modifier.weight(1f).semantics { contentDescription = "城市搜索" },
                placeholder = { Text("搜索国内城市，如南京、厦门", fontSize = 22.sp) },
                textStyle = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Medium),
                singleLine = true,
                colors = TextFieldDefaults.textFieldColors(backgroundColor = Color(0xFF233C56),
                    focusedColor = Color(0xFF365976), textColor = Ink, placeholderColor = Muted),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitSearch() }))
            Button(onClick = { submitSearch() }, enabled = searchText.trim().length >= 2 && !searching,
                modifier = Modifier.semantics { contentDescription = "搜索城市" },
                colors = ButtonDefaults.buttonColors(containerColor = Sky, contentColor = Color(0xFF082B44))) {
                Text(if (searching) "搜索中…" else "搜索", fontSize = 24.sp)
            }
        }
        if (showSearch) {
            Column(Modifier.fillMaxWidth().height(438.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    WeatherText("搜索 “${searchRequest?.text ?: searchText}”", fontSize = 24.sp, color = Ink)
                    Button(onClick = { showSearch = false; searchRequest = null; searching = false },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF233C56), contentColor = Ink)) {
                        Text("返回天气")
                    }
                }
                when {
                    searching -> WeatherText("正在查找地点…", fontSize = 20.sp, color = Muted)
                    searchResult.failed -> WeatherText("暂时无法搜索城市，请重试", fontSize = 20.sp, color = Color(0xFFFFCE90))
                    searchResult.places.isEmpty() -> WeatherText("没有找到匹配地点，试试完整的城市或区县名称", fontSize = 20.sp, color = Muted)
                    else -> Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        searchResult.places.forEach { place ->
                            Button(onClick = { chooseCity(place) },
                                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "选择${administrativeLabel(place.name, place.region)}" },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF233C56), contentColor = Ink)) {
                                Text(administrativeLabel(place.name, place.region), fontSize = 24.sp)
                            }
                        }
                    }
                }
            }
        } else {
        Row(Modifier.fillMaxWidth().height(360.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().padding(24.dp),
                verticalArrangement = Arrangement.SpaceBetween) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        WeatherText(city.name, fontSize = 36.sp, color = Ink, maxLines = 1)
                        if (city.region.isNotBlank()) WeatherText(city.region, fontSize = 20.sp, color = Muted, maxLines = 1)
                    }
                    WeatherText(if (emptyFailed) "暂无数据" else if (weather == null) "等待天气" else if (weather.isDay) "白昼" else "夜间", fontSize = 22.sp, color = Muted)
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    WeatherText(weather?.let { temperature(it.temperature) } ?: "—", fontSize = 96.sp, color = Ink)
                    WeatherText(weather?.let { weatherLabel(it.code) } ?: if (emptyFailed) "天气暂不可用" else "正在获取天气", fontSize = 28.sp, color = Sky,
                        modifier = Modifier.padding(bottom = 18.dp))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Metric("体感", weather?.let { temperature(it.apparent) } ?: "—")
                    Metric("湿度", weather?.let { "${it.humidity}%" } ?: "—")
                    Metric("风速", weather?.let { wind(it.wind) } ?: "—")
                }
            }
            Box(Modifier.width(340.dp).fillMaxHeight()) {
                WeatherAtmosphereSummary(weather, experience, modifier = Modifier.fillMaxSize())
                WeatherText(if (emptyFailed) "天气暂不可用" else if (weather == null) "天气加载后显示立体状态" else "${weatherLabel(weather.code)} · ${if(weather.isDay) "日间" else "夜间"}",
                    fontSize = 16.sp, color = Muted, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
            }
        }
        Column(Modifier.onGloballyPositioned { forecastTop = it.positionInParent().y.toInt() }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                WeatherText("未来五日", fontSize = 32.sp, color = Ink)
                Button(onClick = { scope.launch { scrollState.animateScrollTo(0) } },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF233C56), contentColor = Ink)) {
                    Text("回到当前天气", fontSize = 22.sp)
                }
            }
            Row(Modifier.fillMaxWidth().onSizeChanged {
                Log.i("WeatherDesk", "five-day forecast pixels=${it.width}x${it.height}")
            }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
                repeat(5) { index ->
                    val day = weather?.days?.getOrNull(index)
                    Column(Modifier.weight(1f).heightIn(min = 172.dp).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        WeatherText(day?.let { if (it.date == today) "今天" else if (it.date == today.plusDays(1)) "明天" else it.date.format(DateTimeFormatter.ofPattern("M/d")) } ?: "—",
                            fontSize = 26.sp, color = Ink)
                        WeatherText(day?.let { weatherLabel(it.code) } ?: if (emptyFailed) "暂无预报" else "等待预报",
                            fontSize = 24.sp, color = Sky)
                        WeatherText(day?.let { "${temperature(it.high)} / ${temperature(it.low)}" } ?: "— / —",
                            fontSize = 26.sp, color = Ink)
                        WeatherText(day?.rainChance?.let { "降水概率 $it%" } ?: "降水概率 —", fontSize = 20.sp, color = Muted)
                    }
                }
            }
        }
        }
        val status = when {
            showSearch && (searching || searchResult.places.isEmpty()) -> "修改关键词后重新搜索，或返回当前天气"
            showSearch -> "选择匹配地点后查看天气和五日预报"
            resetNotice -> "原地点不是城市或区县，已恢复北京，请重新选择"
            loading && weather == null -> "正在获取${city.name}天气…"
            loading -> "正在更新 · 保存数据 ${weather?.dataTime?.replace('T', ' ')}"
            result.failed && weather == null -> "暂时无法连接天气服务，请点击刷新重试"
            result.failed -> "连接失败 · 保存数据 ${weather?.dataTime?.replace('T', ' ')}"
            else -> "天气数据时间 ${weather?.dataTime?.replace('T', ' ')}（北京时间）"
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            WeatherText(status, fontSize = 20.sp, color = if (result.failed || resetNotice) Color(0xFFFFCE90) else Muted,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            WeatherText("Open-Meteo · 模型天气预报", fontSize = 18.sp, color = Muted)
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        WeatherText(label, fontSize = 22.sp, color = Muted)
        WeatherText(value, fontSize = 28.sp, color = Ink)
    }
}

@Composable
internal fun WeatherText(text: String, fontSize: TextUnit, color: Color, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    val dayContrast = LocalDayContrast.current
    val foreground = if (dayContrast) when (color) {
        Ink -> Color(0xFF102C3E)
        Muted -> Color(0xFF284759)
        Sky -> Color(0xFF075B87)
        else -> color
    } else color
    val outline = if (dayContrast) Color.White else Color.Black
    val weight = FontWeight.Bold
    Box(modifier) {
        Text(text = text, fontSize = fontSize, color = outline,
            modifier = Modifier.clearAndSetSemantics { }, fontWeight = weight,
            maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            style = TextStyle(lineHeight = fontSize * 1.25f, drawStyle = Stroke(width = 2f)))
        Text(text = text, fontSize = fontSize, color = foreground, fontWeight = weight,
            maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            style = TextStyle(lineHeight = fontSize * 1.25f, shadow = Shadow(outline, Offset(0f, 1f), 2f)))
    }
}
