package com.tva.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.tva.app.ui.TvaMainViewModel
import com.tva.app.ui.screens.HomeScreen
import com.tva.app.ui.screens.PlayerScreen
import com.tva.app.ui.screens.TemPadSettingsScreen
import com.tva.core.designsystem.components.TvaStatusPill
import com.tva.core.designsystem.theme.TvaTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TvaTheme {
                val navController = rememberNavController()
                val viewModel: TvaMainViewModel = hiltViewModel()
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()

                LaunchedEffect(Unit) {
                    viewModel.openPlayerSignal.collect {
                        navController.navigate("player") {
                            launchSingleTop = true
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = "home",
                    ) {
                        composable("home") {
                            HomeScreen(
                                uiState = uiState,
                                onPlayDemo = { title, url ->
                                    viewModel.openPlayback(title, url)
                                },
                                onOpenTemPadSettings = { navController.navigate("tempad") },
                                onProbeDemo = { viewModel.probeDemoStream() },
                                onScenePillClick = { pillName ->
                                    viewModel.showPill(
                                        icon = "✨",
                                        text = "「$pillName」场景非空气荐片将在 M2 接入当前可用源池",
                                    )
                                },
                            )
                        }
                        composable("tempad") {
                            TemPadSettingsScreen(
                                uiState = uiState,
                                onTestLlm = { viewModel.testLlmConnection() },
                                onBack = { navController.popBackStack() },
                            )
                        }
                        composable("player") {
                            val target = uiState.activePlayback
                            PlayerScreen(
                                title = target?.title ?: TvaMainViewModel.DEMO_HLS_STREAM_TITLE,
                                streamUrl = target?.streamUrl ?: TvaMainViewModel.DEMO_HLS_STREAM_URL,
                                playerFactory = viewModel.playerFactory,
                                onBack = { navController.popBackStack() },
                            )
                        }
                    }

                    // Global L1 Status Pill (top-right, non-intrusive)
                    val pill = uiState.activeStatusPill
                    TvaStatusPill(
                        visible = pill != null,
                        icon = pill?.icon.orEmpty(),
                        text = pill?.text.orEmpty(),
                        isWarning = pill?.isWarning == true,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 28.dp, end = 48.dp),
                    )
                }
            }
        }
    }
}
