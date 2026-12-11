package com.example.secretgarden

import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultStage
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope

/** 整个体验只有一个 Stage（SDK 6.3.4 同时只能开一个），场景切换由 [SceneDirector] 在 Stage 内完成。 */
fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        DefaultStage {
            PicoTheme {
                AppStage()
            }
        }
    }
