package com.nazatric.extractxiso

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.nazatric.extractxiso.core.DestinationSelection
import com.nazatric.extractxiso.core.MainViewModel
import com.nazatric.extractxiso.core.SettingsViewModel
import com.nazatric.extractxiso.core.SourceSelection
import com.nazatric.extractxiso.ui.ExtractXisoApp
import com.nazatric.extractxiso.ui.Navigator
import com.nazatric.extractxiso.ui.Route
import com.nazatric.extractxiso.ui.theme.ExtractXisoTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private val settingsViewModel: SettingsViewModel by viewModels()

    private var route by mutableStateOf<Route>(Route.Main)

    private val pickImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        viewModel.onSourcePicked(SourceSelection.Document(uri.toString(), displayNameOf(uri.toString())))
    }

    private val pickFolderSource = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        persist(uri)
        viewModel.onSourcePicked(SourceSelection.Folder(uri.toString(), displayNameOf(uri.toString())))
    }

    private val pickDestination = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        persist(uri)
        viewModel.onDestinationPicked(DestinationSelection(uri.toString(), displayNameOf(uri.toString())))
    }

    private val pickManyImages = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        val destination = viewModel.ui.value.destination
        val target = viewModel.ui.value.target
        if (destination == null || target == null) {
            viewModel.onSourcePicked(
                SourceSelection.Document(uris.first().toString(), displayNameOf(uris.first().toString())),
            )
            return@registerForActivityResult
        }
        uris.forEach { uri ->
            runCatching {
                contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        viewModel.enqueueAll(
            uris.map { SourceSelection.Document(it.toString(), displayNameOf(it.toString())) },
            destination,
            target,
        )
    }

    private fun persist(uri: android.net.Uri) {
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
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
                Navigator(route = route, onRouteChange = { route = it }) {
                    ExtractXisoApp(
                        route = route,
                        onRouteChange = { route = it },
                        ui = ui,
                        queue = queue,
                        running = running,
                        viewModel = viewModel,
                        settingsViewModel = settingsViewModel,
                        settings = settings,
                        onPickImage = { pickImage.launch(arrayOf("*/*")) },
                        onPickManyImages = { pickManyImages.launch(arrayOf("*/*")) },
                        onPickFolderSource = { pickFolderSource.launch(null) },
                        onPickDestination = { pickDestination.launch(null) },
                        onStartQueue = { viewModel.startQueue() },
                        onCancelQueue = { viewModel.cancel() },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleIntent(intent)
    }
}
