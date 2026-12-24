package com.yuemei.themebridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** 系统安装器（PackageInstaller 会话）回传的安装结果。 */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        UpdateInstallBus.dispatch(status, message)
    }
}

/** 把安装结果从广播接收器转给 ViewModel。 */
object UpdateInstallBus {
    private val _events = MutableSharedFlow<Pair<Int, String?>>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()

    fun dispatch(status: Int, message: String?) {
        _events.tryEmit(status to message)
    }
}
