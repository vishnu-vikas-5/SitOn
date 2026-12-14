package com.stillon.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stillon.app.data.local.CommitmentEntity
import com.stillon.app.data.local.CommitmentStatus
import com.stillon.app.domain.extract.ModelStatus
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

private enum class TodayFilter(val label: String) {
  ALL("All"),
  CHANGED("Changed"),
  ACTIVE("On Track"),
  CANCELLED("Cancelled"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TodayScreen(
  viewModel: StillOnViewModel,
  onCommitmentClick: (Long) -> Unit,
  onOpenNeedsReview: () -> Unit,
  onOpenOnboarding: () -> Unit,
  onOpenDemoMode: () -> Unit,
  bottomBar: @Composable () -> Unit,
) {
  val commitments by viewModel.commitments.collectAsStateWithLifecycle()
  val openReviewCount by viewModel.openReviewCount.collectAsStateWithLifecycle()
  val modelStatus by viewModel.modelStatus.collectAsStateWithLifecycle()
  val accessGranted by viewModel.notificationAccessGranted.collectAsStateWithLifecycle()

  var selectedFilter by remember { mutableStateOf(TodayFilter.ALL) }

  val filtered =
    remember(commitments, selectedFilter) {
      when (selectedFilter) {
        TodayFilter.ALL -> commitments
        TodayFilter.CHANGED -> commitments.filter { it.status == CommitmentStatus.CHANGED }
        TodayFilter.ACTIVE -> commitments.filter { it.status == CommitmentStatus.ACTIVE }
        TodayFilter.CANCELLED -> commitments.filter { it.status == CommitmentStatus.CANCELLED }
      }
    }

  val changedCount = commitments.count { it.status == CommitmentStatus.CHANGED }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    bottomBar = bottomBar,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark),
        title = {
          Column(
            modifier =
              Modifier.combinedClickable(
                onClick = {},
                onLongClick = onOpenDemoMode,
              )
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text("StillOn", fontWeight = FontWeight.Bold)
              Spacer(Modifier.width(8.dp))
              Surface(
                color = AccentMintContainer,
                shape = RoundedCornerShape(6.dp),
              ) {
                Text(
                  text = if (modelStatus is ModelStatus.Ready) "GEMMA" else "OFFLINE",
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                  style = MaterialTheme.typography.labelSmall,
                  color = AccentMint,
                  fontWeight = FontWeight.Bold,
                )
              }
            }
            Text(
              if (changedCount > 0) "$changedCount plan change${if (changedCount == 1) "" else "s"} tracked"
              else "Hold title for Demo Mode",
              style = MaterialTheme.typography.labelSmall,
              color = if (changedCount > 0) ChangedAmber else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        actions = {
          IconButton(onClick = onOpenOnboarding) {
            Icon(Icons.Rounded.Settings, contentDescription = "Setup & Filters")
          }
        },
      )
    },
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (!accessGranted) {
        item {
          Surface(
            color = ChangedAmberContainer,
            border = BorderStroke(1.dp, ChangedAmber.copy(alpha = 0.4f)),
            shape = RoundedCornerShape(14.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                "Notification access is off. Enable it or use Demo Mode.",
                style = MaterialTheme.typography.bodySmall,
                color = ChangedAmber,
                modifier = Modifier.weight(1f),
              )
              Spacer(Modifier.width(8.dp))
              OutlinedButton(onClick = onOpenOnboarding) {
                Text("Setup")
              }
            }
          }
        }
      }

      if (openReviewCount > 0) {
        item {
          Card(
            onClick = onOpenNeedsReview,
            colors = CardDefaults.cardColors(containerColor = ChangedAmberContainer),
            border = BorderStroke(1.dp, ChangedAmber.copy(alpha = 0.55f)),
            shape = RoundedCornerShape(14.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(14.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = ChangedAmber)
              Spacer(Modifier.width(10.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  "$openReviewCount uncertain update${if (openReviewCount == 1) "" else "s"}",
                  style = MaterialTheme.typography.titleSmall,
                  color = ChangedAmber,
                  fontWeight = FontWeight.Bold,
                )
                Text(
                  "Review before StillOn applies changes",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurface,
                )
              }
              Text(
                "Review →",
                style = MaterialTheme.typography.labelLarge,
                color = ChangedAmber,
                fontWeight = FontWeight.Bold,
              )
            }
          }
        }
      }

