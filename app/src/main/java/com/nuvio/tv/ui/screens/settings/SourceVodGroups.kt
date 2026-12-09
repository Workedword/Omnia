package com.nuvio.tv.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.livetv.ondemand.ManageVodGroupsPanel
import com.nuvio.tv.livetv.ui.LiveTvSettingsViewModel

/**
 * The On Demand groups panel while one source's groups are being configured from its own setup.
 * The panel saves through the source-scoped path, so other providers' groups are left as they are.
 */
@Composable
internal fun SourceVodGroupsHost(viewModel: LiveTvSettingsViewModel) {
    val editor by viewModel.vodGroupsEditor.collectAsStateWithLifecycle()
    val open = editor ?: return
    ManageVodGroupsPanel(
        groups = open.groups,
        onDone = { viewModel.saveVodGroupsFor(open.playlistId, it) },
        onReset = { viewModel.resetVodGroupsFor(open.playlistId) },
        onDismiss = viewModel::closeVodGroups
    )
}
