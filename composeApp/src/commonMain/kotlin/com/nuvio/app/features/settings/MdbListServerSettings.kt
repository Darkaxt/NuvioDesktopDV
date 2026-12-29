package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.mdblist.MdbListScoresRepository
import com.nuvio.app.features.mdblist.MdbListServer
import com.nuvio.app.features.mdblist.MdbListServerCheck
import com.nuvio.app.features.mdblist.MdbListSettings
import com.nuvio.app.features.mdblist.MdbListSettingsRepository
import com.nuvio.app.features.profiles.ProfileRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_save
import nuvio.composeapp.generated.resources.settings_scores_server_address
import nuvio.composeapp.generated.resources.settings_scores_server_address_invalid
import nuvio.composeapp.generated.resources.settings_scores_server_check
import nuvio.composeapp.generated.resources.settings_scores_server_checking
import nuvio.composeapp.generated.resources.settings_scores_server_connected
import nuvio.composeapp.generated.resources.settings_scores_server_description
import nuvio.composeapp.generated.resources.settings_scores_server_key
import nuvio.composeapp.generated.resources.settings_scores_server_key_missing
import nuvio.composeapp.generated.resources.settings_scores_server_no_mdblist_key
import nuvio.composeapp.generated.resources.settings_scores_server_not_reachable
import nuvio.composeapp.generated.resources.settings_scores_server_title
import nuvio.composeapp.generated.resources.settings_scores_server_wrong_key
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Address and key of the user's own scores server, with a check of the saved pair. */
internal fun LazyListScope.mdbListServerSettings(
    isTablet: Boolean,
    settings: MdbListSettings,
    check: suspend (MdbListServer) -> MdbListServerCheck = MdbListScoresRepository.server::check,
) {
    item(key = "mdblist-scores-server") {
        SettingsSection(title = stringResource(Res.string.settings_scores_server_title), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                ScoresServerForm(
                    isTablet = isTablet,
                    server = settings.server,
                    storedAddress = MdbListSettingsRepository.serverAddress.collectAsState().value,
                    onSave = MdbListSettingsRepository::setServer,
                    check = check,
                )
            }
        }
    }
}

@Composable
private fun ScoresServerForm(
    isTablet: Boolean,
    server: MdbListServer?,
    storedAddress: String,
    onSave: (address: String, key: String) -> Unit,
    check: suspend (MdbListServer) -> MdbListServerCheck,
) {
    val storedKey = server?.key.orEmpty()
    var address by remember(server, storedAddress) { mutableStateOf(storedAddress) }
    // Not saved with the state of the screen, as it is a secret.
    var key by remember(server, storedAddress) { mutableStateOf(storedKey) }
    // A key belongs to the address it was typed for; one typed before there was any goes with the first.
    var isKeyForAddress by remember(server, storedAddress) { mutableStateOf(storedAddress.isNotEmpty()) }
    val refused by MdbListScoresRepository.server.refused.collectAsState(emptySet())
    // A check belongs to its profile and saved pair, and ends with them and with the page.
    val profileId = ProfileRepository.state.collectAsState().value.activeProfile?.profileIndex
    var checks by remember(server, profileId) { mutableIntStateOf(0) }
    var checked by remember(server, profileId) { mutableStateOf<MdbListServerCheck?>(null) }
    val isChecking = checks > 0 && checked == null
    LaunchedEffect(server, profileId, checks) {
        if (server != null && checks > 0) checked = check(server)
    }

    val normalized = MdbListServer.normalizeAddress(address)
    val isInvalid = address.isNotBlank() && normalized == null
    val isChanged = normalized.orEmpty() != storedAddress || key.trim() != storedKey

    val status = when {
        isInvalid -> Res.string.settings_scores_server_address_invalid
        isChanged -> null
        isChecking -> Res.string.settings_scores_server_checking
        checked != null -> checked?.text()
        server != null && server in refused -> Res.string.settings_scores_server_wrong_key
        storedAddress.isNotEmpty() && server == null -> Res.string.settings_scores_server_key_missing
        else -> null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = if (isTablet) 20.dp else 16.dp, vertical = if (isTablet) 16.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(Res.string.settings_scores_server_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = address,
            onValueChange = { value ->
                if (isKeyForAddress && addressMeant(value) != addressMeant(address)) key = ""
                address = value
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(Res.string.settings_scores_server_address)) },
            isError = isInvalid,
            singleLine = true,
        )
        SettingsSecretTextField(
            value = key,
            onValueChange = {
                key = it
                isKeyForAddress = address.isNotBlank()
            },
            modifier = Modifier.fillMaxWidth(),
            label = stringResource(Res.string.settings_scores_server_key),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(address, key) }, enabled = isChanged && !isInvalid) {
                Text(stringResource(Res.string.action_save))
            }
            TextButton(
                onClick = {
                    checked = null
                    checks++
                },
                enabled = server != null && !isChanged && !isChecking,
            ) {
                Text(stringResource(Res.string.settings_scores_server_check))
            }
        }
        status?.let {
            Text(
                text = stringResource(it),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** Equal for two spellings of one address; what is not an address yet counts as typed. */
private fun addressMeant(typed: String): String = MdbListServer.normalizeAddress(typed) ?: typed.trim()

private fun MdbListServerCheck.text(): StringResource = when (this) {
    MdbListServerCheck.CONNECTED -> Res.string.settings_scores_server_connected
    MdbListServerCheck.WRONG_KEY -> Res.string.settings_scores_server_wrong_key
    MdbListServerCheck.NOT_REACHABLE -> Res.string.settings_scores_server_not_reachable
    MdbListServerCheck.NO_MDBLIST_KEY -> Res.string.settings_scores_server_no_mdblist_key
}
