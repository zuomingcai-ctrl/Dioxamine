package io.github.rhythmcache.dioxamine.scrcpy

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.rhythmcache.dioxamine.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

// Probe only the local video surface, never the host window or keyboard. Do
// not retain a frame across samples or put it in the screenshot/recording path.
private suspend fun SurfaceView.isBlankFrame(handler: Handler, ignoreEdges: Boolean): Boolean? {
    if (!holder.surface.isValid || width == 0 || height == 0) return null
    return suspendCancellableCoroutine { result ->
        val sample = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(this, sample, { code ->
                val blank = try {
                    when (code) {
                        PixelCopy.SUCCESS -> {
                            // System bars can stay visible above a blank secure window.
                            val range = if (ignoreEdges) 1..6 else 0..7
                            range.all { y -> range.all { x -> BlankFrameGuard.isDark(sample.getPixel(x, y)) } }
                        }
                        PixelCopy.ERROR_SOURCE_NO_DATA -> true
                        else -> null
                    }
                } finally {
                    // PixelCopy owns the bitmap until this callback, even on cancellation.
                    sample.recycle()
                }
                result.resume(blank)
            }, handler)
        } catch (_: IllegalArgumentException) {
            sample.recycle()
            result.resume(null)
        }
    }
}

@Composable
internal fun BoxScope.MirrorVideoHealth(
    view: SurfaceView,
    session: ScrcpySession,
    secureKeyboardVisible: Boolean,
    autoHideSecureKeyboard: Boolean,
    onRemoteKeyboardHideSent: () -> Unit,
    onVideoHealthy: () -> Unit = {},
    onRequestRemirror: () -> Boolean = { false },
    hintModifier: Modifier = Modifier
) {
    var showHint by remember(view, session, secureKeyboardVisible, autoHideSecureKeyboard) { mutableStateOf(false) }
    var dismissed by remember(view, session, secureKeyboardVisible, autoHideSecureKeyboard) { mutableStateOf(false) }
    LaunchedEffect(view, session, secureKeyboardVisible, autoHideSecureKeyboard) {
        val guard = BlankFrameGuard()
        val dismiss = SecureKeyboardDismiss()
        val handler = Handler(Looper.getMainLooper())
        var interval = if (secureKeyboardVisible) 0L else 450L
        var fallbackChecked = false
        var fallbackShow = false
        while (true) {
            delay(interval)
            val blank = view.isBlankFrame(handler, ignoreEdges = secureKeyboardVisible)
            if (secureKeyboardVisible && !autoHideSecureKeyboard) {
                interval = 350L
                showHint = blank == true
                continue
            }
            if (secureKeyboardVisible) {
                // Restarting the encoder cannot resolve a protected image.
                interval = 350L
                when (dismiss.observe(blank == true)) {
                    SecureKeyboardDismiss.Action.HIDE -> {
                        // Never act on a stale poll: Back could leave the current page.
                        when (session.currentEditorStatus(secureOnly = true).secureVisible) {
                            true -> {
                                val cleared = session.hideSecureKeyboardOpeningLocalFirst(onRemoteKeyboardHideSent)
                                showHint = if (cleared) false else dismiss.declined()
                            }
                            null -> showHint = dismiss.declined()
                            false -> showHint = false
                        }
                    }
                    SecureKeyboardDismiss.Action.FALLBACK -> {
                        if (!fallbackChecked) {
                            fallbackChecked = true
                            fallbackShow = session.currentEditorStatus(secureOnly = true).secureVisible != false
                        }
                        showHint = fallbackShow
                    }
                    SecureKeyboardDismiss.Action.NONE -> showHint = false
                }
                continue
            }
            interval = if (blank == true && !showHint) 350L else 1200L
            if (blank == null) continue
            if (!blank) {
                dismissed = false
                showHint = false
                onVideoHealthy()
            }
            when (guard.observe(blank)) {
                BlankFrameGuard.Action.REFRESH -> {
                    session.recoverVideo()
                }
                BlankFrameGuard.Action.RESTART -> {
                    if (!onRequestRemirror()) {
                        showHint = true
                    }
                }
                BlankFrameGuard.Action.SHOW_HINT -> showHint = true
                BlankFrameGuard.Action.NONE -> {
                    if (!blank) showHint = false
                }
            }
        }
    }

    if (showHint && !dismissed) {
        Surface(
            modifier = hintModifier.align(Alignment.Center).padding(12.dp).widthIn(max = 340.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.VisibilityOff, null, tint = MaterialTheme.colorScheme.primary)
                val hint = when {
                    !secureKeyboardVisible -> R.string.mirror_blank_hint
                    autoHideSecureKeyboard -> R.string.mirror_secure_keyboard_retry_hint
                    else -> R.string.mirror_secure_keyboard_hint
                }
                Text(stringResource(hint), textAlign = TextAlign.Center)
                Row {
                    TextButton(onClick = { dismissed = true }) { Text(stringResource(R.string.btn_dismiss)) }
                    if (secureKeyboardVisible) {
                        HideRemoteKeyboardButton(
                            session,
                            onOpenLocal = onRemoteKeyboardHideSent,
                            onCleared = { dismissed = true }
                        )
                    } else {
                        Button(
                            onClick = {
                                if (!session.recoverVideo()) {
                                    onRequestRemirror()
                                }
                            }
                        ) { Text(stringResource(R.string.mirror_refresh_video)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun HideRemoteKeyboardButton(
    session: ScrcpySession,
    onOpenLocal: () -> Unit,
    onCleared: () -> Unit
) {
    // Leaving this prompt (including when the picture returns) cancels the check.
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    Button(
        enabled = !checking,
        onClick = {
            if (!checking) {
                checking = true
                scope.launch {
                    // Never act on a stale poll: Back could leave the current page.
                    if (session.currentEditorStatus(secureOnly = true).secureVisible == true &&
                        session.hideSecureKeyboardOpeningLocalFirst(onOpenLocal)
                    ) {
                        onCleared()
                    } else {
                        checking = false
                    }
                }
            }
        }
    ) { Text(stringResource(R.string.mirror_hide_remote_keyboard)) }
}
