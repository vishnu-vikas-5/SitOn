package com.stillon.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Rule
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.stillon.app.ui.StillOnViewModel
import com.stillon.app.ui.screens.DemoScreen
import com.stillon.app.ui.screens.DetailScreen
import com.stillon.app.ui.screens.NeedsReviewScreen
import com.stillon.app.ui.screens.OnboardingScreen
import com.stillon.app.ui.screens.TodayScreen
import com.stillon.app.ui.theme.SurfaceDark

@Composable
fun MainNavigation(viewModel: StillOnViewModel = viewModel()) {
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val openReviewCount by viewModel.openReviewCount.collectAsStateWithLifecycle()
  val initialKey = if (settings.onboardingCompleted) TodayRoute else OnboardingRoute
  val backStack = rememberNavBackStack(initialKey)

  val currentKey = backStack.lastOrNull()
  val bottomBar: @Composable () -> Unit = {
    NavigationBar(containerColor = SurfaceDark) {
      NavigationBarItem(
        selected = currentKey == TodayRoute,
        onClick = {
          if (currentKey != TodayRoute) {
            backStack.clear()
            backStack.add(TodayRoute)
          }
        },
        icon = { Icon(Icons.Rounded.CalendarMonth, contentDescription = "Today") },
        label = { Text("Today") },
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
        icon = {
          BadgedBox(
            badge = {
              if (openReviewCount > 0) {
                Badge { Text(openReviewCount.toString()) }
              }
            }
          ) {
            Icon(Icons.AutoMirrored.Rounded.Rule, contentDescription = "Needs Review")
          }
        },
        label = { Text("Needs Review") },
      )
    }
  }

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
