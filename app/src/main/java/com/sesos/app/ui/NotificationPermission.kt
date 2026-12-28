package com.sesos.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.sesos.app.DownloadCenter
import com.sesos.app.Status
import kotlinx.coroutines.flow.first

/** Asks for POST_NOTIFICATIONS once, when the first download appears. */
@Composable
fun NotificationPermissionPrompt(onDenied: () -> Unit) {
    if (Build.VERSION.SDK_INT < 33) return
    val ctx = LocalContext.current
    val denied by rememberUpdatedState(onDenied)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (!ok) denied() }
    LaunchedEffect(Unit) {
        val prefs = ctx.getSharedPreferences("sesos_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("notif_asked", false)) return@LaunchedEffect
        if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return@LaunchedEffect
        DownloadCenter.items.first { list -> list.any { it.status == Status.QUEUED || it.status == Status.RUNNING } }
        if (prefs.getBoolean("notif_asked", false)) return@LaunchedEffect
        prefs.edit().putBoolean("notif_asked", true).apply()
        ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
