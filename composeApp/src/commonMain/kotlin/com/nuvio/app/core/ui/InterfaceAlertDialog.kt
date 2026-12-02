@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.nuvio.app.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Mode-aware host for custom color, icon, integration and tracking dialogs.
 * State and event handlers remain in the caller. Original delegates without decoration.
 */
@Composable
internal fun InterfaceAlertDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    if (!isModernInterface) {
        BasicAlertDialog(onDismissRequest, modifier, properties, content)
        return
    }
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        BoxWithConstraints {
            val maximumHeight = maxHeight * .92f
            Surface(modifier.widthIn(max = 720.dp).heightIn(max = maximumHeight),
                shape = RoundedCornerShape(28.dp), color = MaterialTheme.nuvio.colors.surfaceDialog,
                border = BorderStroke(1.dp, MaterialTheme.nuvio.colors.borderSubtle)) {
                Box { content() }
            }
        }
    }
}