      item {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(TodayFilter.entries) { filter ->
            val count =
              when (filter) {
                TodayFilter.ALL -> commitments.size
                TodayFilter.CHANGED -> commitments.count { it.status == CommitmentStatus.CHANGED }
                TodayFilter.ACTIVE -> commitments.count { it.status == CommitmentStatus.ACTIVE }
                TodayFilter.CANCELLED -> commitments.count { it.status == CommitmentStatus.CANCELLED }
              }
            FilterChip(
              selected = selectedFilter == filter,
              onClick = { selectedFilter = filter },
              label = { Text("${filter.label} ($count)") },
              colors =
                FilterChipDefaults.filterChipColors(
                  selectedContainerColor = AccentMintContainer,
                  selectedLabelColor = AccentMint,
                ),
            )
          }
        }
      }

      if (filtered.isEmpty()) {
        item {
          EmptyTodayState(onOpenDemoMode = onOpenDemoMode)
        }
      } else {
        items(filtered, key = { it.id }) { item ->
          CommitmentCard(item = item, onClick = { onCommitmentClick(item.id) })
        }
      }
    }
  }
}

@Composable
private fun CommitmentCard(item: CommitmentEntity, onClick: () -> Unit) {
  val isChanged = item.status == CommitmentStatus.CHANGED
  val isCancelled = item.status == CommitmentStatus.CANCELLED
  val borderColor =
    when (item.status) {
      CommitmentStatus.CHANGED -> ChangedAmber.copy(alpha = 0.65f)
      CommitmentStatus.CANCELLED -> CancelledRed.copy(alpha = 0.55f)
      CommitmentStatus.ACTIVE -> OutlineDark
    }

  Card(
    onClick = onClick,
    colors = CardDefaults.cardColors(containerColor = SurfaceElevatedDark),
    border = BorderStroke(1.dp, borderColor),
    shape = RoundedCornerShape(16.dp),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = item.title,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          textDecoration = if (isCancelled) TextDecoration.LineThrough else TextDecoration.None,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        StatusBadge(status = item.status, changeCount = item.changeCount)
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          Icons.Rounded.CalendarToday,
          contentDescription = null,
          modifier = Modifier.size(15.dp),
          tint = if (isChanged) ChangedAmber else AccentMint,
        )
        Text(
          text =
            buildString {
              append(CommitmentPipeline.formatDateLabel(item.dateIso))
              if (!item.time24.isNullOrBlank()) {
                append(" • ")
                append(CommitmentPipeline.formatTimeLabel(item.time24))
              }
            },
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
          color =
            if (isCancelled) MaterialTheme.colorScheme.onSurfaceVariant
            else MaterialTheme.colorScheme.onSurface,
        )
      }

      if (!item.venue.isNullOrBlank()) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            Icons.Rounded.Place,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = item.venue,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (!item.lastChangedSummary.isNullOrBlank()) {
        Surface(
          color = if (isCancelled) CancelledRedContainer else ChangedAmberContainer,
          shape = RoundedCornerShape(10.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = if (isCancelled) Icons.Rounded.Cancel else Icons.Rounded.SwapHoriz,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
              tint = if (isCancelled) CancelledRed else ChangedAmber,
            )
            Spacer(Modifier.width(8.dp))
            Text(
              text = item.lastChangedSummary,
              style = MaterialTheme.typography.labelMedium,
              color = if (isCancelled) CancelledRed else ChangedAmber,
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "${appDisplayLabel(item.appPackage)} • ${item.chatLabel}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = "Tap for proof →",
          style = MaterialTheme.typography.labelSmall,
          color = AccentMint,
        )
      }
    }
  }
}

@Composable
fun StatusBadge(status: CommitmentStatus, changeCount: Int) {
  val (label, bg, fg, icon) =
    when (status) {
      CommitmentStatus.CHANGED ->
        Quad(
          if (changeCount > 1) "Changed ×$changeCount" else "Changed",
          ChangedAmberContainer,
          ChangedAmber,
          Icons.Rounded.SwapHoriz,
        )
      CommitmentStatus.CANCELLED ->
        Quad("Cancelled", CancelledRedContainer, CancelledRed, Icons.Rounded.Cancel)
      CommitmentStatus.ACTIVE ->
        Quad("On Track", AccentMintContainer, AccentMint, Icons.Rounded.CheckCircle)
    }

  Surface(color = bg, shape = RoundedCornerShape(8.dp)) {
    Row(
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
      Text(label, style = MaterialTheme.typography.labelSmall, color = fg, fontWeight = FontWeight.Bold)
    }
  }
}

@Composable
private fun EmptyTodayState(onOpenDemoMode: () -> Unit) {
  Box(
    modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        "No commitments tracked yet",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        "StillOn listens silently to your selected chats and highlights when plans shift, move, or cancel.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.height(6.dp))
      OutlinedButton(onClick = onOpenDemoMode) {
        Text("Open Demo Injector")
      }
    }
  }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

fun appDisplayLabel(pkg: String): String =
  when (pkg) {
    "com.whatsapp" -> "WhatsApp"
    "com.whatsapp.w4b" -> "WhatsApp Business"
    "com.google.android.apps.messaging" -> "Messages"
    "org.telegram.messenger" -> "Telegram"
    "com.Slack" -> "Slack"
    "com.discord" -> "Discord"
    "com.stillon.demo" -> "Demo"
    else -> pkg.substringAfterLast('.')
  }
