package com.stillon.app

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object OnboardingRoute : NavKey

@Serializable data object TodayRoute : NavKey

@Serializable data class DetailRoute(val commitmentId: Long) : NavKey

@Serializable data object NeedsReviewRoute : NavKey

@Serializable data object DemoRoute : NavKey
