package com.example.secretgarden.platform

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

class LaunchActivity : SpatialLaunchActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 双手引导需要手部追踪；这是运行时权限，首次启动弹窗申请
        // 第二章要知道真实房间的地面和墙在哪里，需要空间数据权限；拒绝也能玩，花只会长在地面上
        val debug = java.io.File(getExternalFilesDir(null), "autoplay").exists()      // 自动演示时不弹空间数据授权
        val need = listOfNotNull(HandPermission.NAME, HandPermission.SPATIAL.takeIf { !debug }).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isNotEmpty()) {
            Log.i("HandPermission", "requesting $need")
            requestPermissions(need.toTypedArray(), 1)
        } else HandPermission.answered = true
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        HandPermission.answered = true
        Log.i("HandPermission", "answered granted=${HandPermission.granted(this)}")
    }
}

object HandPermission {
    const val NAME = "com.picovr.permission.HAND_TRACKING"
    const val SPATIAL = "com.picovr.permission.SPATIAL_DATA"
    fun spatial(ctx: Context) = ctx.checkSelfPermission(SPATIAL) == PackageManager.PERMISSION_GRANTED
    /** 用户已在弹窗里做出选择（允许或拒绝） */
    @Volatile var answered = false
    fun granted(ctx: Context) = ctx.checkSelfPermission(NAME) == PackageManager.PERMISSION_GRANTED
}
