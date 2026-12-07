package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.InternetSubtitlePlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AutomaticSubtitleSettings(isTablet: Boolean) {
    val settings by NuvioEnhancedSettingsRepository.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    var configure by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    Column {
        SettingsSwitchRow("Automatically fetch English subtitles", "Search in the background when no usable English track exists. Requires a configured provider; never replaces your manual selection.", settings.autoEnglishSubtitles, isTablet = isTablet, onCheckedChange = NuvioEnhancedSettingsRepository::setAutoEnglishSubtitles)
        SettingsSwitchRow("Strict subtitle matching", "Only exact release/hash matches load automatically. When off, exact-title/episode results with uncertain releases may also appear as manual suggestions.", settings.strictInternetSubtitles, isTablet = isTablet, onCheckedChange = NuvioEnhancedSettingsRepository::setStrictInternetSubtitles)
        SettingsSwitchRow("Automatic subtitle synchronization", "Use the existing AutoSync mechanism when enabled and supported. Cannot repair incompatible cuts.", settings.autoInternetSubtitleSync, isTablet = isTablet, onCheckedChange = NuvioEnhancedSettingsRepository::setAutoInternetSubtitleSync)
        SettingsNavigationRow("Subtitle provider configuration", "OpenSubtitles API key and account", isTablet = isTablet, onClick = { configure = true })
        TextButton(onClick = { scope.launch {
            try { InternetSubtitlePlatform.clearCache(); message = "Internet subtitle cache cleared. Downloaded sidecars were preserved." }
            catch (e: CancellationException) { throw e } catch (_: Exception) { message = "Could not clear subtitle cache" }
        } }) { Text("Clear internet subtitle cache") }
        TextButton(onClick = {
            com.nuvio.app.features.downloads.DownloadsRepository.uiState.value.items.filter { it.isPlayable }.forEach {
                com.nuvio.app.features.downloads.DownloadsRepository.refreshOfflineSkipMetadata(it.id, force = true)
            }
            message = "Missing skip metadata refresh requested. Existing videos will not be downloaded again."
        }) { Text("Refresh downloaded skip information") }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    if (configure) {
        val saved = remember { InternetSubtitlePlatform.configuration() }
        var apiKey by remember { mutableStateOf(saved.first) }
        var username by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf(if (saved.first.isNotBlank() && saved.second.isNotBlank()) "Account configured (not connection-verified)" else "Not configured") }
        com.nuvio.app.core.ui.DialogSurface(onDismissRequest = { if (!busy) configure = false }, title = "OpenSubtitles") {
            Column(Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Obtain an application API key from opensubtitles.com and sign in with your own account. Provider quotas and rate limits apply. Your password is used only for login; the API key and returned token are encrypted on this device. No AI endpoints are used.")
                OutlinedTextField(apiKey, { apiKey = it }, label = { Text("Application API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), enabled = !busy)
                OutlinedTextField(username, { username = it }, label = { Text("Username") }, singleLine = true, enabled = !busy)
                OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), enabled = !busy)
                Text(status)
                Button(enabled = !busy && apiKey.isNotBlank() && username.isNotBlank() && password.isNotBlank(), onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val token = InternetSubtitlePlatform.login(apiKey, username, password)
                            InternetSubtitlePlatform.saveConfiguration(apiKey, token); password = ""; status = "Signed in successfully"
                        } catch (e: CancellationException) { throw e
                        } catch (_: Exception) { status = "Provider unavailable or login rejected. Check your API key/account and retry." }
                        finally { busy = false }
                    }
                }) { Text(if (busy) "Signing in…" else "Sign in and save") }
                TextButton(enabled = !busy, onClick = { InternetSubtitlePlatform.saveConfiguration("", ""); password = ""; apiKey = ""; status = "Provider disconnected" }) { Text("Remove saved credentials") }
                TextButton(enabled = !busy, onClick = { password = ""; configure = false }) { Text("Close") }
            }
        }
    }
}
