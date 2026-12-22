package com.mira.connector.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mira.connector.MiraApp
import com.mira.connector.core.AgentRuntime
import com.mira.connector.core.AgentState
import com.mira.connector.core.ChatMessage
import com.mira.connector.core.MessageRole
import com.mira.connector.service.AgentForegroundService

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    onOpenSettings: () -> Unit,
    onOpenPermissions: () -> Unit
) {
    val context = LocalContext.current
    val settings by MiraApp.instance.settingsStore.settings.collectAsState()
    val state by AgentRuntime.agentState.collectAsState()
    val isRunning by AgentRuntime.isServiceRunning.collectAsState()
    val messages by AgentRuntime.messages.collectAsState()
    val transcript by AgentRuntime.liveTranscript.collectAsState()
    val pendingConfirm by AgentRuntime.pendingConfirmation.collectAsState()

    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "${settings.wakeWord} (মিরা)",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 18.sp
                        )
                        Text(
                            text = "${state.labelEn} • ${state.labelBn}",
                            style = MaterialTheme.typography.labelSmall,
                            color = when (state) {
                                AgentState.ACTIVE, AgentState.LISTENING -> Color(0xFF16A34A)
                                AgentState.THINKING -> MaterialTheme.colorScheme.primary
                                AgentState.OFFLINE -> Color(0xFFEA580C)
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onOpenPermissions) {
                        Icon(Icons.Default.Security, contentDescription = "Permissions")
                    }
                    IconButton(onClick = { AgentForegroundService.clearHistory(context) }) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Clear chat")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                    Switch(
                        checked = isRunning,
                        onCheckedChange = { turnOn ->
                            if (turnOn) AgentForegroundService.start(context)
                            else AgentForegroundService.stop(context)
                        },
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
            )
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                if (transcript.isNotBlank()) {
                    Text(
                        text = transcript,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 6.dp, start = 4.dp)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("Ask Gemini to control phone...") },
                        singleLine = true,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalIconButton(
                        onClick = {
                            if (!isRunning) AgentForegroundService.start(context)
                            AgentForegroundService.startVoice(context)
                        }
                    ) {
                        Icon(
                            imageVector = if (state == AgentState.ACTIVE) Icons.Default.GraphicEq else Icons.Default.Mic,
                            contentDescription = "Voice"
                        )
                    }
                    IconButton(
                        onClick = {
                            val trimmed = input.trim()
                            if (trimmed.isNotEmpty()) {
                                if (!isRunning) AgentForegroundService.start(context)
                                AgentForegroundService.sendText(context, trimmed)
                                input = ""
                            }
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (messages.isEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Gemini Connector Ready",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Gemini is the controller — ask to open apps, toggle flashlight, adjust volume, read screen, or tap buttons in বাংলা or English.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(messages, key = { it.id }) { msg ->
                        MessageBubble(msg)
                    }
                }
            }

            // Sensitive action confirmation dialog (prepare_call / prepare_sms)
            pendingConfirm?.let { confirm ->
                AlertDialog(
                    onDismissRequest = { AgentRuntime.clearConfirmation() },
                    title = { Text(confirm.title) },
                    text = { Text(confirm.description) },
                    confirmButton = {
                        TextButton(onClick = {
                            val res = confirm.onConfirm()
                            AgentRuntime.addMessage(MessageRole.TOOL_LOG, "${confirm.toolName} → $res", confirm.toolName)
                            AgentRuntime.clearConfirmation()
                        }) {
                            Text("Confirm")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            AgentRuntime.addMessage(MessageRole.TOOL_LOG, "${confirm.toolName} → Cancelled by user")
                            AgentRuntime.clearConfirmation()
                        }) {
                            Text("Cancel")
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMessage) {
    val isUser = msg.role == MessageRole.USER
    val isLog = msg.role == MessageRole.TOOL_LOG
    val isErr = msg.role == MessageRole.SYSTEM_ERROR

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = when {
            isUser -> Arrangement.End
            isLog -> Arrangement.Center
            else -> Arrangement.Start
        }
    ) {
        val bg = when {
            isUser -> MaterialTheme.colorScheme.primary
            isLog -> MaterialTheme.colorScheme.secondaryContainer
            isErr -> MaterialTheme.colorScheme.errorContainer
            else -> MaterialTheme.colorScheme.surfaceVariant
        }
        val fg = when {
            isUser -> MaterialTheme.colorScheme.onPrimary
            isLog -> MaterialTheme.colorScheme.onSecondaryContainer
            isErr -> MaterialTheme.colorScheme.onErrorContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Box(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(bg)
                .padding(horizontal = 12.dp, vertical = if (isLog) 5.dp else 9.dp)
        ) {
            Text(
                text = msg.text,
                color = fg,
                style = if (isLog) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodyMedium
            )
        }
    }
}
