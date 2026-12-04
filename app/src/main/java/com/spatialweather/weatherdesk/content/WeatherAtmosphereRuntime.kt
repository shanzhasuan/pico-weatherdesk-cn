package com.spatialweather.weatherdesk.content

import android.content.Context
import android.util.Log
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.audio.AudioResourceConfig
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.particle.ParticleFloatVaryingProperty
import com.pico.spatial.core.ecs.resource.AssetBundle
import com.pico.spatial.core.ecs.resource.AudioResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.ecs.timeline.TimelinePlayerController
import com.spatialweather.weatherdesk.weather.WeatherVisualState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.ceil
import kotlin.math.sqrt

/** Runtime controls only; geometry, cloud animation and particle shape belong to the Editor. */
class WeatherAtmosphereRuntime private constructor(val root: Entity, val sceneKey: String,
    private val manifestScope: Entity, private val contract: JSONObject) : AutoCloseable {
    private fun entity(key: String): Entity {
        var current = manifestScope
        contract.getJSONObject("paths").getString(key).trim('/').split('/').forEach { name ->
            val matches = current.getChildren().filter { it.getName() == name }
            require(matches.size == 1) { "Weather scope mismatch: $key / $name (${matches.size})" }
            current = matches.single()
        }
        return current
    }
    private fun subtree(entity: Entity): List<Entity> = buildList {
        fun visit(e: Entity) { add(e); e.getChildren().forEach(::visit) }
        visit(entity)
    }
    private val sun = entity("sun")
    private val moon = entity("moon")
    private val baseClouds = entity("cloudBase")
    private val stormClouds = entity("cloudStorm")
    private fun banks(group: Entity, key: String): List<Entity> {
        val names = contract.getJSONArray(key)
        return (0 until names.length()).map { index ->
            val name = names.getString(index)
            val matches = group.getChildren().filter { it.getName() == name }
            require(matches.size == 1) { "Weather cloud bank mismatch: $name" }
            matches.single()
        }
    }
    private val baseBanks = banks(baseClouds, "baseCloudNames")
    private val extraBanks = banks(stormClouds, "stormCloudNames")
    private val rain = entity("rain")
    private val cloudMotion = entity("cloudMotion")
    private val skyMaterials = subtree(entity("sky")).flatMap { node ->
        node.components.get<ModelComponent>()?.materials?.filterIsInstance<UnlitMaterial>() ?: emptyList()
    }.distinct().map { it to it.getBaseColor() }
    private val unlitCloudMaterials = subtree(entity("clouds")).flatMap { node ->
        node.components.get<ModelComponent>()?.materials?.filterIsInstance<UnlitMaterial>() ?: emptyList()
    }.distinct().map { it to it.getBaseColor() }
    private val lights = subtree(root).mapNotNull { it.components.get<DirectionalLightComponent>() }.map {
        it.color = Color4(1f, .84f, .58f, 1f)
        it to maxOf(it.intensity, 4000f)
    }
    private val environment = subtree(root).mapNotNull { it.components.get<StageEnvironmentLightingComponent>() }.map { it to it.intensityExponent }
    private val particles = subtree(rain).mapNotNull { it.components.get<ParticleComponent>() }.map { it to it.birthRateFull.value }
    private val timelinePlayers = mutableListOf<TimelinePlayerController>()
    private var audio: AudioResource? = null
    private var audioPlayer: AudioPlayerController? = null
    private val audioEntity = Entity().apply { components.set(AmbientAudioComponent(volume = 0f)) }
    @Volatile private var desired: WeatherVisualState? = null
    @Volatile private var muted = true
    @Volatile private var foreground = false
    private var applied: WeatherVisualState? = null
    private var daylight = 1f
    private var skyTint = Color4(1f, 1f, 1f, 1f)
    private var cloudTint = Color4(1f, 1f, 1f, 1f)
    private var started = false
    private var closed = false
    private var audioWasPlaying = false
    private var playbackCheckRemaining = 0f
    private var rainDrainRemaining = 0f
    private var frameObserved = false
    private var cloudStartAttempts = 0
    private var cloudRetryRemaining = 0f
    private var sunPositionedForDesk = false

    /** Keep the complete solar glare outside the dashboard in its initial viewing frame. */
    fun positionSunForDesk(head: Vector3, facing: Quat) {
        if (closed || sunPositionedForDesk) return
        val authored = contract.getJSONArray("sunAuthorPosition")
        val target = Vector3(-19f, 17f, -30f)
        val shift = facing.rotateVector(Vector3(target.x - authored.getDouble(0).toFloat(),
            target.y - authored.getDouble(1).toFloat(), target.z - authored.getDouble(2).toFloat()))
        sun.components.get<TransformComponent>()?.apply {
            setPosition(Vector3(head.x + shift.x, head.y + shift.y, head.z + shift.z))
            setQuaternion(facing)
        }
        val length = sqrt(target.x * target.x + target.y * target.y + target.z * target.z)
        val nx = -target.x / length
        val ny = -target.y / length
        val nz = -target.z / length
        val qw = 1f + ny
        val qLength = sqrt(nz * nz + nx * nx + qw * qw)
        entity("sunCorona").components.get<TransformComponent>()?.setQuaternion(
            Quat(nz / qLength, 0f, -nx / qLength, qw / qLength))
        sunPositionedForDesk = true
        Log.i("WeatherDesk", "sun positioned outside dashboard initial viewing frame")
    }

    init {
        val legacyGround = entity("ground")
        val groundWasEnabled = legacyGround.enabled
        legacyGround.enabled = false
        Log.i("WeatherDesk", "legacy ground disabled previous=$groundWasEnabled current=${legacyGround.enabled}")
        root.addChild(audioEntity)
        require(lights.isNotEmpty()) { "Weather scene has no daylight light" }
        require(particles.isNotEmpty()) { "Weather scene has no rain emitter" }
        require(skyMaterials.isNotEmpty()) { "Weather sky needs the verified Unlit baseColor contract" }
        require(root.findTimelineEntity(includeDisabled = true).any { it.id == cloudMotion.id }) { "Cloud motion entry is not a loaded Timeline" }
    }

    fun setWeather(visual: WeatherVisualState, mute: Boolean) {
        desired = visual
        muted = mute
        applyWeather(visual)
        if (started) updateAudio()
    }
    fun setForeground(value: Boolean) {
        foreground = value
        if (!closed) {
            if (value && timelinePlayers.none { it.valid }) {
                cloudStartAttempts = 0
                cloudRetryRemaining = 0f
            }
            timelinePlayers.forEach { if (value && it.isPaused()) it.resume() else if (!value && it.isPlaying()) it.pause() }
            particles.forEach { (particle, _) -> particle.isEmitting = value && desired?.rain == true }
            updateAudio()
        }
    }
    fun start() {
        if (started || closed) return
        started = true
        // Use the verified direct cloud cycle. Nested Editor references are not reliable after reload.
        // RainPlayback remains stopped because the application controls particle emission.
        tryStartCloudMotion()
        desired?.let { visual ->
            daylight = visual.daylight
            skyTint = targetSkyTint(visual)
            cloudTint = targetCloudTint(visual)
            applyWeather(visual)
            applyLighting()
        }
        if (!foreground) timelinePlayers.forEach { it.pause() }
        try {
            audio = AudioResource.load("weatherRain", "asset://Audio/rain.wav", config = AudioResourceConfig("", loopEnable = true, randomStart = false))
            audioPlayer = audioEntity.prepareAudio(audio!!)
            require(audioPlayer?.valid == true) { "Rain audio controller is invalid" }
            Log.i("WeatherDesk", "rain audio prepared loop=true source=Audio/rain.wav")
            updateAudio()
        } catch (e: Exception) { Log.e("WeatherDesk", "rain audio unavailable", e) }
        Log.i("WeatherDesk", "weather desk atmosphere ready on active Stage scene=$sceneKey")
    }
    private fun tryStartCloudMotion() {
        cloudStartAttempts++
        cloudRetryRemaining = 2f
        val player = cloudMotion.playTimeline()
        if (!player.valid) {
            player.close()
            Log.w("WeatherDesk", "cloud motion not ready on active Stage attempt=$cloudStartAttempts")
            return
        }
        timelinePlayers.add(player)
        Log.i("WeatherDesk", "cloud motion playing=${player.isPlaying()} entry=${cloudMotion.getName()}")
    }
    private fun applyWeather(visual: WeatherVisualState) {
        if (applied == visual) return
        sun.enabled = visual.sun
        moon.enabled = visual.moon
        baseClouds.enabled = visual.clouds
        stormClouds.enabled = visual.clouds && (visual.rain || visual.cloudCover > .65f)
        val baseCount = if (visual.rain) baseBanks.size else ceil((visual.cloudCover * 1.4f).coerceAtMost(1f) * baseBanks.size).toInt()
        val extraCount = if (visual.rain) extraBanks.size else ceil(((visual.cloudCover - .6f) / .4f).coerceIn(0f, 1f) * extraBanks.size).toInt()
        baseBanks.forEachIndexed { index, bank -> bank.enabled = index < baseCount }
        extraBanks.forEachIndexed { index, bank -> bank.enabled = index < extraCount }
        if (visual.rain) {
            rain.enabled = true
            rainDrainRemaining = 0f
        } else if (applied?.rain == true) {
            // Stop births now; let the already emitted one-second rain particles finish falling.
            rainDrainRemaining = 1.2f
        } else if (rainDrainRemaining <= 0f) {
            rain.enabled = false
        }
        particles.forEach { (particle, authoredRate) ->
            particle.isEmitting = foreground && visual.rain
            particle.birthRateFull = ParticleFloatVaryingProperty(value = authoredRate * visual.rainAmount)
        }
        applied = visual
        Log.i("WeatherDesk", "weather mode sun=${visual.sun} moon=${visual.moon} clouds=${visual.cloudCover} rain=${visual.rainAmount}")
    }
    private fun updateAudio() {
        val play = foreground && started && desired?.rain == true && !muted
        audioEntity.components.get<AmbientAudioComponent>()?.volume = if (play) .45f * (desired?.rainAmount ?: 0f) else 0f
        val controller = audioPlayer ?: return
        if (play && !controller.isPlaying()) controller.play()
        else if (!play && controller.isPlaying()) controller.stop()
        if (audioWasPlaying != play) {
            audioWasPlaying = play
            Log.i("WeatherDesk", "rain audio playing=${controller.isPlaying()} foreground=$foreground muted=$muted")
        }
    }
    fun update(context: SceneUpdateContext) {
        if (closed || !foreground || root.scene != context.scene) return
        if (!started) start()
        if (!frameObserved) {
            frameObserved = true
            Log.i("WeatherDesk", "weather frame update bound to active Stage")
        }
        val visual = desired ?: return
        cloudRetryRemaining -= context.deltaTime.coerceAtLeast(0f)
        if (timelinePlayers.none { it.valid } && cloudStartAttempts < 3 && cloudRetryRemaining <= 0f) {
            timelinePlayers.forEach { it.close() }
            timelinePlayers.clear()
            tryStartCloudMotion()
        }
        if (!visual.rain && rainDrainRemaining > 0f) {
            rainDrainRemaining -= context.deltaTime.coerceAtLeast(0f)
            if (rainDrainRemaining <= 0f) rain.enabled = false
        }
        playbackCheckRemaining -= context.deltaTime.coerceAtLeast(0f)
        if (playbackCheckRemaining <= 0f) {
            playbackCheckRemaining = .5f
            timelinePlayers.forEach { player ->
                if (player.valid && player.isComplete()) {
                    player.play()
                    Log.i("WeatherDesk", "cloud motion cycle replayed")
                }
            }
        }
        val blend = min(1f, context.deltaTime.coerceAtLeast(0f) * 2f)
        daylight += (visual.daylight - daylight) * blend
        val targetTint = targetSkyTint(visual)
        skyTint = Color4(skyTint.red + (targetTint.red - skyTint.red) * blend,
            skyTint.green + (targetTint.green - skyTint.green) * blend,
            skyTint.blue + (targetTint.blue - skyTint.blue) * blend, 1f)
        val targetCloud = targetCloudTint(visual)
        cloudTint = Color4(cloudTint.red + (targetCloud.red - cloudTint.red) * blend,
            cloudTint.green + (targetCloud.green - cloudTint.green) * blend,
            cloudTint.blue + (targetCloud.blue - cloudTint.blue) * blend, 1f)
        applyLighting()
    }
    private fun targetSkyTint(visual: WeatherVisualState): Color4 = when {
            visual.night -> Color4(.028f, .04f, .085f, 1f)
            visual.rain -> Color4(.35f, .40f, .46f, 1f)
            visual.clouds && visual.sun -> Color4(.90f, .93f, .96f, 1f)
            visual.clouds -> Color4(.68f, .73f, .80f, 1f)
            else -> Color4(1f, .98f, .92f, 1f)
    }
    private fun applyLighting() {
        skyMaterials.forEach { (material, authoredColor) -> material.setBaseColor(authoredColor * skyTint) }
        unlitCloudMaterials.forEach { (material, authoredColor) -> material.setBaseColor(authoredColor * cloudTint) }
        lights.forEach { (light, authoredLux) -> light.intensity = authoredLux * daylight }
        environment.forEach { (light, authoredExponent) -> light.intensityExponent = (authoredExponent + ln(daylight.coerceAtLeast(.01f)) / ln(2f)).coerceIn(-24f, 24f) }
    }
    private fun targetCloudTint(visual: WeatherVisualState): Color4 = when {
        visual.night -> Color4(.09f, .12f, .17f, 1f)
        visual.rain -> Color4(.45f, .50f, .58f, 1f)
        else -> Color4(.88f, .92f, 1f, 1f)
    }
    override fun close() {
        if (closed) return
        closed = true
        foreground = false
        audioPlayer?.let { if (it.valid) it.stop(); it.close() }
        audioPlayer = null
        audio?.close(); audio = null
        timelinePlayers.forEach { if (it.valid) it.stop(); it.close() }
        timelinePlayers.clear()
        root.destroy()
    }
    companion object {
        suspend fun load(context: Context): WeatherAtmosphereRuntime {
            val contract = withContext(Dispatchers.IO) { context.assets.open("weather-atmosphere-runtime.json").bufferedReader().use { JSONObject(it.readText()) } }
            val key = contract.getString("runtimeSceneKey")
            val bundle = withContext(Dispatchers.IO) { AssetBundle.load("asset://WeatherAtmosphere.bundle") }
            var loaded: Entity? = null
            try {
                val root = Entity.loadSuspend(modelName = key, bundle = bundle)
                loaded = root
                val names = contract.getJSONArray("topLevelNames").let { array -> (0 until array.length()).map { array.getString(it) } }
                require(names.size == contract.getInt("rootCount") && names.distinct().size == names.size) { "Invalid weather manifest roots" }
                val children = root.getChildren()
                require(children.size == 1) { "Unknown weather loaded hierarchy: children=${children.size}" }
                val manifestScope = children.single()
                require(manifestScope.getChildren().map { it.getName() }.sorted() == names.sorted()) { "Weather manifest scope does not match loaded hierarchy" }
                Log.i("WeatherDesk", "weather bundle scope verified key=$key roots=${names.joinToString()}")
                return WeatherAtmosphereRuntime(root, key, manifestScope, contract)
            } catch (e: Exception) { loaded?.destroy(); throw e }
            finally { bundle.close() }
        }
    }
}

class WeatherAtmosphereSystem : com.pico.spatial.core.ecs.System() {
    override fun update(context: SceneUpdateContext) { active?.update(context) }
    companion object { @Volatile var active: WeatherAtmosphereRuntime? = null }
}
