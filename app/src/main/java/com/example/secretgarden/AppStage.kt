package com.example.secretgarden

import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.LocalStageUpperLimbRenderModelManager
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode

/**
 * 唯一的 SpatialView：所有场景的根实体都挂在这里。
 * 点击统一交给 SceneDirector 分发；拖拽只认"拖拽笼"碰撞板，把位移（像素 → 米）交给 SceneDirector 平移场景。
 */
@Composable
fun AppStage() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val density = LocalDensity.current
    val converter = LocalPhysicalLengthConverter.current
    fun px2m(px: Float): Float = with(density) { converter.dpToLength(px.toDp(), LengthUnit.Meters) }
    // 清单里已声明显示真实的手；这里再设一次，避免被系统设置覆盖
    val limbs = LocalStageUpperLimbRenderModelManager.current
    LaunchedEffect(Unit) { runCatching { Log.i("AppStage", "real hands visible: ${limbs.setUpperLimbRenderMode(UpperLimbRenderMode.Visible)}") } }
    SpatialView(
        modifier = Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectSpatialTapGesture(context = ctx, targetedToEntity = TargetEntity.any()) { v ->
                    Log.i("SceneDirector", "tap ${v.targetEntity?.getName()}")
                    SceneDirector.onTap(v.targetEntity)
                }
            }
            .pointerInput(Unit) {
                detectSpatialDragGesture(context = ctx, targetedToEntity = TargetEntity.any { SceneDirector.isCage(it) }) { v ->
                    val d = v.dragAmount
                    SceneDirector.onDrag(px2m(d.x), -px2m(d.y), px2m(d.z))
                }
            },
        initial = { content, _ -> SceneDirector.start(app, content) },
    )
}
