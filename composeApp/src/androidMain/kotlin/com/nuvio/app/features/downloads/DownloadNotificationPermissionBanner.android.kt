package com.nuvio.app.features.downloads

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

@Composable
internal actual fun DownloadNotificationPermissionBanner(hasDownloads: Boolean) {
    val context = LocalContext.current
    fun authorized(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && listOf("downloads_live_status", "downloads_results").any { manager?.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE }) return false
        return true
    }
    var allowed by remember { mutableStateOf(authorized()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = authorized() }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { allowed = authorized() }
    val prefs = remember { context.getSharedPreferences("nuvio_download_live_notifications", android.content.Context.MODE_PRIVATE) }
    LaunchedEffect(hasDownloads) {
        if (hasDownloads && !allowed && Build.VERSION.SDK_INT >= 33 &&
            !prefs.getBoolean("permission_prompted", false) &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("permission_prompted", true).apply()
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    if (!allowed) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Download notifications are disabled", style = MaterialTheme.typography.bodyMedium)
            Text("Enable progress, completion and failure alerts.", style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = {
            if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("permission_prompted", false)) {
                prefs.edit().putBoolean("permission_prompted", true).apply()
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                settings.launch(intent)
            }
        }) { Text("Enable") }
    }
}
