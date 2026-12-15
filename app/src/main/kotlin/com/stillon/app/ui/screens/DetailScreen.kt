package com.stillon.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stillon.app.data.local.CommitmentChangeEntity
import com.stillon.app.domain.pipeline.CommitmentPipeline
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
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
  commitmentId: Long,
  viewModel: StillOnViewModel,
  onBack: () -> Unit,
) {
  val detailFlow = remember(commitmentId) { viewModel.observeCommitmentDetail(commitmentId) }
  val detail by detailFlow.collectAsStateWithLifecycle(initialValue = null)
  var showEditDialog by remember { mutableStateOf(false) }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark),
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
          }
        },
        title = { Text(detail?.commitment?.title ?: "Plan Timeline", fontWeight = FontWeight.Bold) },
        actions = {
          if (detail != null) {
            IconButton(onClick = { showEditDialog = true }) {
              Icon(Icons.Rounded.Edit, contentDescription = "Edit Commitment")
            }
          }
        },
      )
    },
  ) { padding ->
    val current = detail
    if (current == null) {
      Box(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentAlignment = Alignment.Center,
      ) {
        Text("Loading commitment history...", color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      return@Scaffold
    }

    val commitment = current.commitment
    val changes = remember(current.changes) { current.changes.sortedByDescending { it.createdAt } }

    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = SurfaceElevatedDark),
          border = BorderStroke(1.dp, OutlineDark),
          shape = RoundedCornerShape(16.dp),
        ) {
          Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                commitment.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
              )
              StatusBadge(commitment.status, commitment.changeCount)
            }
            Text(
              CommitmentPipeline.formatSchedule(commitment.dateIso, commitment.time24, commitment.venue),
              style = MaterialTheme.typography.bodyLarge,
              color = AccentMint,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              "${appDisplayLabel(commitment.appPackage)} • ${commitment.chatLabel}",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      item {
        Text(
          "Change Timeline (${changes.size})",
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 4.dp),
        )
      }

      items(changes, key = { it.id }) { change ->
        TimelineChangeCard(
          change = change,
          canRevert = change.action != "NEW" && change.action != "REVERTED",
          onRevert = { viewModel.revertChange(commitment.id, change.id) },
        )
      }
    }

    if (showEditDialog) {
      var titleInput by remember(commitment.title) { mutableStateOf(commitment.title) }
      var dateInput by remember(commitment.dateIso) { mutableStateOf(commitment.dateIso.orEmpty()) }
      var timeInput by remember(commitment.time24) { mutableStateOf(commitment.time24.orEmpty()) }
      var venueInput by remember(commitment.venue) { mutableStateOf(commitment.venue.orEmpty()) }
      AlertDialog(
        onDismissRequest = { showEditDialog = false },
        containerColor = SurfaceElevatedDark,
        title = { Text("Edit Commitment") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = titleInput,
              onValueChange = { titleInput = it },
              label = { Text("Title") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
              value = dateInput,
              onValueChange = { dateInput = it },
              label = { Text("Date (YYYY-MM-DD)") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
              value = timeInput,
              onValueChange = { timeInput = it },
              label = { Text("Time (HH:mm, 24h)") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
              value = venueInput,
              onValueChange = { venueInput = it },
              label = { Text("Venue") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
          }
        },
        confirmButton = {
          Button(
            onClick = {
              viewModel.editCommitment(
                commitmentId = commitment.id,
                title = titleInput,
                dateIso = dateInput,
                time24 = timeInput,
                venue = venueInput,
              )
              showEditDialog = false
            }
          ) {
            Text("Save")
          }
        },
        dismissButton = {
          TextButton(onClick = { showEditDialog = false }) { Text("Cancel") }
        },
      )
    }
  }
}

@Composable
private fun TimelineChangeCard(
  change: CommitmentChangeEntity,
  canRevert: Boolean,
  onRevert: () -> Unit,
) {
  val isCreated = change.action == "NEW"
  val isCancelled = change.action == "CANCELLED"
  val badgeColor =
    when {
      isCancelled -> CancelledRed
      isCreated -> AccentMint
      else -> ChangedAmber
    }
  val badgeBg =
    when {
      isCancelled -> CancelledRedContainer
      isCreated -> AccentMintContainer
      else -> ChangedAmberContainer
    }

  Card(
    colors = CardDefaults.cardColors(containerColor = SurfaceElevatedDark),
    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.4f)),
    shape = RoundedCornerShape(16.dp),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Surface(color = badgeBg, shape = RoundedCornerShape(6.dp)) {
          Text(
            text = if (isCreated) "CREATED" else "${change.fieldChanged} ${change.action}",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = badgeColor,
            fontWeight = FontWeight.Bold,
          )
        }
        Text(
          text = formatTimestamp(change.messageTimestamp),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      if (!change.oldValue.isNullOrBlank() && !change.newValue.isNullOrBlank()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = change.oldValue,
            style = MaterialTheme.typography.bodyMedium,
            textDecoration = TextDecoration.LineThrough,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Icon(
            Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = "to",
            tint = badgeColor,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = change.newValue,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = badgeColor,
          )
        }
      } else if (!change.newValue.isNullOrBlank()) {
        Text(
          text = change.newValue,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.SemiBold,
          color = AccentMint,
        )
      }

      // Proof Card (exact source message)
      Surface(
        color = SurfaceDark,
        border = BorderStroke(1.dp, OutlineDark),
        shape = RoundedCornerShape(10.dp),
      ) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              Icons.Rounded.FormatQuote,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
              text = "${change.sender} • Proof",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.weight(1f),
            )
            Text(
              text = if (change.extractorSource == "LITERT_LM") "Gemma" else "Rule",
              style = MaterialTheme.typography.labelSmall,
              color = AccentMint,
            )
          }
          Text(
            text = "\"${change.sourceMessage}\"",
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }

      if (canRevert) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
          OutlinedButton(onClick = onRevert) {
            Icon(
              Icons.AutoMirrored.Rounded.Undo,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text("Revert Change")
          }
        }
      }
    }
  }
}

private val TIMESTAMP_FORMAT: DateTimeFormatter =
  DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ROOT)

fun formatTimestamp(epochMs: Long): String =
  runCatching {
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(TIMESTAMP_FORMAT)
  }.getOrDefault("")
