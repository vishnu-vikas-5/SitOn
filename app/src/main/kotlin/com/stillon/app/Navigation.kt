package com.stillon.app

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Rule
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.stillon.app.domain.pipeline.PipelineOutcome
import com.stillon.app.ui.StillOnViewModel
import com.stillon.app.ui.components.StillOnBackground
import com.stillon.app.ui.screens.DemoScreen
import com.stillon.app.ui.screens.DetailScreen
import com.stillon.app.ui.screens.NeedsReviewScreen
import com.stillon.app.ui.screens.OnboardingScreen
import com.stillon.app.ui.screens.TodayScreen
import com.stillon.app.ui.theme.BurgundyInk
import com.stillon.app.ui.theme.ButterSurface
import com.stillon.app.ui.theme.CoralAccent
import com.stillon.app.ui.theme.OutlineDark
import com.stillon.app.ui.theme.SurfaceDark
import com.stillon.app.ui.theme.SurfaceElevatedDark

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainNavigation(
  pendingSharedText: String? = null,
  pendingSharedFileUri: Uri? = null,
  onConsumeShared: () -> Unit = {},
  viewModel: StillOnViewModel = viewModel(),
) {
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val openReviewCount by viewModel.openReviewCount.collectAsStateWithLifecycle()
  val monitoredChats by viewModel.monitoredChats.collectAsStateWithLifecycle()
  val initialKey = if (settings.onboardingCompleted) TodayRoute else OnboardingRoute
  val backStack = rememberNavBackStack(initialKey)

  val currentKey = backStack.lastOrNull()
  val bottomBar: @Composable () -> Unit = {
    val navColors =
      NavigationBarItemDefaults.colors(
        selectedIconColor = ButterSurface,
        selectedTextColor = BurgundyInk,
        indicatorColor = BurgundyInk,
        unselectedIconColor = BurgundyInk.copy(alpha = 0.78f),
        unselectedTextColor = BurgundyInk.copy(alpha = 0.78f),
      )
    Column {
      HorizontalDivider(thickness = 1.5.dp, color = BurgundyInk)
      NavigationBar(containerColor = ButterSurface, tonalElevation = 0.dp) {
        NavigationBarItem(
          selected = currentKey == TodayRoute,
          onClick = {
            if (currentKey != TodayRoute) {
              backStack.clear()
              backStack.add(TodayRoute)
            }
          },
          colors = navColors,
          icon = { Icon(Icons.Rounded.CalendarMonth, contentDescription = "Today") },
          label = { Text("Today", fontWeight = FontWeight.Bold) },
        )
        NavigationBarItem(
          selected = currentKey == NeedsReviewRoute,
          onClick = {
            if (currentKey != NeedsReviewRoute) {
              backStack.clear()
              backStack.add(TodayRoute)
              backStack.add(NeedsReviewRoute)
            }
          },
          colors = navColors,
          icon = {
            BadgedBox(
              badge = {
                if (openReviewCount > 0) {
                  Badge(containerColor = CoralAccent, contentColor = ButterSurface) {
                    Text(openReviewCount.toString(), fontWeight = FontWeight.Bold)
                  }
                }
              }
            ) {
              Icon(Icons.AutoMirrored.Rounded.Rule, contentDescription = "Needs Review")
            }
          },
          label = { Text("Needs Review", fontWeight = FontWeight.Bold) },
        )
      }
    }
  }

  StillOnBackground {
    NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<OnboardingRoute> {
          OnboardingScreen(
            viewModel = viewModel,
            onContinue = {
              backStack.clear()
              backStack.add(TodayRoute)
            },
            onOpenDemo = { backStack.add(DemoRoute) },
          )
        }
        entry<TodayRoute> {
          TodayScreen(
            viewModel = viewModel,
            onCommitmentClick = { id -> backStack.add(DetailRoute(id)) },
            onOpenNeedsReview = {
              backStack.clear()
              backStack.add(TodayRoute)
              backStack.add(NeedsReviewRoute)
            },
            onOpenOnboarding = { backStack.add(OnboardingRoute) },
            onOpenDemoMode = { backStack.add(DemoRoute) },
            bottomBar = bottomBar,
          )
        }
        entry<DetailRoute> { route ->
          DetailScreen(
            commitmentId = route.commitmentId,
            viewModel = viewModel,
            onBack = { backStack.removeLastOrNull() },
          )
        }
        entry<NeedsReviewRoute> {
          NeedsReviewScreen(
            viewModel = viewModel,
            bottomBar = bottomBar,
          )
        }
        entry<DemoRoute> {
          DemoScreen(
            viewModel = viewModel,
            onBack = { backStack.removeLastOrNull() },
          )
        }
      },
    )
  }

  if (!pendingSharedText.isNullOrBlank() || pendingSharedFileUri != null) {
    var selectedChat by remember(pendingSharedText, pendingSharedFileUri) {
      mutableStateOf(monitoredChats.firstOrNull()?.chatTitle ?: "Shared Chat")
    }
    AlertDialog(
      onDismissRequest = onConsumeShared,
      containerColor = SurfaceElevatedDark,
      title = {
        Text(if (pendingSharedFileUri != null) "Import Shared Chat Export" else "Import Shared Message")
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            if (pendingSharedFileUri != null) {
              "Pick the group/chat label for this shared WhatsApp chat export:"
            } else {
              "For muted or unselected chats, pick which chat this message belongs to:"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (!pendingSharedText.isNullOrBlank()) {
            Surface(
              color = SurfaceDark,
              shape = RoundedCornerShape(10.dp),
              border = androidx.compose.foundation.BorderStroke(1.dp, OutlineDark),
            ) {
              Text(
                text = "\"$pendingSharedText\"",
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                style = MaterialTheme.typography.bodySmall,
              )
            }
          }
          if (monitoredChats.isNotEmpty()) {
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              monitoredChats.forEach { chat ->
                FilterChip(
                  selected = selectedChat == chat.chatTitle,
                  onClick = { selectedChat = chat.chatTitle },
                  label = { Text(chat.chatTitle) },
                )
              }
            }
          }
          OutlinedTextField(
            value = selectedChat,
            onValueChange = { selectedChat = it },
            label = { Text("Chat label") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            if (pendingSharedFileUri != null) {
              viewModel.importRealChatFromUri(pendingSharedFileUri, selectedChat)
              backStack.clear()
              backStack.add(TodayRoute)
            } else if (!pendingSharedText.isNullOrBlank()) {
              if (pendingSharedText.contains('\n')) {
                viewModel.importPastedRealMessages(pendingSharedText, selectedChat)
                backStack.clear()
                backStack.add(TodayRoute)
              } else {
                viewModel.ingestSharedText(pendingSharedText, selectedChat) { outcome ->
                  if (outcome is PipelineOutcome.QueuedForReview) {
                    backStack.clear()
                    backStack.add(TodayRoute)
                    backStack.add(NeedsReviewRoute)
                  } else {
                    backStack.clear()
                    backStack.add(TodayRoute)
                  }
                }
              }
            }
            onConsumeShared()
          }
        ) {
          Text("Extract & Track")
        }
      },
      dismissButton = {
        TextButton(onClick = onConsumeShared) { Text("Cancel") }
      },
    )
  }
}
