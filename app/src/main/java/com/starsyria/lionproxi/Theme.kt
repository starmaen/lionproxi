package com.starsyria.lionproxi

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

val Gold = Color(0xFFFFB84D)
val Green = Color(0xFF2E9E57)
val Red = Color(0xFFD64545)

@Composable
fun LionTheme(content: @Composable () -> Unit) {
    val settings by Store.settings.collectAsState()
    val lang = settings.lang
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) {
        darkColorScheme(
            primary = Gold, onPrimary = Color(0xFF2B1B00),
            background = Color(0xFF14110D), surface = Color(0xFF14110D),
            surfaceVariant = Color(0xFF2A241B), onSurfaceVariant = Color(0xFFD8CDBB),
            secondaryContainer = Color(0xFF4A3A1C), onSecondaryContainer = Color(0xFFFFE2B0),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF9A5B00), onPrimary = Color.White,
            background = Color(0xFFFFFBF5), surface = Color(0xFFFFFBF5),
            surfaceVariant = Color(0xFFF3E7D3), onSurfaceVariant = Color(0xFF4F4538),
            secondaryContainer = Color(0xFFFFDDAE), onSecondaryContainer = Color(0xFF2B1B00),
        )
    }
    key(lang) {
        CompositionLocalProvider(LocalLayoutDirection provides if (lang == Lang.AR) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            MaterialTheme(colorScheme = scheme, content = content)
        }
    }
}
