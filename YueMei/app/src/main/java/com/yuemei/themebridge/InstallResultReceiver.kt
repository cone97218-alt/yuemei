package com.yuemei.themebridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** 系统安装器（PackageInstaller 会话）回传的安装状态。 */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // 系统不会自己弹确认框：把 EXTRA_INTENT 里的安装确认界面拉起来
            val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            val ok = confirm != null && runCatching {
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (!ok) {
                UpdateInstallBus.dispatch(status, NO_UI_MARK)
                return
            }
        }
        UpdateInstallBus.dispatch(status, message)
    }

    companion object {
        /** 安装确认界面拉不起来时附带的标记，让 ViewModel 改走 FileProvider 方式。 */
        const val NO_UI_MARK = "__no_install_ui__"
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
