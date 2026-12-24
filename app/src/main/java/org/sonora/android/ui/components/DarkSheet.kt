package org.sonora.android.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import org.sonora.android.ui.theme.OnDarkSurface

/** A sheet that keeps its dark [containerColor] on every theme, with light ink for all that is in it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DarkSheet(
    onDismissRequest: () -> Unit,
    containerColor: Color,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) = OnDarkSurface {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = containerColor,
        contentColor = Color.White,
        content = content,
    )
}
