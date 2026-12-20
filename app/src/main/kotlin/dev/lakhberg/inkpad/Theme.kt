package dev.lakhberg.inkpad

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/** One app theme for Home, dialogs, menus and sheets. The floating editor toolbar stays dark in both (it floats over the page). */
private val DarkScheme = darkColorScheme(
    primary = Color(0xFF9CC2FF), onPrimary = Color(0xFF12306B), secondary = Color(0xFF9CC2FF),
    background = Color(0xFF16181B), onBackground = Color.White, surface = Color(0xFF25282D), onSurface = Color.White,
    surfaceVariant = Color(0xFF353A42), onSurfaceVariant = Color(0xFFB8BCC4), outline = Color(0xFF555B66),
    surfaceContainer = Color(0xFF2B2F35), surfaceContainerHigh = Color(0xFF30343B), error = Color(0xFFE5484D),
)
private val LightScheme = lightColorScheme(
    primary = Color(0xFF2F6FED), onPrimary = Color.White, secondary = Color(0xFF2F6FED),
    background = Color(0xFFF4F4F2), onBackground = Color(0xFF1B1C1F), surface = Color.White, onSurface = Color(0xFF1B1C1F),
    surfaceVariant = Color(0xFFECEDF0), onSurfaceVariant = Color(0xFF5F6368), outline = Color(0xFFC4C7CC),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, error = Color(0xFFD33A3F),
)

@Composable
fun InkTheme(dark: Boolean, content: @Composable () -> Unit) = MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
}
