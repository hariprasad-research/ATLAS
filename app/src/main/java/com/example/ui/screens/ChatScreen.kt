package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.InteractionMode
import com.example.ui.MouseUiState
import com.example.ui.theme.AccentRed
import com.example.ui.theme.BackgroundDark
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.ComposerSurfaceDark
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.OnCyanPrimary
import com.example.ui.theme.SurfaceHighlight
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun ChatScreen(
    uiState: MouseUiState,
    onSelectInteractionMode: (InteractionMode) -> Unit,
    onInputChange: (String) -> Unit,
    onSendMessage: () -> Unit,
    onAttachUri: (Uri) -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onSpeakText: (String) -> Unit,
    onConfirmProfileProposal: () -> Unit,
    onDismissProfileProposal: () -> Unit,
    onStopGeneration: () -> Unit = {},
    onToggleLiveWebResearch: (Boolean) -> Unit = {},
    onCancelResearch: () -> Unit = {},
    onOpenCoreSettings: () -> Unit = {},
    isInputLocked: Boolean = false,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(isInputLocked) {
        if (isInputLocked) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            onStartVoice()
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onAttachUri(uri)
        }
    }

    LaunchedEffect(uiState.messages.size, uiState.streamingAssistantText, uiState.isGenerating) {
        val totalItems = uiState.messages.size + if (uiState.isGenerating) 1 else 0
        if (totalItems > 0) {
            listState.animateScrollToItem(totalItems - 1)
        }
    }

    val promptSuggestions = remember(uiState.interactionMode) {
        when (uiState.interactionMode) {
            InteractionMode.SEARCH -> listOf(
                "Who are you?",
                "What do you remember about me?",
                "Remember that I prefer concise replies",
                "Hardware specs"
            )
            InteractionMode.CONNECTION -> listOf(
                "List configured MCP and REST connections",
                "Summarize tool permission boundaries",
                "Check active local integrations"
            )
            InteractionMode.FULL_ACCESS -> listOf(
                "Show registered control devices",
                "Explain current autonomy & confirmation rules",
                "Check system battery & storage telemetry"
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 780.dp)
        ) {
            // Compact Mode Selector & Single-Line Status Strip
            ChatModeSelectorBar(
                uiState = uiState,
                onSelectMode = onSelectInteractionMode,
                onToggleLiveWebResearch = onToggleLiveWebResearch,
                onCancelResearch = onCancelResearch
            )

            // Main Body: Welcome Empty State OR Active Conversation Stream
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (uiState.messages.isEmpty() && !uiState.isGenerating) {
                    ChatWelcomeSection(
                        interactionMode = uiState.interactionMode,
                        promptSuggestions = promptSuggestions,
                        onSelectPrompt = onInputChange
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                            .testTag("chat_conversation_list"),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(uiState.messages, key = { it.id }) { message ->
                            MessageBubble(
                                message = message,
                                onCopy = { text ->
                                    val clipboard =
                                        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("ATLAS Response", text))
                                },
                                onSpeak = { text -> onSpeakText(text) },
                                onOpenCoreSettings = onOpenCoreSettings
                            )
                        }

                        if (uiState.isGenerating) {
                            item(key = "streaming_assistant_preview") {
                                StreamingAssistantBubble(
                                    liveText = uiState.streamingAssistantText.orEmpty(),
                                    modelStatus = uiState.builtInModel.status,
                                    interactionMode = uiState.interactionMode
                                )
                            }
                        }
                    }
                }
            }

            // Conversational Profile Update Confirmation Card
            uiState.pendingProfileProposal?.let { proposal ->
                ProfileUpdateProposalCard(
                    proposal = proposal,
                    onConfirm = onConfirmProfileProposal,
                    onDismiss = onDismissProfileProposal
                )
            }

            // Modern Rounded Message Composer Tray
            ChatComposerBar(
                inputText = uiState.inputText,
                interactionMode = uiState.interactionMode,
                isGenerating = uiState.isGenerating,
                isListeningVoice = uiState.isListeningVoice,
                isInputLocked = isInputLocked,
                onInputChange = onInputChange,
                onSendMessage = onSendMessage,
                onStopGeneration = onStopGeneration,
                onAttachClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                onVoiceClick = {
                    if (uiState.isListeningVoice) {
                        onStopVoice()
                    } else {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            )
        }
    }
}

@Composable
private fun ChatComposerBar(
    inputText: String,
    interactionMode: InteractionMode,
    isGenerating: Boolean,
    isListeningVoice: Boolean,
    isInputLocked: Boolean,
    onInputChange: (String) -> Unit,
    onSendMessage: () -> Unit,
    onStopGeneration: () -> Unit,
    onAttachClick: () -> Unit,
    onVoiceClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val canSend = inputText.isNotBlank() && !isGenerating

    val borderColor by animateColorAsState(
        targetValue = when {
            isListeningVoice -> AccentRed.copy(alpha = 0.75f)
            isFocused || inputText.isNotBlank() -> CyanPrimary.copy(alpha = 0.6f)
            else -> BorderSubtle
        },
        label = "composer_border_color"
    )

    val sendBgColor by animateColorAsState(
        targetValue = if (canSend) CyanPrimary else SurfaceHighlight,
        label = "composer_send_bg"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(BackgroundDark)
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = BorderSubtle.copy(alpha = 0.7f))

        AnimatedVisibility(
            visible = isListeningVoice,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(AccentRed)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.chat_listening_indicator),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = AccentRed
                )
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .testTag("chat_composer_container"),
            shape = RoundedCornerShape(26.dp),
            color = ComposerSurfaceDark,
            border = BorderStroke(1.dp, borderColor)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                IconButton(
                    onClick = onAttachClick,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("chat_attach_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.AttachFile,
                        contentDescription = stringResource(R.string.chat_attach_desc),
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = onVoiceClick,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("voice_input_button")
                ) {
                    Icon(
                        imageVector = if (isListeningVoice) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = stringResource(
                            if (isListeningVoice) R.string.chat_voice_stop_desc else R.string.chat_voice_start_desc
                        ),
                        tint = if (isListeningVoice) AccentRed else TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                TextField(
                    value = inputText,
                    onValueChange = { if (!isInputLocked) onInputChange(it) },
                    readOnly = isInputLocked,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.chat_composer_placeholder, interactionMode.label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusProperties { canFocus = !isInputLocked }
                        .onFocusChanged { isFocused = it.isFocused && !isInputLocked }
                        .testTag("chat_input_field"),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        cursorColor = CyanPrimary,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Send
                    ),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (canSend) {
                                onSendMessage()
                            }
                        }
                    ),
                    maxLines = 5
                )

                if (isGenerating) {
                    IconButton(
                        onClick = onStopGeneration,
                        modifier = Modifier
                            .size(48.dp)
                            .padding(4.dp)
                            .clip(CircleShape)
                            .background(AccentRed.copy(alpha = 0.2f))
                            .testTag("stop_generation_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = stringResource(R.string.chat_stop_generation_desc),
                            tint = AccentRed,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                } else {
                    IconButton(
                        onClick = onSendMessage,
                        enabled = canSend,
                        modifier = Modifier
                            .size(48.dp)
                            .padding(4.dp)
                            .clip(CircleShape)
                            .background(sendBgColor)
                            .testTag("send_message_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.chat_send_desc),
                            tint = if (canSend) OnCyanPrimary else TextMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
