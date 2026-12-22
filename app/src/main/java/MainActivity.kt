package com.mira.connector

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.mira.connector.ui.MainScreen
import com.mira.connector.ui.PermissionsScreen
import com.mira.connector.ui.SettingsScreen
import com.mira.connector.ui.theme.MiraTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null && intent.getBooleanExtra("start_agent", false)) {
            com.mira.connector.service.AgentForegroundService.start(this)
        }
        setContent {
            MiraTheme {
                val nav = rememberNavController()
                NavHost(navController = nav, startDestination = "main") {
                    composable("main") {
                        MainScreen(
                            onOpenSettings = { nav.navigate("settings") },
                            onOpenPermissions = { nav.navigate("permissions") }
                        )
                    }
                    composable("settings") {
                        SettingsScreen(onBack = { nav.popBackStack() })
                    }
                    composable("permissions") {
                        PermissionsScreen(onBack = { nav.popBackStack() })
                    }
                }
            }
        }
    }
}
