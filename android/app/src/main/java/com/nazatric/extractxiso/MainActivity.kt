package com.nazatric.extractxiso

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.os.SystemClock
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.nazatric.extractxiso.core.DestinationSelection
import com.nazatric.extractxiso.core.MainViewModel
import com.nazatric.extractxiso.core.SettingsViewModel
import com.nazatric.extractxiso.core.SafPermissions
import com.nazatric.extractxiso.core.SourceSelection
import com.nazatric.extractxiso.telemetry.Telemetry
import com.nazatric.extractxiso.ui.ExtractXisoApp
import com.nazatric.extractxiso.ui.Route
import com.nazatric.extractxiso.ui.theme.ExtractXisoTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private val settingsViewModel: SettingsViewModel by viewModels()

    private var route by mutableStateOf<Route>(Route.Main)

    // Debug-only SAF pick telemetry: kind + round-trip duration per picker.
    private var safLaunchKind = ""
    private var safLaunchAt = 0L

    private fun trackSafLaunch(kind: String, block: () -> Unit) {
        if (BuildConfig.DEBUG) {
            safLaunchKind = kind
            safLaunchAt = SystemClock.elapsedRealtime()
        }
        block()
    }

    private fun trackSafResult(uri: android.net.Uri?, detail: String = "") {
        if (!BuildConfig.DEBUG) return
        val elapsed = if (safLaunchAt != 0L) SystemClock.elapsedRealtime() - safLaunchAt else -1L
        Telemetry.saf(
            safLaunchKind.ifEmpty { "unknown" },
            "result=${if (uri == null) "cancelled" else "granted"} uri=$uri durationMs=$elapsed $detail",
        )
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        trackSafResult(uri)
        if (uri == null) return@registerForActivityResult
        SafPermissions.persistSource(contentResolver, uri)
        viewModel.onSourcePicked(SourceSelection.Document(uri.toString(), displayNameOf(uri.toString())))
    }

    private val pickFolderSource = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        trackSafResult(uri)
        if (uri == null) return@registerForActivityResult
        // Source trees are read-only: never force a write grant onto them.
        SafPermissions.persistSource(contentResolver, uri)
        viewModel.onSourcePicked(SourceSelection.Folder(uri.toString(), displayNameOf(uri.toString())))
    }

    private val pickDestination = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        trackSafResult(uri)
        if (uri == null) return@registerForActivityResult
        SafPermissions.persistDestination(contentResolver, uri)
        viewModel.onDestinationPicked(DestinationSelection(uri.toString(), displayNameOf(uri.toString())))
    }

    private val pickManyImages = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        trackSafResult(uris?.firstOrNull(), "count=${uris?.size ?:0}")
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        val destination = viewModel.ui.value.destination
        val target = viewModel.ui.value.target
        if (destination == null || target == null) {
            viewModel.onSourcePicked(
                SourceSelection.Document(uris.first().toString(), displayNameOf(uris.first().toString())),
            )
            return@registerForActivityResult
        }
        uris.forEach { uri -> SafPermissions.persistSource(contentResolver, uri) }
        viewModel.enqueueAll(
            uris.map { SourceSelection.Document(it.toString(), displayNameOf(it.toString())) },
            destination,
            target,
        )
    }

    /**
     * The Settings default folder: a tree picker whose permission is persisted
     * so the app can write there unattended later.
     */
    private val pickDefaultOutputFolder = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        trackSafResult(uri)
        if (uri == null) return@registerForActivityResult
        SafPermissions.persistDestination(contentResolver, uri)
        settingsViewModel.setDefaultDestination(uri.toString(), displayNameOf(uri.toString()))
    }

    /**
     * Batch XEX folders: every tree that is accepted is queued with the
     * current destination and target, and the picker reopens for the next
     * one until the user backs out.  Without a destination or format yet the
     * first folder just becomes the current source, same as the single picker.
     */
    private val pickManyFolders: ActivityResultLauncher<android.net.Uri?> =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        trackSafResult(uri)
        if (uri == null) return@registerForActivityResult
        SafPermissions.persistSource(contentResolver, uri)
        val selection = SourceSelection.Folder(uri.toString(), displayNameOf(uri.toString()))
        val state = viewModel.ui.value
        val destination = state.destination
        val target = state.target
        if (destination == null || target == null) {
            viewModel.onSourcePicked(selection)
            return@registerForActivityResult
        }
        viewModel.enqueueAll(listOf(selection), destination, target)
        pickManyFolders.launch(null)
    }

    private fun displayNameOf(uri: String): String {
        val parsed = android.net.Uri.parse(uri)
        val name = runCatching {
            contentResolver.query(
                parsed,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        if (!name.isNullOrEmpty()) return name
        val id = runCatching {
            android.provider.DocumentsContract.getTreeDocumentId(parsed)
        }.getOrNull() ?: runCatching { android.provider.DocumentsContract.getDocumentId(parsed) }.getOrNull()
        return id?.substringAfterLast(':')?.ifEmpty { null } ?: parsed.lastPathSegment ?: "selection"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        splash.setKeepOnScreenCondition { false }
        if (BuildConfig.DEBUG) Telemetry.lifecycle("onCreate", "intent=${intent?.action ?: "none"}")
        viewModel.handleIntent(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.settings.collect { stored ->
                    window.addFlags(
                        if (stored.keepScreenOn) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0,
                    )
                    if (!stored.keepScreenOn) {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }
        }

        setContent {
            val ui by viewModel.ui.collectAsStateWithLifecycle()
            val queue by viewModel.queue.collectAsStateWithLifecycle()
            val running by viewModel.running.collectAsStateWithLifecycle()
            val settings by settingsViewModel.settings.collectAsStateWithLifecycle()

            ExtractXisoTheme(settings = settings) {
                ExtractXisoApp(
                    route = route,
                    onRouteChange = { route = it },
                    ui = ui,
                    queue = queue,
                    running = running,
                    viewModel = viewModel,
                    settingsViewModel = settingsViewModel,
                    settings = settings,
                    onPickImage = { trackSafLaunch("OpenDocument") { pickImage.launch(arrayOf("*/*")) } },
                    onPickManyImages = { trackSafLaunch("OpenMultipleDocuments") { pickManyImages.launch(arrayOf("*/*")) } },
                    onPickFolderSource = { trackSafLaunch("OpenDocumentTree") { pickFolderSource.launch(null) } },
                    onPickManyFolders = { trackSafLaunch("OpenDocumentTree(batch)") { pickManyFolders.launch(null) } },
                    onPickDestination = { trackSafLaunch("OpenDocumentTree(destination)") { pickDestination.launch(null) } },
                    onPickDefaultOutputFolder = { trackSafLaunch("OpenDocumentTree(default)") { pickDefaultOutputFolder.launch(null) } },
                    onClearDefaultOutputFolder = { settingsViewModel.clearDefaultDestination() },
                    onStartQueue = { viewModel.startQueue() },
                    onCancelQueue = { viewModel.cancel() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (BuildConfig.DEBUG) Telemetry.lifecycle("onResume")
    }

    override fun onPause() {
        if (BuildConfig.DEBUG) Telemetry.lifecycle("onPause")
        super.onPause()
    }

    override fun onStop() {
        if (BuildConfig.DEBUG) Telemetry.lifecycle("onStop")
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        if (BuildConfig.DEBUG) Telemetry.lifecycle("onTrimMemory", "level=$level")
        super.onTrimMemory(level)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        if (BuildConfig.DEBUG) {
            Telemetry.lifecycle(
                "onConfigurationChanged",
                "density=${newConfig.densityDpi} fontScale=${newConfig.fontScale} uiMode=${newConfig.uiMode}",
            )
        }
        super.onConfigurationChanged(newConfig)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleIntent(intent)
    }
}
