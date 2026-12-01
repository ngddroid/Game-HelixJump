package com.ngstudio.spiralsmash.ui

import androidx.compose.runtime.Composable
import com.ngstudio.spiralsmash.AppServices

/** Release builds: no ads, so there is no ad overlay. */
@Composable
@Suppress("UNUSED_PARAMETER")
fun AdOverlay(services: AppServices) {
    // No ads in release.
}
