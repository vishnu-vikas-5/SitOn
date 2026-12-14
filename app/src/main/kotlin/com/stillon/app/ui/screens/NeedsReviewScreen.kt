package com.stillon.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stillon.app.data.local.CommitmentEntity
import com.stillon.app.data.local.CommitmentStatus
import com.stillon.app.data.local.PendingReviewEntity
import com.stillon.app.domain.pipeline.CommitmentPipeline
import com.stillon.app.ui.StillOnViewModel
import com.stillon.app.ui.theme.AccentMint
import com.stillon.app.ui.theme.ChangedAmber
import com.stillon.app.ui.theme.ChangedAmberContainer
import com.stillon.app.ui.theme.OutlineDark
import com.stillon.app.ui.theme.SurfaceDark
import com.stillon.app.ui.theme.SurfaceElevatedDark

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NeedsReviewScreen(
  viewModel: StillOnViewModel,
  bottomBar: @Composable () -> Unit,
) {
  val reviews by viewModel.openReviews.collectAsStateWithLifecycle()
  val commitments by viewModel.commitments.collectAsStateWithLifecycle()

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    bottomBar = bottomBar,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark),
        title = {
          Column {
            Text("Needs Review", fontWeight = FontWeight.Bold)
            Text(
              "Uncertain or conflicting updates wait for your confirmation",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
      )
    },
  ) { padding ->
    if (reviews.isEmpty()) {
      Box(
        modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
        contentAlignment = Alignment.Center,
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = AccentMint)
          Text("All clear", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Text(
            "No uncertain or conflicting messages right now.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      return@Scaffold
    }

    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      items(reviews, key = { it.id }) { review ->
        val sameChatPlans =
          remember(commitments, review.chatKey) {
            commitments.filter {
              it.chatKey == review.chatKey && it.status != CommitmentStatus.CANCELLED
            }
          }
        ReviewCard(
          review = review,
          sameChatPlans = sameChatPlans,
          onConfirmExisting = { targetId ->
            viewModel.confirmReviewUpdateExisting(review.id, targetId)
          },
          onCreateNew = { viewModel.confirmReviewCreateNew(review.id) },
          onDismiss = { viewModel.dismissReview(review.id) },
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewCard(
  review: PendingReviewEntity,
  sameChatPlans: List<CommitmentEntity>,
  onConfirmExisting: (Long) -> Unit,
  onCreateNew: () -> Unit,
  onDismiss: () -> Unit,
) {
  Card(
    colors = CardDefaults.cardColors(containerColor = SurfaceElevatedDark),
    border = BorderStroke(1.dp, ChangedAmber.copy(alpha = 0.6f)),
    shape = RoundedCornerShape(16.dp),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = ChangedAmber)
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            review.suggestedTitle,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          Text(
            "${appDisplayLabel(review.appPackage)} • ${review.chatLabel} • ${formatTimestamp(review.messageTimestamp)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Surface(color = ChangedAmberContainer, shape = RoundedCornerShape(8.dp)) {
        Text(
          text = review.reason,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
          style = MaterialTheme.typography.labelMedium,
          color = ChangedAmber,
        )
      }

      Surface(
        color = SurfaceDark,
        border = BorderStroke(1.dp, OutlineDark),
        shape = RoundedCornerShape(10.dp),
      ) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            "${review.sender} wrote:",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            "\"${review.sourceMessage}\"",
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
          )
          val proposed =
            CommitmentPipeline.formatSchedule(
              review.proposedDateIso,
              review.proposedTime24,
              review.proposedVenue,
            )
          Text(
            "Extracted (${review.proposedAction}): $proposed",
            style = MaterialTheme.typography.labelSmall,
            color = AccentMint,
          )
        }
      }

      if (sameChatPlans.isNotEmpty()) {
        Text(
          "Apply update to existing commitment:",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          sameChatPlans.forEach { candidate ->
            val isPrimary = candidate.id == review.candidateCommitmentId
            if (isPrimary) {
              Button(
                onClick = { onConfirmExisting(candidate.id) },
                colors = ButtonDefaults.buttonColors(containerColor = AccentMint),
              ) {
                Text("Update \"${candidate.title}\"", fontWeight = FontWeight.Bold)
              }
            } else {
              OutlinedButton(onClick = { onConfirmExisting(candidate.id) }) {
                Text("Update \"${candidate.title}\"")
              }
            }
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        OutlinedButton(onClick = onCreateNew) {
          Text("Create New")
        }
        TextButton(onClick = onDismiss) {
          Text("Dismiss", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
  }
}
