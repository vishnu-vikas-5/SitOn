package com.stillon.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stillon.app.domain.extract.ModelStatus
import com.stillon.app.domain.voice.OnDeviceVoiceQueryHelper
import com.stillon.app.notifications.NotificationAccessHelper
import com.stillon.app.notifications.ReminderScheduler
import com.stillon.app.ui.StillOnViewModel
import com.stillon.app.ui.theme.AccentMint
import com.stillon.app.ui.theme.AccentMintContainer
import com.stillon.app.ui.theme.CancelledRed
import com.stillon.app.ui.theme.CancelledRedContainer
import com.stillon.app.ui.theme.ChangedAmber
import com.stillon.app.ui.theme.ChangedAmberContainer
import com.stillon.app.ui.theme.OutlineDark
import com.stillon.app.ui.theme.SurfaceDark
import com.stillon.app.ui.theme.SurfaceElevatedDark

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
  viewModel: StillOnViewModel,
  onContinue: () -> Unit,
  onOpenDemo: () -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val granted by viewModel.notificationAccessGranted.collectAsStateWithLifecycle()
  val apps by viewModel.monitoredApps.collectAsStateWithLifecycle()
  val chats by viewModel.monitoredChats.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val modelStatus by viewModel.modelStatus.collectAsStateWithLifecycle()
  val modelBusy by viewModel.modelImportBusy.collectAsStateWithLifecycle()
  val modelError by viewModel.modelError.collectAsStateWithLifecycle()
  val backupStatus by viewModel.backupStatus.collectAsStateWithLifecycle()
  val chatImportStatus by viewModel.chatImportStatus.collectAsStateWithLifecycle()

  var chatInput by remember { mutableStateOf("") }
  var showPasteDialog by remember { mutableStateOf(false) }
  var hasNotificationPermission by remember {
    mutableStateOf(ReminderScheduler.hasNotificationPermission(context))
  }
  val notificationPermLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { grantedPerm ->
      hasNotificationPermission = grantedPerm || ReminderScheduler.hasNotificationPermission(context)
    }
  val exportBackupLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
      if (uri != null) viewModel.exportBackupToUri(uri)
    }
  val importBackupLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.importBackupFromUri(uri)
    }
  val importChatLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.importRealChatFromUri(uri)
    }
  val voiceHelper = remember(context) { OnDeviceVoiceQueryHelper(context) }
  val offlineSpeechAvailable = remember(voiceHelper) { voiceHelper.isOfflineSpeechAvailable() }
  val audioPermLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { grantedPerm ->
      viewModel.setEnableVoiceQuery(grantedPerm && offlineSpeechAvailable)
    }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.refreshNotificationAccess()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val modelPicker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        viewModel.importModelFromUri(uri)
      }
    }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text("StillOn Setup", fontWeight = FontWeight.Bold)
            Text(
              "100% on-device • Zero internet permission",
              style = MaterialTheme.typography.labelSmall,
              color = AccentMint,
            )
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark),
        actions = {
          OutlinedButton(
            onClick = onOpenDemo,
            border = BorderStroke(1.dp, OutlineDark),
            modifier = Modifier.padding(end = 12.dp),
          ) {
            Text("Demo", style = MaterialTheme.typography.labelMedium)
          }
        },
      )
    },
  ) { padding ->
    Column(
      modifier =
        Modifier.fillMaxSize()
          .padding(padding)
          .verticalScroll(rememberScrollState())
          .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      // 1. Privacy & Notification Access Card
      Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceElevatedDark),
        border = BorderStroke(1.dp, if (granted) AccentMint.copy(alpha = 0.5f) else OutlineDark),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.NotificationsActive,
              contentDescription = null,
              tint = if (granted) AccentMint else ChangedAmber,
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                "Notification Access",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                if (granted) "Enabled — reading only selected apps & chats"
                else "Required to catch schedule updates from chat notifications",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          Surface(
            color = if (granted) AccentMintContainer else ChangedAmberContainer,
            shape = RoundedCornerShape(10.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                Icons.Rounded.Lock,
                contentDescription = null,
                tint = if (granted) AccentMint else ChangedAmber,
                modifier = Modifier.size(16.dp),
              )
              Spacer(Modifier.width(8.dp))
              Text(
                "All parsing stays on this phone. StillOn has no network permission.",
                style = MaterialTheme.typography.labelMedium,
                color = if (granted) AccentMint else ChangedAmber,
              )
            }
          }

          Button(
            onClick = { NotificationAccessHelper.openNotificationAccessSettings(context) },
            colors =
              ButtonDefaults.buttonColors(
                containerColor = if (granted) SurfaceDark else AccentMint,
                contentColor = if (granted) AccentMint else MaterialTheme.colorScheme.onPrimary,
              ),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(if (granted) "Manage Notification Access" else "Grant Notification Access")
          }
        }
      }

      // 2. Monitored Apps
      Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceElevatedDark),
        border = BorderStroke(1.dp, OutlineDark),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            "Apps to Watch",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            "Only notifications from enabled apps enter the parser.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            apps.forEach { app ->
              FilterChip(
                selected = app.enabled,
                onClick = { viewModel.setAppEnabled(app, !app.enabled) },
                label = { Text(app.displayName) },
                colors =
                  FilterChipDefaults.filterChipColors(
                    selectedContainerColor = AccentMintContainer,
                    selectedLabelColor = AccentMint,
                  ),
              )
            }
          }
        }
      }

      // 3. Monitored Chats
      Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceElevatedDark),
        border = BorderStroke(1.dp, OutlineDark),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                "Specific Chats",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                if (settings.filterChatsStrictly) "Only listed chats are processed"
                else "All chats from enabled apps are processed",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = settings.filterChatsStrictly,
              onCheckedChange = { viewModel.setFilterChatsStrictly(it) },
            )
          }

          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedTextField(
              value = chatInput,
              onValueChange = { chatInput = it },
              label = { Text("Exact group or contact name") },
              placeholder = { Text("e.g. CSE Final Year") },
              singleLine = true,
              modifier = Modifier.weight(1f),
            )
            IconButton(
              onClick = {
                if (chatInput.isNotBlank()) {
                  viewModel.addMonitoredChat(chatInput)
                  chatInput = ""
                }
              },
            ) {
              Icon(Icons.Rounded.Add, contentDescription = "Add chat", tint = AccentMint)
            }
          }

          val suggestions = listOf("Project Team", "CSE Final Year", "Manager", "Lab Group")
          val existingTitles = chats.map { it.chatTitle.lowercase() }.toSet()
          val unusedSuggestions = suggestions.filter { it.lowercase() !in existingTitles }
          if (unusedSuggestions.isNotEmpty()) {
            Text(
              "Quick add:",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              unusedSuggestions.forEach { suggestion ->
                OutlinedButton(
                  onClick = { viewModel.addMonitoredChat(suggestion) },
                  border = BorderStroke(1.dp, OutlineDark),
                ) {
                  Text("+ $suggestion", style = MaterialTheme.typography.labelMedium)
                }
              }
            }
          }

          if (chats.isNotEmpty()) {
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              chats.forEach { chat ->
                InputChip(
                  selected = true,
                  onClick = { viewModel.removeMonitoredChat(chat.chatKey) },
                  label = { Text(chat.chatTitle) },
                  trailingIcon = {
                    Icon(
                      Icons.Rounded.Close,
                      contentDescription = "Remove ${chat.chatTitle}",
                      modifier = Modifier.size(16.dp),
                    )
                  },
                )
              }
            }
          }
        }
      }

      // 4. On-Device LiteRT-LM Model (Sideloaded)
      Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceElevatedDark),
        border = BorderStroke(1.dp, OutlineDark),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Memory, contentDescription = null, tint = AccentMint)
            Spacer(Modifier.width(8.dp))
            Text(
              "On-Device AI (LiteRT-LM)",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.SemiBold,
            )
          }
          val statusText =
            when (val s = modelStatus) {
              ModelStatus.NotConfigured -> "No .litertlm model selected — using fast rule-based parser."
              is ModelStatus.Loading -> "Loading ${s.modelName} into LiteRT-LM..."
              is ModelStatus.Ready -> "Active: ${s.modelName} (${s.backendName}) with rule-based fallback."
              is ModelStatus.Unavailable -> s.reason
            }
          Text(
            statusText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          if (!modelError.isNullOrBlank()) {
            Surface(
              color = CancelledRedContainer,
              border = BorderStroke(1.dp, CancelledRed.copy(alpha = 0.5f)),
              shape = RoundedCornerShape(8.dp),
            ) {
              Text(
                text = modelError.orEmpty(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = CancelledRed,
              )
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text("Enable LiteRT-LM (experimental)", style = MaterialTheme.typography.bodyMedium)
            Switch(
              checked = settings.useLlmExtractor,
              onCheckedChange = { viewModel.setUseLlmExtractor(it) },
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text("Prefer GPU backend", style = MaterialTheme.typography.bodyMedium)
            Switch(
              checked = settings.preferGpu,
              onCheckedChange = { viewModel.setPreferGpu(it) },
            )
          }

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = { modelPicker.launch(arrayOf("*/*")) },
              enabled = !modelBusy,
              modifier = Modifier.weight(1f),
            ) {
              Text(if (modelBusy) "Importing..." else "Select .litertlm File")
            }
            if (settings.modelPath != null) {
              OutlinedButton(onClick = { viewModel.clearModelSelection() }) {
                Text("Unload")
              }
            }
          }
        }
      }

      Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceElevatedDark),
        border = BorderStroke(1.dp, OutlineDark),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            "Local Reminders",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            "Schedules an offline reminder 30 minutes before tracked plans and reschedules automatically when a time or date shifts. Uses POST_NOTIFICATIONS only (no exact-alarm permission required).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text("Enable local reminders", style = MaterialTheme.typography.bodyMedium)
            Switch(
              checked = settings.remindersEnabled,
              onCheckedChange = { enabled ->
                viewModel.setRemindersEnabled(enabled)
                if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
                  notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
              },
            )
          }
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
            OutlinedButton(
              onClick = { notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("Allow Post Notifications")
            }
          }
        }
      }

      Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceElevatedDark),
        border = BorderStroke(1.dp, OutlineDark),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            "Local Backup (JSON)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            "Export or restore commitments and full change timelines as a local JSON file via Android's document picker.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (!backupStatus.isNullOrBlank()) {
            Text(
              text = backupStatus.orEmpty(),
              style = MaterialTheme.typography.labelMedium,
              color = AccentMint,
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = {
                viewModel.clearBackupStatus()
                exportBackupLauncher.launch("stillon-backup.json")
              },
              modifier = Modifier.weight(1f),
            ) {
              Text("Export JSON")
            }
            OutlinedButton(
              onClick = {
                viewModel.clearBackupStatus()
                importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
              },
              modifier = Modifier.weight(1f),
            ) {
              Text("Import JSON")
            }
          }
        }
      }

      Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceElevatedDark),
        border = BorderStroke(1.dp, AccentMint.copy(alpha = 0.4f)),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            "Import Real Chat Data",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            "Import an exported WhatsApp chat (.txt) or paste real messages copied from WhatsApp, Telegram, or Slack to process them offline right now.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (!chatImportStatus.isNullOrBlank()) {
            Text(
              text = chatImportStatus.orEmpty(),
              style = MaterialTheme.typography.labelMedium,
              color = AccentMint,
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = {
                viewModel.clearChatImportStatus()
                importChatLauncher.launch(arrayOf("text/plain", "text/*", "*/*"))
              },
              modifier = Modifier.weight(1f),
            ) {
              Text("WhatsApp .txt")
            }
            OutlinedButton(
              onClick = {
                viewModel.clearChatImportStatus()
                showPasteDialog = true
              },
              modifier = Modifier.weight(1f),
            ) {
              Text("Paste Chat")
            }
          }
        }
      }

      Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceElevatedDark),
        border = BorderStroke(1.dp, OutlineDark),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            "Optional Flags (Off by Default)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
              Text("Offline Voice Query", style = MaterialTheme.typography.bodyMedium)
              Text(
                if (offlineSpeechAvailable) {
                  "On-device SpeechRecognizer available for \"What changed today?\"."
                } else {
                  "On-device speech pack unavailable on this device."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = settings.enableVoiceQuery && offlineSpeechAvailable,
              enabled = offlineSpeechAvailable,
              onCheckedChange = { enabled ->
                if (!enabled) {
                  viewModel.setEnableVoiceQuery(false)
                } else if (voiceHelper.hasAudioPermission()) {
                  viewModel.setEnableVoiceQuery(true)
                } else {
                  audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
              },
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
              Text("Printed Notice OCR (Disabled)", style = MaterialTheme.typography.bodyMedium)
              Text(
                "Bundled ML Kit text-recognition injects android.permission.INTERNET via its merged manifest, so it is excluded to guarantee zero INTERNET permission.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = false,
              enabled = false,
              onCheckedChange = {},
            )
          }
        }
      }

      Button(
        onClick = {
          viewModel.completeOnboarding()
          onContinue()
        },
        modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(14.dp),
      ) {
        Text("Open Today", fontWeight = FontWeight.Bold)
      }

      Spacer(Modifier.height(12.dp))
    }

    if (showPasteDialog) {
      var chatNameInput by remember { mutableStateOf(chats.firstOrNull()?.chatTitle ?: "CSE Final Year") }
      var rawPasteInput by remember { mutableStateOf("") }
      androidx.compose.material3.AlertDialog(
        onDismissRequest = { showPasteDialog = false },
        containerColor = SurfaceElevatedDark,
        title = { Text("Paste Real Chat Messages") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = chatNameInput,
              onValueChange = { chatNameInput = it },
              label = { Text("Chat / Group name") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
              value = rawPasteInput,
              onValueChange = { rawPasteInput = it },
              label = { Text("Paste WhatsApp export or lines") },
              minLines = 5,
              maxLines = 10,
              modifier = Modifier.fillMaxWidth(),
            )
          }
        },
        confirmButton = {
          Button(
            onClick = {
              if (rawPasteInput.isNotBlank()) {
                viewModel.importPastedRealMessages(rawPasteInput, chatNameInput)
                showPasteDialog = false
              }
            }
          ) {
            Text("Process")
          }
        },
        dismissButton = {
          androidx.compose.material3.TextButton(onClick = { showPasteDialog = false }) { Text("Cancel") }
        },
      )
    }
  }
}
