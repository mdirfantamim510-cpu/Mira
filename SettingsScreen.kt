package com.mira.connector.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mira.connector.MiraApp
import com.mira.connector.core.FallbackMode
import com.mira.connector.core.LanguagePref
import com.mira.connector.core.VoiceMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val store = MiraApp.instance.settingsStore
    val settings by store.settings.collectAsState()

    var apiKey by remember(settings.apiKey) { mutableStateOf(settings.apiKey) }
    var wakeWord by remember(settings.wakeWord) { mutableStateOf(settings.wakeWord) }
    var restModel by remember(settings.restModel) { mutableStateOf(settings.restModel) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            OutlinedTextField(
                value = wakeWord,
                onValueChange = {
                    wakeWord = it
                    store.update { s -> s.copy(wakeWord = it) }
                },
                label = { Text("Custom Agent Name / Wake Word") },
                supportingText = { Text("Default: Mira (মিরা). Updates running service live.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = apiKey,
                onValueChange = {
                    apiKey = it
                    store.update { s -> s.copy(apiKey = it) }
                },
                label = { Text("Gemini API Key (Encrypted)") },
                visualTransformation = PasswordVisualTransformation(),
                supportingText = { Text("Stored securely with Android Keystore / EncryptedSharedPreferences.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = restModel,
                onValueChange = {
                    restModel = it
                    store.update { s -> s.copy(restModel = it) }
                },
                label = { Text("Gemini REST Model") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            ToggleRow(
                title = "Hands-Free Wake Word (When Data is ON)",
                subtitle = "Pauses automatically when offline to save battery.",
                checked = settings.wakeWordEnabled,
                onCheckedChange = { store.update { s -> s.copy(wakeWordEnabled = it) } }
            )

            ToggleRow(
                title = "Auto-Start on Boot",
                subtitle = "Start Mira standby service after phone restart.",
                checked = settings.autoStartOnBoot,
                onCheckedChange = { store.update { s -> s.copy(autoStartOnBoot = it) } }
            )

            ToggleRow(
                title = "Confirm Sensitive Actions",
                subtitle = "Ask before opening Dialer or SMS drafts.",
                checked = settings.confirmSensitiveActions,
                onCheckedChange = { store.update { s -> s.copy(confirmSensitiveActions = it) } }
            )

            ToggleRow(
                title = "Gemini Live Voice (WebSocket Audio)",
                subtitle = "Talk with Gemini by voice. OFF = phone speech-to-text + REST.",
                checked = settings.voiceMode == VoiceMode.GEMINI_LIVE_WS,
                onCheckedChange = { on ->
                    store.update { s ->
                        s.copy(voiceMode = if (on) VoiceMode.GEMINI_LIVE_WS else VoiceMode.STANDARD_STT_TTS)
                    }
                }
            )

            ToggleRow(
                title = "Fallback to Google Gemini App",
                subtitle = "Launch com.google.android.apps.bard if API key is missing or fails.",
                checked = settings.fallbackMode == FallbackMode.OPEN_GEMINI_APP,
                onCheckedChange = { on ->
                    store.update { s ->
                        s.copy(fallbackMode = if (on) FallbackMode.OPEN_GEMINI_APP else FallbackMode.BACKGROUND_API)
                    }
                }
            )

            Text("Language Preference", style = MaterialTheme.typography.titleSmall)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LanguagePref.entries.forEach { pref ->
                    FilterChip(
                        selected = settings.languagePref == pref,
                        onClick = { store.update { s -> s.copy(languagePref = pref) } },
                        label = { Text(pref.displayName) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
