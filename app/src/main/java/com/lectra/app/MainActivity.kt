package com.lectra.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lectra.app.ui.main.MainScreen
import com.lectra.app.ui.main.MainViewModel
import com.lectra.app.ui.settings.SettingsScreen
import com.lectra.app.ui.theme.LectraTheme

/**
 * Single activity. Navigation between the two screens is a simple saved
 * boolean: a navigation library is not justified for two screens.
 */
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Only consume the launch intent once (not again after rotation).
        if (savedInstanceState == null) handleShareIntent(intent)

        setContent {
            LectraTheme {
                val state by viewModel.state.collectAsStateWithLifecycle()
                var showSettings by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = showSettings) { showSettings = false }

                // A link shared while Settings is open brings the user back to the
                // main screen. The handled id survives rotation, so each share
                // event acts exactly once.
                var handledShareEventId by rememberSaveable { mutableIntStateOf(0) }
                LaunchedEffect(state.shareEventId) {
                    if (state.shareEventId != handledShareEventId) {
                        handledShareEventId = state.shareEventId
                        showSettings = false
                    }
                }

                if (showSettings) {
                    SettingsScreen(onBack = { showSettings = false })
                } else {
                    MainScreen(
                        state = state,
                        onUrlChange = viewModel::onUrlChange,
                        onDetectLecture = viewModel::onDetectLecture,
                        onModeSelected = viewModel::onModeSelected,
                        onOutputToggled = viewModel::onOutputToggled,
                        onDestinationSelected = viewModel::onDestinationSelected,
                        onOpenSettings = { showSettings = true },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        // Shared text is untrusted; the ViewModel extracts and validates the link.
        viewModel.onSharedText(intent.getStringExtra(Intent.EXTRA_TEXT))
    }
}
