package org.sonora.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.sonora.android.R
import org.sonora.android.playback.EqualizerPreset

/** A profile's name as the listener reads it; the enum's own names stay as they are, older settings hold them. */
@Composable
internal fun presetName(preset: EqualizerPreset): String = when (preset) {
    EqualizerPreset.FLAT -> stringResource(R.string.settings_equalizer_preset_flat)
    EqualizerPreset.BASS_BOOSTER -> stringResource(R.string.equalizer_preset_bass)
    EqualizerPreset.ELECTRONIC -> stringResource(R.string.equalizer_preset_electronic)
    EqualizerPreset.VOCAL_BOOSTER -> stringResource(R.string.equalizer_preset_vocal)
    EqualizerPreset.CUSTOM -> stringResource(R.string.equalizer_preset_custom)
    EqualizerPreset.ROCK, EqualizerPreset.POP, EqualizerPreset.JAZZ -> preset.displayName
}
