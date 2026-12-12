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
        if (!HandPermission.granted(this)) {
            Log.i("HandPermission", "requesting")
            requestPermissions(arrayOf(HandPermission.NAME), 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        HandPermission.answered = true
        Log.i("HandPermission", "answered granted=${HandPermission.granted(this)}")
    }
}

object HandPermission {
    const val NAME = "com.picovr.permission.HAND_TRACKING"
    /** 用户已在弹窗里做出选择（允许或拒绝） */
    @Volatile var answered = false
    fun granted(ctx: Context) = ctx.checkSelfPermission(NAME) == PackageManager.PERMISSION_GRANTED
}
