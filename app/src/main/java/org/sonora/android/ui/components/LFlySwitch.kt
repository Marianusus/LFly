package org.sonora.android.ui.components

import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import org.sonora.android.ui.theme.SonoraEmerald
import org.sonora.android.ui.theme.SonoraSurfaceHighlight
import org.sonora.android.ui.theme.SonoraTextTertiary

/** A switch in LFly's windows: the accent when on; when off, a knob that can be seen on every theme. */
@Composable
internal fun lflySwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = Color.Black,
    checkedTrackColor = SonoraEmerald,
    uncheckedThumbColor = SonoraTextTertiary,
    uncheckedTrackColor = SonoraSurfaceHighlight
)
