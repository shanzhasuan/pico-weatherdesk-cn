package com.spatialweather.weatherdesk.content

import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Quat
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
import com.pico.spatial.ui.foundation.dsl.registerSystem
import com.pico.spatial.ui.foundation.dsl.unregisterSystem
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.spatialweather.weatherdesk.weather.WeatherExperienceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.cos

/** One default weather desk: the searchable dashboard and its atmosphere share a Stage. */
@Composable
fun WeatherDeskStage(state: WeatherExperienceState) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var runtime by remember { mutableStateOf<WeatherAtmosphereRuntime?>(null) }
    var placement by remember { mutableStateOf<Pair<Entity, Entity>?>(null) }
    var placementComplete by remember { mutableStateOf(false) }
    var placementAttempt by remember { mutableIntStateOf(0) }
    var initialView by remember { mutableStateOf<Pair<Vector3, Quat>?>(null) }
    SideEffect {
        runtime?.setWeather(state.visual, state.muted)
        initialView?.let { (head, facing) -> runtime?.positionSunForDesk(head, facing) }
    }
    LaunchedEffect(state.weather) {
        state.weather?.let {
            Log.i("WeatherDesk", "desk weather synchronized city=${it.city.id} code=${it.code} day=${it.isDay} cached=${state.weatherCached}")
        }
    }
    LaunchedEffect(placement, placementAttempt) {
        val (anchor, dashboard) = placement ?: return@LaunchedEffect
        if (placementComplete || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        val tracking = HMDTrackingProvider()
        val tracked = try {
            tracking.start()
            withTimeoutOrNull(5000L) { tracking.dataFlow.first() }
        } finally { tracking.stop() }
        val pose = tracked?.hmdPose ?: return@LaunchedEffect
        val head = anchor.convertPositionFrom(pose.position, null)
        val headRotation = anchor.convertRotationFrom(pose.rotation, null)
        val forward = headRotation.rotateVector(Vector3(0f, 0f, -1f))
        val yaw = atan2(-forward.x, -forward.z)
        val facing = Quat(0f, sin(yaw / 2f), 0f, cos(yaw / 2f))
        val offset = facing.rotateVector(Vector3(0f, -.08f, -1.25f))
        val position = Vector3(head.x + offset.x, head.y + offset.y, head.z + offset.z)
        dashboard.components.get<TransformComponent>()?.apply {
            setPosition(position)
            setQuaternion(facing)
        }
        placementComplete = true
        initialView = head to facing
        Log.i("WeatherDesk", "desk positioned once on active Stage head=$head panel=$position")
    }
    DisposableEffect(lifecycle) {
        registerSystem<WeatherAtmosphereSystem>()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    runtime?.setForeground(true)
                    if (!placementComplete) placementAttempt++
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> runtime?.setForeground(false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            WeatherAtmosphereSystem.active = null
            unregisterSystem<WeatherAtmosphereSystem>()
            runtime?.close()
            runtime = null
        }
    }
    SpatialView(modifier = Modifier.fillMaxSize(), attachments = {
        AttachmentPanel(id = "weather-desk-dashboard") { HomeVolume(state) }
    }, initial = { content, attachments ->
        val dashboardAnchor = Entity()
        content.addEntity(dashboardAnchor)
        attachments.entity("weather-desk-dashboard")?.let { dashboard ->
            dashboardAnchor.addChild(dashboard)
            // The fallback renders immediately; place once when the first active HMD pose arrives.
            dashboard.components.get<TransformComponent>()?.apply {
                setPosition(Vector3(0f, 1.65f, -1.8f))
                setScaleVector(Vector3(1.30f, 1.30f, 1.30f))
            }
            dashboard.components.set(AccessibilityComponent(label = "空间天气台", value = "城市搜索、天气详情和动态天气设置").apply { isAccessibilityElement = true })
            content.setAccessibilityActions(entity = dashboard, semanticId = "weather.desk.dashboard") { }
            placement = dashboardAnchor to dashboard
        }
        state.preparing = true
        try {
            val atmosphere = WeatherAtmosphereRuntime.load(context)
            runtime = atmosphere
            content.addEntity(atmosphere.root)
            WeatherAtmosphereSystem.active = atmosphere
            atmosphere.setWeather(state.visual, state.muted)
            atmosphere.setForeground(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
            state.error = null
            Log.i("WeatherDesk", "weather desk atmosphere loaded source=SpatialEditor scene=${atmosphere.sceneKey} automatic=true")
        } catch (e: CancellationException) {
            WeatherAtmosphereSystem.active = null
            runtime?.close()
            runtime = null
            throw e
        } catch (e: Exception) {
            WeatherAtmosphereSystem.active = null
            runtime?.close()
            runtime = null
            state.error = "动态天气暂时加载失败，城市查询仍可使用"
            Log.e("WeatherDesk", "weather desk atmosphere failed", e)
        } finally { state.preparing = false }
    })
}
