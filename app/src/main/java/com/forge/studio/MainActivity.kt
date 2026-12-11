package com.forge.studio

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.forge.studio.domain.model.ForgeThemeMode
import com.forge.studio.ui.ForgeViewModel
import com.forge.studio.ui.screens.ForgeApp
import com.forge.studio.ui.theme.ForgeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: ForgeViewModel = viewModel()
            val uiState by vm.uiState.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val isDark = when (uiState.engineSettings.themeMode) {
                ForgeThemeMode.DARK -> true
                ForgeThemeMode.LIGHT -> false
                ForgeThemeMode.SYSTEM -> systemDark
            }

            LaunchedEffect(isDark) {
                val barStyle = if (isDark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
            }

            ForgeTheme(themeMode = uiState.engineSettings.themeMode) {
                ForgeApp(viewModel = vm)
            }
        }
    }
}
