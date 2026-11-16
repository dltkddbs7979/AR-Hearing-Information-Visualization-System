package com.example.augmented_reality.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.augmented_reality.presentation.camera.ConversationScreen
import com.example.augmented_reality.presentation.home.HomeScreen
import com.example.augmented_reality.presentation.settings.SettingsScreen

@Composable
fun ArHearingApp() {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = "home") {
        composable("home") {
            HomeScreen(
                onStart = { navController.navigate("conversation") },
                onSettings = { navController.navigate("settings") },
            )
        }
        composable("conversation") {
            ConversationScreen(onClose = { navController.popBackStack() })
        }
        composable("settings") {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
    }
}
