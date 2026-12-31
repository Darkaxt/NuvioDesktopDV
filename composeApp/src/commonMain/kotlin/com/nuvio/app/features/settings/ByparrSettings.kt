package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.network.Byparr
import com.nuvio.app.core.network.ByparrReadiness
import com.nuvio.app.core.network.normalizeByparrAddress
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ByparrSettings(isTablet: Boolean) {
    var saved by remember { mutableStateOf(Byparr.address.orEmpty()) }
    var draft by remember { mutableStateOf(saved) }
    var result by remember { mutableStateOf<ByparrReadiness?>(null) }
    var testing by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val valid = draft.isBlank() || normalizeByparrAddress(draft) != null
    SettingsSection(title = stringResource(Res.string.byparr_title), isTablet = isTablet) {
        SettingsGroup(isTablet = isTablet) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.byparr_description), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it; result = null; saveFailed = false },
                    label = { Text(stringResource(Res.string.byparr_address)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = !valid,
                    enabled = !testing,
                )
                if (!valid) Text(stringResource(Res.string.byparr_invalid), color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(enabled = valid && draft != saved && !testing, onClick = {
                        saveFailed = !Byparr.setAddress(draft)
                        if (!saveFailed) {
                            saved = Byparr.address.orEmpty(); draft = saved; result = null
                        }
                    }) { Text(stringResource(Res.string.action_save)) }
                    TextButton(enabled = saved.isNotEmpty() && !testing, onClick = {
                        saveFailed = !Byparr.setAddress("")
                        if (!saveFailed) { saved = ""; draft = ""; result = null }
                    }) { Text(stringResource(Res.string.byparr_remove)) }
                    TextButton(enabled = saved.isNotEmpty() && draft == saved && !testing, onClick = {
                        testing = true; result = null
                        scope.launch {
                            try { result = Byparr.client.checkReady() } finally { testing = false }
                        }
                    }) { Text(stringResource(Res.string.byparr_test)) }
                }
                if (testing) Text(stringResource(Res.string.byparr_testing))
                result?.let { Text(stringResource(it.messageId())) }
                if (saveFailed) Text(stringResource(Res.string.byparr_save_failed), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

private fun ByparrReadiness.messageId() = when (this) {
    ByparrReadiness.READY -> Res.string.byparr_ready
    ByparrReadiness.NOT_CONFIGURED -> Res.string.byparr_not_configured
    ByparrReadiness.TIMED_OUT -> Res.string.byparr_timeout
    ByparrReadiness.UNREACHABLE -> Res.string.byparr_unreachable
    ByparrReadiness.WRONG_SERVICE -> Res.string.byparr_wrong_service
}
