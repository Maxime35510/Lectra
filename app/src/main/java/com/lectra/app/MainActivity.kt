package com.lectra.app

import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.lectra.app.ui.drive.DriveViewModel
import com.lectra.app.ui.settings.DriveActions
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.util.Log
import androidx.lifecycle.lifecycleScope
import androidx.core.view.doOnPreDraw
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import com.lectra.app.acquisition.CollaborateOffer
import com.lectra.app.acquisition.DebugAcquisitionHooks
import com.lectra.app.acquisition.OfferKind
import com.lectra.app.storage.SharedImports
import com.lectra.app.transcription.SubtitleConverter
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lectra.app.settings.DataStorePreferencesStore
import com.lectra.app.settings.ThemeMode
import com.lectra.app.ui.catalog.BlackboardCatalogScreen
import com.lectra.app.ui.catalog.BlackboardCatalogViewModel
import com.lectra.app.ui.downloads.DownloadsScreen
import com.lectra.app.ui.downloads.DownloadsViewModel
import com.lectra.app.ui.home.HomeActions
import com.lectra.app.ui.home.HomeScreen
import com.lectra.app.ui.home.ProcessScreen
import com.lectra.app.ui.transcript.TranscriptScreen
import com.lectra.app.work.JobRecord
import com.lectra.app.ui.main.MainViewModel
import com.lectra.app.ui.media.MediaViewModel
import com.lectra.app.ui.settings.SettingsScreen
import com.lectra.app.ui.settings.SettingsViewModel
import com.lectra.app.ui.theme.LectraTheme
import com.lectra.app.ui.web.BlackboardBrowserScreen
import com.lectra.app.web.BlackboardSessionViewModel
import com.lectra.app.institution.InstitutionActions
import com.lectra.app.institution.InstitutionManager
import com.lectra.app.institution.InstitutionRegistry
import com.lectra.app.ui.institution.InstitutionChoiceScreen
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import com.lectra.app.web.SessionProbe
import com.lectra.app.web.DebugSessionHooks
import com.lectra.app.work.JobStatus
import com.lectra.app.work.DuplicateCheck
import com.lectra.app.catalog.AccountKey
import com.lectra.app.media.MediaOutput
import com.lectra.app.work.ProcessingJobs
import kotlinx.coroutines.flow.MutableStateFlow

/** The five sections of the bottom navigation bar (Calendar added by the owner in Calendar milestone 1). */
enum class AppTab(val label: String, val icon: Int) {
    HOME("Home", R.drawable.ic_home),
    COURSES("Courses", R.drawable.ic_school),
    CALENDAR("Calendar", R.drawable.ic_calendar),
    DOWNLOADS("Downloads", R.drawable.ic_download),
    SETTINGS("Settings", R.drawable.ic_settings),
}

/**
 * Single activity with a bottom navigation bar. Navigation stays local: five
 * tabs and a few full-screen pages do not justify a navigation library.
 */
class MainActivity : ComponentActivity() {

    private val preferences by lazy { DataStorePreferencesStore(applicationContext) }
    private val responsibleUse by lazy { com.lectra.app.settings.ResponsibleUseStore(applicationContext) }
    private val viewModel: MainViewModel by viewModels {
        viewModelFactory {
            initializer {
                MainViewModel(DataStorePreferencesStore(applicationContext)) { InstitutionManager.state.value?.active?.linkHosts }
            }
        }
    }
    private val sessionViewModel: BlackboardSessionViewModel by viewModels()
    private val catalogViewModel: BlackboardCatalogViewModel by viewModels()
    private val mediaViewModel: MediaViewModel by viewModels()
    private val downloadsViewModel: DownloadsViewModel by viewModels()
    private val settingsViewModel: SettingsViewModel by viewModels()
    private val driveViewModel: DriveViewModel by viewModels()
    private val calendarViewModel: com.lectra.app.ui.calendar.CalendarViewModel by viewModels()

