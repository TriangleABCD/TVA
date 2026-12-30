package com.tva.app

import android.net.Uri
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
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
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
                    viewModel.playRequests.collect { req ->
                        val encodedTitle = Uri.encode(req.title)
                        val encodedUrl = Uri.encode(req.streamUrl)
                        navController.navigate("player/$encodedTitle/$encodedUrl")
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
                                    navController.navigate("player/${Uri.encode(title)}/${Uri.encode(url)}")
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
                        composable(
                            route = "player/{title}/{url}",
                            arguments = listOf(
                                navArgument("title") { type = NavType.StringType },
                                navArgument("url") { type = NavType.StringType },
                            ),
                        ) { entry ->
                            val title = Uri.decode(entry.arguments?.getString("title").orEmpty())
                            val url = Uri.decode(entry.arguments?.getString("url").orEmpty())
                            PlayerScreen(
                                title = title,
                                streamUrl = url,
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
