// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui

import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

/** A phone held sideways: too little height for full-size bars above the page. */
val shortWindow: Boolean
    @Composable @ReadOnlyComposable
    get() = LocalConfiguration.current.screenHeightDp < 480

val SLIM_APP_BAR = 48.dp
val SLIM_BAR = 40.dp

/** Lets the buttons of a toolbar be [SLIM_BAR] high in a [shortWindow]. */
@Composable
fun SlimBar(content: @Composable () -> Unit) {
    if (shortWindow) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides SLIM_BAR, content = content)
    } else {
        content()
    }
}
