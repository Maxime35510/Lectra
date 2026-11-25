package com.lectra.app

import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lectra.app.settings.DataStorePreferencesStore
import com.lectra.app.ui.main.MainScreen
import com.lectra.app.work.ProcessingJobs
import kotlinx.coroutines.flow.MutableStateFlow
import com.lectra.app.ui.media.MediaScreen
import com.lectra.app.ui.media.MediaViewModel
import com.lectra.app.ui.catalog.BlackboardCatalogScreen
import com.lectra.app.ui.catalog.BlackboardCatalogViewModel
import com.lectra.app.ui.main.MainViewModel
import com.lectra.app.ui.settings.SettingsScreen
import com.lectra.app.ui.theme.LectraTheme
import com.lectra.app.ui.web.BlackboardBrowserScreen
import com.lectra.app.web.BlackboardSessionViewModel
import com.lectra.app.web.BlackboardWebPolicy

/**
 * Single activity. Navigation remains local because the small screen set does
 * not justify a navigation library yet.
 */
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        viewModelFactory { initializer { MainViewModel(DataStorePreferencesStore(applicationContext)) } }
    }
    private val sessionViewModel: BlackboardSessionViewModel by viewModels()
    private val catalogViewModel: BlackboardCatalogViewModel by viewModels()
    private val mediaViewModel: MediaViewModel by viewModels()

    /** Incremented when a processing notification asks to show the processing screen. */
    private val openProcessingRequests = MutableStateFlow(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Only consume the launch intent once (not again after rotation).
        if (savedInstanceState == null) {
            handleShareIntent(intent)
            handleOpenProcessing(intent)
        }

        setContent {
            LectraTheme {
                val state by viewModel.state.collectAsStateWithLifecycle()
                val sessionState by sessionViewModel.state.collectAsStateWithLifecycle()
                var screen by rememberSaveable { mutableStateOf(AppScreen.MAIN) }
                // Never save a browser URL: it can carry a short-lived Collaborate token.
                var browserInitialUrl by remember { mutableStateOf<String?>(null) }
                BackHandler(enabled = screen == AppScreen.SETTINGS) { screen = AppScreen.MAIN }

                // A link shared while Settings is open brings the user back to the
                // main screen. The handled id survives rotation, so each share
                // event acts exactly once.
                val openProcessing by openProcessingRequests.collectAsStateWithLifecycle()
                LaunchedEffect(openProcessing) { if (openProcessing > 0) screen = AppScreen.MEDIA }
                val processing by ProcessingJobs.state.collectAsStateWithLifecycle()
                val mediaState by mediaViewModel.state.collectAsStateWithLifecycle()

                var handledShareEventId by rememberSaveable { mutableIntStateOf(0) }
                LaunchedEffect(state.shareEventId) {
                    if (state.shareEventId != handledShareEventId) {
                        handledShareEventId = state.shareEventId
                        screen = AppScreen.MAIN
                    }
                }

                val openBrowser = { url: String ->
                    browserInitialUrl = url
                    screen = AppScreen.BROWSER
                }
                when (screen) {
                    AppScreen.SETTINGS -> SettingsScreen(onBack = { screen = AppScreen.MAIN })
                    AppScreen.MEDIA -> MediaScreen(viewModel = mediaViewModel, onBack = { screen = AppScreen.MAIN })
                    AppScreen.BROWSER -> BlackboardBrowserScreen(
                        initialUrl = browserInitialUrl ?: BlackboardWebPolicy.BLACKBOARD_HOME,
                        sessionViewModel = sessionViewModel,
                        onClose = {
                            browserInitialUrl = null
                            screen = AppScreen.MAIN
                        },
                    )
                    AppScreen.CATALOG -> BlackboardCatalogScreen(
                        viewModel = catalogViewModel,
                        sessionViewModel = sessionViewModel,
                        onBack = { screen = AppScreen.MAIN },
                        onUseRecording = { recording ->
                            viewModel.onRecordingSelected(recording)
                            screen = AppScreen.MAIN
                        },
                    )
                    AppScreen.MAIN -> MainScreen(
                        state = state,
                        sessionState = sessionState,
                        onUrlChange = viewModel::onUrlChange,
                        onDetectLecture = {
                            viewModel.onDetectLecture()?.let(openBrowser)
                        },
                        onOutputToggled = viewModel::onOutputToggled,
                        onDestinationSelected = viewModel::onDestinationSelected,
                        onConnectBlackboard = { openBrowser(BlackboardWebPolicy.BLACKBOARD_HOME) },
                        onBrowseCourses = { openBrowser(BlackboardWebPolicy.BLACKBOARD_COURSES) },
                        onOpenMyCourses = { screen = AppScreen.CATALOG },
                        onDisconnectBlackboard = {
                            WebStorage.getInstance().deleteAllData()
                            CookieManager.getInstance().removeAllCookies {
                                CookieManager.getInstance().flush()
                                sessionViewModel.onSignedOut()
                            }
                        },
                        onOpenSettings = { screen = AppScreen.SETTINGS },
                        onOpenLocalMedia = { screen = AppScreen.MEDIA },
                        processing = processing,
                        interruptedTitle = mediaState.resumable?.title?.takeUnless { processing.running },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
        handleOpenProcessing(intent)
    }

    private fun handleOpenProcessing(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_PROCESSING, false) == true) {
            intent.removeExtra(EXTRA_OPEN_PROCESSING)
            openProcessingRequests.value += 1
        }
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        // Shared text is untrusted; the ViewModel extracts and validates the link.
        viewModel.onSharedText(intent.getStringExtra(Intent.EXTRA_TEXT))
        // Do not keep a temporary Collaborate credential in the Activity intent.
        intent.removeExtra(Intent.EXTRA_TEXT)
    }

    private enum class AppScreen { MAIN, SETTINGS, BROWSER, CATALOG, MEDIA }

    companion object {
        const val EXTRA_OPEN_PROCESSING = "com.lectra.app.extra.OPEN_PROCESSING"
    }
}
