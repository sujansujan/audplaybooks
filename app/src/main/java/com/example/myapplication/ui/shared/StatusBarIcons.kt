package com.example.myapplication.ui.shared

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.myapplication.ui.shared.theme.isAppInDarkTheme

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun StatusBarIconsOverArt(overArt: Boolean) {
    val view = LocalView.current
    val themeDarkIcons = !isAppInDarkTheme()
    DisposableEffect(view, overArt, themeDarkIcons) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.isAppearanceLightStatusBars = themeDarkIcons && !overArt
        onDispose { controller?.isAppearanceLightStatusBars = themeDarkIcons }
    }
}
