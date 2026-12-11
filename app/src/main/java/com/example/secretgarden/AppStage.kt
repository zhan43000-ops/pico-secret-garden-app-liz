package com.example.secretgarden

import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture

/** 唯一的 SpatialView：所有场景的根实体都挂在这里，点击统一交给 SceneDirector 分发。 */
@Composable
fun AppStage() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    SpatialView(
        modifier = Modifier.fillMaxSize().pointerInput(Unit) {
            detectSpatialTapGesture(context = ctx, targetedToEntity = TargetEntity.any()) { v ->
                Log.i("SceneDirector", "tap ${v.targetEntity?.getName()}")
                SceneDirector.onTap(v.targetEntity)
            }
        },
        initial = { content, _ -> SceneDirector.start(app, content) },
    )
}