    /** Restarts uploads waiting for Wi-Fi as soon as the phone is on an unmetered network (while Lectra is open). */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) {
                downloadsViewModel.onUnmeteredNetwork()
            }
        }
    }
    private val sessionProbe by lazy { SessionProbe(sessionViewModel) }

    /** Institution whose session was last checked by [checkSession]. */
    private var checkedInstitution: String? = null

    /** Incremented when a notification asks to show Downloads. */
    private val openDownloadsRequests = MutableStateFlow(0)
    private val shareTranscriptRequests = MutableStateFlow<String?>(null)

    /** Incremented when a file arrives from Android's Share menu: opens New lecture. */
    private val sharedFileRequests = MutableStateFlow(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Institutions (and the one-time migration of an earlier PSB Academy install), off the main thread.
        lifecycleScope.launch { InstitutionManager.ensureLoaded(applicationContext) }

        // Only consume the launch intent once (not again after rotation).
        if (savedInstanceState == null) {
            handleShareIntent(intent)
            handleOpenDownloads(intent)
            handleShareTranscript(intent)
        }
        // Show Home as connected or not according to the active institution's real session,
        // checked again whenever another institution becomes active. Started just after the
        // first frame: the WebView and its cookie store load Chromium on the main thread,
        // which delayed Lectra's first screen (Phase 7.8 measurement).
        window.decorView.doOnPreDraw { view ->
            view.post {
                if (isDestroyed) return@post
                lifecycleScope.launch {
                    DebugSessionHooks.onStart(this@MainActivity)
                    // Profiles of institutions removed while in use are deleted before any WebView exists.
                    InstitutionActions(applicationContext).deletePendingProfiles()
                    InstitutionManager.state.filterNotNull().map { it.active?.id }.distinctUntilChanged().collect { id ->
                        checkSession(InstitutionManager.state.value, id, firstCheck = savedInstanceState == null)
                    }
                }
            }
        }

        setContent {
            val prefs by preferences.preferences.collectAsStateWithLifecycle(initialValue = null)
            val dark = when (prefs?.theme ?: ThemeMode.SYSTEM) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LectraTheme(darkTheme = dark) {
                // Responsible Use Agreement: nothing of Lectra is shown before it is accepted
                // (every build and institution). Accounts, sessions and files are untouched.
                val agreement by remember { responsibleUse.acceptance.map<_, AgreementGate>(AgreementGate::Loaded) }
                    .collectAsStateWithLifecycle(initialValue = AgreementGate.Loading)
                when (val gate = agreement) {
                    AgreementGate.Loading -> {
                        androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize()) {}
                        return@LectraTheme
                    }
                    is AgreementGate.Loaded -> if (!com.lectra.app.settings.ResponsibleUseAgreement.isAccepted(gate.acceptance?.version)) {
                        com.lectra.app.ui.settings.ResponsibleUseScreen(onAccept = { lifecycleScope.launch { responsibleUse.accept() } })
                        return@LectraTheme
                    }
                }
                // Institution: nothing Blackboard-related is shown before one is chosen (first launch,
                // or after the active institution was removed). Files and history stay untouched.
                val institutions by InstitutionManager.state.collectAsStateWithLifecycle()
                val registry = institutions
                if (registry == null) {
                    androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize()) {}
                    return@LectraTheme
                }
                val active = registry.active
                if (active == null) {
                    InstitutionChoiceScreen(registry)
                    return@LectraTheme
                }
                val main by viewModel.state.collectAsStateWithLifecycle()
                val media by mediaViewModel.state.collectAsStateWithLifecycle()
                val session by sessionViewModel.state.collectAsStateWithLifecycle()
                val live by ProcessingJobs.state.collectAsStateWithLifecycle()
                val downloads by downloadsViewModel.state.collectAsStateWithLifecycle()
                val catalog by catalogViewModel.state.collectAsStateWithLifecycle()
                val drive by driveViewModel.state.collectAsStateWithLifecycle()
                val calendar by calendarViewModel.state.collectAsStateWithLifecycle()
                // The calendar of the active institution and Blackboard account (or the last identified one).
                LaunchedEffect(active.id, catalog.accountKey) { calendarViewModel.bind(active, catalog.accountKey) }
                // Google's own screens (account choice, consent, Drive Picker).
                val googleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
                    if (result.resultCode == RESULT_OK) driveViewModel.onResult(result.data) else driveViewModel.onCancelled()
                }
                val launchGoogle: (PendingIntent) -> Unit = { googleLauncher.launch(IntentSenderRequest.Builder(it).build()) }
                // Google's folder picker needs a long press to select a folder: say so first.
                var pickerHintFor by remember { mutableStateOf<String?>(null) }
                pickerHintFor?.let { email ->
                    com.lectra.app.ui.drive.DrivePickerHint(
                        email = email,
                        onOpen = {
                            pickerHintFor = null
                            driveViewModel.pickFolder(email, launchGoogle)
                        },
                        onDismiss = { pickerHintFor = null },
                    )
                }
                var tab by rememberSaveable { mutableStateOf(AppTab.HOME) }
                // Never save a browser URL: it can carry a short-lived Collaborate token.
                var browserUrl by remember { mutableStateOf<String?>(null) }
                var playerVisible by remember { mutableStateOf(false) }
                var setupOpen by rememberSaveable { mutableStateOf(false) }
                var pendingRecordings by remember { mutableStateOf<List<com.lectra.app.model.BlackboardRecording>>(emptyList()) }
                // Confirmations given in New lecture, handed to the next enqueue (Phase 7.6).
                var confirmation by remember { mutableStateOf(emptySet<String>() to false) }
                var transcriptJobId by rememberSaveable { mutableStateOf<String?>(null) }
                var autoShareJobId by remember { mutableStateOf<String?>(null) }
                val shareRequest by shareTranscriptRequests.collectAsStateWithLifecycle()
                LaunchedEffect(shareRequest) {
                    shareRequest?.let { id ->
                        transcriptJobId = id
                        autoShareJobId = id
                        shareTranscriptRequests.value = null
                    }
                }

                val sharedFiles by sharedFileRequests.collectAsStateWithLifecycle()
                var handledSharedFiles by rememberSaveable { mutableIntStateOf(0) }
                LaunchedEffect(sharedFiles) {
                    if (sharedFiles != handledSharedFiles) {
                        handledSharedFiles = sharedFiles
                        transcriptJobId = null
                        tab = AppTab.HOME
                        setupOpen = true
                    }
                }

                val openDownloads by openDownloadsRequests.collectAsStateWithLifecycle()
                LaunchedEffect(openDownloads) { if (openDownloads > 0) tab = AppTab.DOWNLOADS }
                // A link shared from another app brings the user to Home, exactly once.
                var handledShareEventId by rememberSaveable { mutableIntStateOf(0) }
                LaunchedEffect(main.shareEventId) {
                    if (main.shareEventId != handledShareEventId) {
                        handledShareEventId = main.shareEventId
                        tab = AppTab.HOME
                    }
                }
                BackHandler(enabled = browserUrl == null && tab != AppTab.HOME) { tab = AppTab.HOME }

                val openBrowser = { url: String -> browserUrl = url }
                val signedOut = {
                    sessionProbe.stop()
                    sessionViewModel.onSignedOut()
                }

                val url = browserUrl
                if (url != null) {
                    BlackboardBrowserScreen(
                        institution = active,
                        initialUrl = url,
                        sessionViewModel = sessionViewModel,
                        onClose = { browserUrl = null },
                    )
                    return@LectraTheme
                }
                val transcriptJob = transcriptJobId?.let { id -> downloads.jobs.firstOrNull { it.id == id } }
                val transcriptFile = transcriptJob?.transcript
                if (transcriptJob != null && transcriptFile != null) {
                    TranscriptScreen(
                        transcriptJob, transcriptFile,
                        autoShare = autoShareJobId == transcriptJob.id,
                        onAutoShared = { autoShareJobId = null },
                        onClose = { transcriptJobId = null },
                    )
                    return@LectraTheme
                }
                if (setupOpen) {
                    ProcessScreen(
                        media = media,
                        recording = main.selectedRecording,
                        recordingAccountKnown = AccountKey.isKnown(catalog.accountKey),
                        recordingDuplicate = main.selectedRecording?.let { selected ->
                            catalog.accountKey?.takeIf(AccountKey::isKnown)?.let { key ->
                                DuplicateCheck.find(
                                    catalog.jobs,
                                    DuplicateCheck.recording(active.id, key, selected.id),
                                    listOfNotNull(
                                        MediaOutput.VIDEO_MP4.takeIf { main.outputs.video },
                                        MediaOutput.AUDIO_M4A.takeIf { main.outputs.audio },
                                        MediaOutput.TRANSCRIPT_TXT.takeIf { main.outputs.transcript },
                                    ).toSet(),
                                )
                            }
                        } ?: DuplicateCheck.Result.None,
                        extraRecordings = pendingRecordings.size,
                        permission = main.selectedRecording?.let { first ->
                            com.lectra.app.acquisition.PermissionRequest.of(listOf(first) + pendingRecordings, catalog.access)
                        },
                        onConfirmPermission = { modules, conditions -> confirmation = modules to conditions },
                        outputs = main.outputs,
                        queueBusy = live.running || downloads.queuedIds.isNotEmpty(),
                        onToggle = viewModel::onOutputToggled,
                        onFolderPicked = settingsViewModel::onFolderPicked,
                        onDestination = viewModel::onDestinationSelected,
                        onConnectDrive = { driveViewModel.connect(launchGoogle) },
                        onChooseDriveFolder = { email -> pickerHintFor = email },
                        onUseAccount = driveViewModel::setActive,
                        driveSimulated = drive.simulated,
                        onStart = { allow ->
                            mediaViewModel.enqueue(allow) {
                                setupOpen = false
                                tab = AppTab.DOWNLOADS
                            }
                        },
                        onStartRecordings = { again, onProblem ->
                            main.selectedRecording?.let { first ->
                                val all = listOf(first) + pendingRecordings
                                val (modules, conditions) = confirmation
                                confirmation = emptySet<String>() to false
                                mediaViewModel.enqueueRecordings(
                                    recordings = all,
                                    institution = catalog.institution,
                                    accountKey = catalog.accountKey,
                                    outputs = main.outputs,
                                    destination = main.destination,
                                    allowAgain = if (again) all.map { it.id }.toSet() else emptySet(),
                                    confirmModules = modules,
                                    acceptConditions = conditions,
                                ) { queued, problem ->
                                    if (queued > 0) {
                                        pendingRecordings = emptyList()
                                        viewModel.clearRecording()
                                        setupOpen = false
                                        tab = AppTab.DOWNLOADS
                                    }
                                    problem?.let { if (queued == 0) onProblem(it) else Toast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show() }
                                }
                            }
                        },
                        onClose = {
                            pendingRecordings = emptyList()
                            mediaViewModel.clear()
                            viewModel.clearRecording()
                            setupOpen = false
                        },
                        onConfirmDuplicate = mediaViewModel::confirmDuplicate,
                    )
                    return@LectraTheme
                }
                (calendar.import as? com.lectra.app.ui.calendar.ImportState.Preview)?.let { preview ->
                    com.lectra.app.ui.calendar.ImportPreviewScreen(
                        plan = preview.plan,
                        onCorrect = calendarViewModel::correctInPreview,
                        onChooseZone = calendarViewModel::chooseZone,
                        onConfirm = calendarViewModel::confirmImport,
                        onCancel = calendarViewModel::cancelImport,
                    )
                    return@LectraTheme
                }
                val openTranscript = { job: JobRecord -> transcriptJobId = job.id }

                Scaffold(
                    bottomBar = {
                        if (!playerVisible) {
                            // 64 dp bar (Material 3 short navigation bar) above the system gesture area.
                            ShortNavigationBar {
                                AppTab.entries.forEach { item ->
                                    ShortNavigationBarItem(
                                        selected = tab == item,
                                        onClick = { tab = item },
                                        icon = { Icon(painterResource(item.icon), null) },
                                        label = { Text(item.label) },
                                    )
                                }
                            }
                        }
                    },
                ) { padding ->
                    // Only the navigation bar's height is used here: each screen's own
                    // top app bar still handles the status bar.
                    val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
                    Box(Modifier.fillMaxSize().padding(bottom).consumeWindowInsets(bottom)) {
                        // Short cross-fade between tabs: quick, without motion (Phase 7.8).
                        AnimatedContent(targetState = tab, transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(90)) }, label = "tab") { current ->
                            when (current) {
                                AppTab.HOME -> HomeScreen(
                                    main = main,
                                    session = session,
                                    live = live,
                                    interruptedJobs = downloads.jobs.count { it.status == JobStatus.INTERRUPTED },
                                    queuedJobs = downloads.queuedIds.size,
                                    recentTranscripts = downloads.jobs
                                        .filter { it.status == JobStatus.COMPLETED && it.transcript?.partial == false }
                                        .sortedByDescending { it.finishedAt ?: 0 }.take(3),
                                    newRecordings = catalog.snapshot.recordings.values.flatten()
                                        .filter { it.id in catalog.snapshot.newIds }.distinctBy { it.id },
                                    drive = drive,
                                    learnHost = active.learnHost,
                                    actions = HomeActions(
                                        onConnect = { openBrowser(active.homeUrl) },
                                        onBrowseCourses = { tab = AppTab.COURSES },
                                        onUrlChange = viewModel::onUrlChange,
                                        onOpenLink = { viewModel.onDetectLecture()?.let { openBrowser(it); true } ?: false },
                                        onFilePicked = {
                                            viewModel.clearRecording()
                                            mediaViewModel.onFileChosen(it)
                                            setupOpen = true
                                        },
                                        onOpenDownloads = { tab = AppTab.DOWNLOADS },
                                        onOpenTranscript = openTranscript,
                                        onConnectDrive = { driveViewModel.connect(launchGoogle) },
                                    ),
                                )
                                // A new institution gets a new hidden WebView in its own profile.
                                AppTab.COURSES -> androidx.compose.runtime.key(active.id) {
                                  BlackboardCatalogScreen(
                                    institution = active,
                                    viewModel = catalogViewModel,
                                    sessionViewModel = sessionViewModel,
                                    onConnect = { openBrowser(active.homeUrl) },
                                    onUseRecording = { recording ->
                                        pendingRecordings = emptyList()
                                        mediaViewModel.clear()
                                        viewModel.onRecordingSelected(recording)
                                        setupOpen = true
                                    },
                                    onProcessSelection = { recordings ->
                                        val first = recordings.firstOrNull()
                                        if (first != null) {
                                            mediaViewModel.clear()
                                            pendingRecordings = recordings.drop(1)
                                            viewModel.onRecordingSelected(first)
                                            setupOpen = true
                                        }
                                    },
                                    onBrowserVisibleChange = { playerVisible = it },
                                  )
                                }
                                AppTab.CALENDAR -> com.lectra.app.ui.calendar.CalendarScreen(calendarViewModel)
                                AppTab.DOWNLOADS -> DownloadsScreen(
                                    downloadsViewModel,
                                    onOpenTranscript = openTranscript,
                                    onReconnect = { job -> driveViewModel.reconnect(job, launchGoogle) },
                                )
                                AppTab.SETTINGS -> SettingsScreen(
                                    viewModel = settingsViewModel,
                                    institutions = registry,
                                    sessionState = session,
                                    onConnectBlackboard = { openBrowser(active.homeUrl) },
                                    onBlackboardSignedOut = signedOut,
                                    drive = drive,
                                    driveActions = DriveActions(
                                        connect = { driveViewModel.connect(launchGoogle) },
                                        setActive = driveViewModel::setActive,
                                        chooseFolder = { email -> pickerHintFor = email },
                                        useDefaultFolder = driveViewModel::useDefaultFolder,
                                        disconnect = driveViewModel::disconnect,
                                        dismissMessage = driveViewModel::dismissMessage,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Debug builds only: cookie metadata (never values) for session diagnostics.
        DebugSessionHooks.reportIfRequested(this)
        // Debug builds only (a stub returns null in release): one diagnostic
        // run of the real off-screen Collaborate offer, logging only its category.
        DebugAcquisitionHooks.takeProbe(this)?.let { (course, recording) ->
            lifecycleScope.launch {
                val institution = InstitutionManager.ensureLoaded(applicationContext).active ?: return@launch
                val result = runCatching { CollaborateOffer.request(this@MainActivity, institution, course, recording, OfferKind.RECORDING) }
                Log.i("LectraProbe", "Collaborate offer: ${result.getOrNull() ?: result.exceptionOrNull()?.javaClass?.simpleName}")
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
        handleOpenDownloads(intent)
        handleShareTranscript(intent)
    }

    override fun onStart() {
        super.onStart()
        runCatching { getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(networkCallback) }
    }

    override fun onStop() {
        runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(networkCallback) }
        super.onStop()
    }

    override fun onDestroy() {
        sessionProbe.stop()
        super.onDestroy()
    }

    /**
     * Checks the session of the active institution [activeId]: shown as saved
     * when its own profile holds Blackboard cookies, then confirmed by the
     * off-screen probe. After a switch, the previous institution's state is
     * never shown for the new one.
     */
    private fun checkSession(registry: InstitutionRegistry?, activeId: String?, firstCheck: Boolean) {
        if (isDestroyed || checkedInstitution == activeId) return
        val switching = checkedInstitution != null
        val previous = checkedInstitution
        checkedInstitution = activeId
        // Recreated activity (rotation): the session state of this institution is already known.
        if (previous == null && !firstCheck && sessionViewModel.state.value != com.lectra.app.web.BlackboardSessionState.NOT_CHECKED) return
        sessionProbe.stop()
        if (switching) sessionViewModel.reset()
        val institution = registry?.find(activeId) ?: return sessionViewModel.reset()
        val stored = sessionProbe.hasStoredSession(institution, registry.sharedSessionOwner)
        sessionViewModel.onStoredSession(stored)
        if (stored) sessionProbe.start(this, institution) else sessionViewModel.onProbeSkipped()
    }

    private fun handleOpenDownloads(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_DOWNLOADS, false) == true) {
            intent.removeExtra(EXTRA_OPEN_DOWNLOADS)
            openDownloadsRequests.value += 1
        }
    }

    /** "Share TXT" from the final notification when the transcript is only on Drive. */
    private fun handleShareTranscript(intent: Intent?) {
        val id = intent?.getStringExtra(EXTRA_SHARE_TRANSCRIPT) ?: return
        intent.removeExtra(EXTRA_SHARE_TRANSCRIPT)
        // A job ID is a UUID; anything else is ignored.
        if (id.length <= 64 && id.all { it.isLetterOrDigit() || it == '-' }) shareTranscriptRequests.value = id
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val stream = sharedStream(intent)
        if (stream != null) {
            // A shared audio, video or captions file. The URI is untrusted:
            // SharedImports accepts only another app's content:// URI.
            intent.removeExtra(Intent.EXTRA_STREAM)
            viewModel.clearRecording()
            if (stream == UNSUPPORTED_SHARE) {
                mediaViewModel.onUnsupportedShare()
            } else if (SharedImports.isAcceptableShare(this, stream)) {
                mediaViewModel.onSharedFile(stream)
            } else {
                mediaViewModel.onUnsupportedShare()
            }
            sharedFileRequests.value += 1
            return
        }
        if (intent.type != "text/plain") return
        // Shared text is untrusted; the ViewModel extracts and validates the link.
        viewModel.onSharedText(intent.getStringExtra(Intent.EXTRA_TEXT))
        // Do not keep a temporary Collaborate credential in the Activity intent.
        intent.removeExtra(Intent.EXTRA_TEXT)
    }

    private fun sharedStream(intent: Intent): Uri? {
        val type = intent.type?.lowercase().orEmpty()
        // Some phones register .vtt files as application/octet-stream (measured on the
        // owner's phone), so that type is accepted, but only for a .vtt or .srt name.
        val generic = type == "text/plain" || type == "application/octet-stream"
        val fileType = type.startsWith("audio/") || type.startsWith("video/") || SubtitleConverter.isSubtitleMime(type) || generic
        if (!fileType) return null
        val uri = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        } ?: return null
        // A plain-text or generic file is accepted only for captions (.vtt, .srt).
        if (generic) {
            val name = runCatching { SharedImports.nameAndSize(contentResolver, uri).first }.getOrNull()
            if (!SubtitleConverter.isSubtitleName(name)) return if (type == "text/plain") null else UNSUPPORTED_SHARE
        }
        return uri
    }

    companion object {
        /** Marker for a shared file Lectra cannot use (never read or copied). */
        private val UNSUPPORTED_SHARE: Uri = Uri.EMPTY

        const val EXTRA_OPEN_DOWNLOADS = "com.lectra.app.extra.OPEN_DOWNLOADS"
        const val EXTRA_SHARE_TRANSCRIPT = "com.lectra.app.extra.SHARE_TRANSCRIPT"
    }
}

/** Whether the Responsible Use Agreement was read from storage yet. */
private sealed interface AgreementGate {
    data object Loading : AgreementGate
    data class Loaded(val acceptance: com.lectra.app.settings.AgreementAcceptance?) : AgreementGate
}
