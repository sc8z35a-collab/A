package com.nb3.studio

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nb3.studio.ui.StudioApp
import com.nb3.studio.ui.StudioViewModel
import com.nb3.studio.ui.theme.NB3StudioTheme

/**
 * Android 17 (API 37.1) MainActivity tuned for POCO F7 + HyperOS 4:
 * - True Display P3 Wide Color Gamut (`android:colorMode="wideColorGamut"`)
 * - Preferred highest refresh-rate display mode (120Hz lock on POCO F7 AMOLED)
 * - Mandatory edge-to-edge + 1-tap Immersive Fullscreen with transient swipe-in bars
 * - Native Android Photo Picker (up to 14 reference images) & Share Intent receiver
 */
class MainActivity : ComponentActivity() {

    private val viewModel: StudioViewModel by viewModels()

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 14),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importReferencesFromUris(uris)
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ ->
        // Non-blocking: batch worker executes cleanly regardless of notification grant
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        // Edge-to-edge across POCO F7 punch-hole cutout & high refresh rate hint
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        requestHighestRefreshRateMode()
        handleIncomingShareIntent(intent)

        setContent {
            val state by viewModel.persistedState.collectAsStateWithLifecycle()
            val isFullscreen by viewModel.isFullscreen.collectAsStateWithLifecycle()

            LaunchedEffect(state.darkTheme) {
                val barStyle = if (state.darkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }

            LaunchedEffect(isFullscreen) {
                applyFullscreenMode(isFullscreen)
            }

            NB3StudioTheme(darkTheme = state.darkTheme) {
                StudioApp(
                    viewModel = viewModel,
                    onPickReferences = { launchPhotoPicker() },
                    onEnsureNotificationPermission = { ensureNotificationPermission() },
                    onOpenBatterySettings = { openAppBatterySettings() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun launchPhotoPicker() {
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun openAppBatterySettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }
    }

    private fun applyFullscreenMode(fullscreen: Boolean) {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (fullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    /**
     * Android 15–17 Adaptive Refresh Rate (ARR) optimization for POCO F7 + HyperOS 4:
     * - Enables instant 120Hz touch/scroll/gesture boost (`frameRateBoostOnTouchEnabled`)
     * - Enables power-saving dynamic step-down (`isFrameRatePowerSavingsBalanced`) when static/idle
     *   (e.g. while reading prompts or awaiting 8K server synthesis) — zero latency loss, lower OLED drain.
     * - Falls back to highest-Hz display mode on Android 12–14 (API 31–34).
     */
    private fun requestHighestRefreshRateMode() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                window.frameRateBoostOnTouchEnabled = true
                window.isFrameRatePowerSavingsBalanced = true
                return
            }
            val currentDisplay = display ?: return
            val activeMode = currentDisplay.mode
            val bestMode = currentDisplay.supportedModes
                .filter {
                    it.physicalWidth == activeMode.physicalWidth &&
                        it.physicalHeight == activeMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
            if (bestMode != null && bestMode.modeId != activeMode.modeId) {
                window.attributes = window.attributes.apply {
                    preferredDisplayModeId = bestMode.modeId
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun handleIncomingShareIntent(incoming: Intent?) {
        if (incoming == null) return
        when (incoming.action) {
            Intent.ACTION_SEND -> {
                if (incoming.type?.startsWith("image/") == true) {
                    val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    } else {
                        incoming.getParcelableExtra(Intent.EXTRA_STREAM)
                    }
                    if (uri != null) viewModel.importReferencesFromUris(listOf(uri))
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                if (incoming.type?.startsWith("image/") == true) {
                    val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    } else {
                        incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                    }
                    if (!uris.isNullOrEmpty()) viewModel.importReferencesFromUris(uris.take(14))
                }
            }
        }
    }
}
