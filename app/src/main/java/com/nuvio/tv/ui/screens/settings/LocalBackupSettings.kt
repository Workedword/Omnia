package com.nuvio.tv.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.livetv.backup.LiveTvBackupFiles
import com.nuvio.tv.livetv.backup.LiveTvBackupFormat
import com.nuvio.tv.livetv.ui.LiveTvSettingsViewModel
import com.nuvio.tv.livetv.ui.LiveTextField
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * Settings → Live TV → Local backup: saving the whole setup to a file (optionally with a
 * passphrase) and restoring one after showing what it holds. Kept out of
 * LiveTvSettingsContent so other work on that screen doesn't meet this code.
 */
@Composable
internal fun LocalBackupSection(
    viewModel: LiveTvSettingsViewModel,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val inspect by viewModel.backupInspect.collectAsStateWithLifecycle()
    var exportOpen by remember { mutableStateOf(false) }
    var guideOpen by remember { mutableStateOf(false) }
    var pendingText by remember { mutableStateOf<String?>(null) }
    var replaceWith by remember { mutableStateOf<LiveTvSettingsViewModel.BackupPreview?>(null) }

    fun toast(message: String) {
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
    }

    // Writing happens after the system picker returns; the finished text is held here meanwhile.
    val createFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = pendingText
        pendingText = null
        if (uri != null && text != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { LiveTvBackupFiles.writeText(context, uri, text) }
            toast(context.getString(if (ok) R.string.iptv_settings_backup_saved else R.string.iptv_settings_backup_save_failed))
        }
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.inspectBackupFile(uri)
    }
    fun export(passphrase: String?, toDownloads: Boolean) {
        exportOpen = false
        scope.launch {
            val text = runCatching { viewModel.buildBackupText(passphrase) }.getOrNull()
            if (text == null) {
                toast(context.getString(R.string.iptv_settings_backup_save_failed))
                return@launch
            }
            val name = LiveTvBackupFormat.defaultFileName()
            if (toDownloads) {
                val saved = withContext(Dispatchers.IO) { LiveTvBackupFiles.saveToDownloads(context, name, text) }
                if (saved != null) {
                    toast(context.getString(R.string.iptv_settings_backup_saved))
                    return@launch
                }
            }
            pendingText = text
            createFile.launch(name)
        }
    }

    LiveSection(
        title = context.getString(R.string.iptv_settings_local_backup),
        summary = context.getString(R.string.iptv_settings_local_backup_summary),
        icon = Icons.Default.Folder,
        open = expanded,
        onToggle = onToggle
    ) {
        SettingsActionRow(
            title = context.getString(R.string.iptv_settings_backup_guide),
            subtitle = context.getString(R.string.iptv_settings_backup_guide_hint),
            onClick = { guideOpen = true }
        )
        SettingsActionRow(
            title = context.getString(R.string.iptv_settings_export_backup),
            subtitle = context.getString(R.string.iptv_settings_export_backup_hint),
            onClick = { exportOpen = true }
        )
        SettingsActionRow(
            title = context.getString(R.string.iptv_settings_restore_from_file),
            subtitle = context.getString(R.string.iptv_settings_restore_from_file_hint),
            onClick = { openFile.launch(arrayOf("*/*")) }
        )
    }

    if (guideOpen) {
        BackupRestoreGuideDialog(onDismiss = { guideOpen = false })
    }
    if (exportOpen) {
        LocalBackupExportDialog(
            downloadsAvailable = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q,
            onDismiss = { exportOpen = false },
            onExport = { passphrase, toDownloads -> export(passphrase, toDownloads) }
        )
    }
    when (val state = inspect) {
        LiveTvSettingsViewModel.BackupInspect.Idle -> Unit
        is LiveTvSettingsViewModel.BackupInspect.NeedsPassphrase -> BackupPassphraseDialog(
            wrong = state.wrong,
            onDismiss = viewModel::cancelBackup,
            onConfirm = { viewModel.unlockBackup(state.text, it) }
        )
        is LiveTvSettingsViewModel.BackupInspect.Ready -> BackupRestoreDialog(
            preview = state.preview,
            onAdd = { viewModel.applyBackup(state.preview, replace = false) },
            onReplace = { replaceWith = state.preview },
            onDismiss = viewModel::cancelBackup
        )
    }
    replaceWith?.let { preview ->
        BackupReplaceConfirmDialog(
            onDismiss = { replaceWith = null },
            onConfirm = {
                replaceWith = null
                viewModel.applyBackup(preview, replace = true)
            }
        )
    }
}

private data class BackupGuidePage(val title: String, val body: String)

/**
 * The in-app backup/restore guide. Reachable from Local backup and from the setup flow, so a new
 * TV can learn the save/restore path before it needs it. Informational only: it never reads or
 * writes a backup.
 */
@Composable
internal fun BackupRestoreGuideDialog(onDismiss: () -> Unit) {
    var page by remember { mutableStateOf(0) }
    val pages = listOf(
        BackupGuidePage(
            stringResource(R.string.iptv_settings_backup_guide_coverage_title),
            stringResource(R.string.iptv_settings_backup_guide_coverage_body)
        ),
        BackupGuidePage(
            stringResource(R.string.iptv_settings_backup_guide_save_title),
            stringResource(R.string.iptv_settings_backup_guide_save_body)
        ),
        BackupGuidePage(
            stringResource(R.string.iptv_settings_backup_guide_restore_title),
            stringResource(R.string.iptv_settings_backup_guide_restore_body)
        ),
        BackupGuidePage(
            stringResource(R.string.iptv_settings_backup_guide_fresh_title),
            stringResource(R.string.iptv_settings_backup_guide_fresh_body)
        )
    )
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(page) {
        delay(60)
        runCatching { primaryFocus.requestFocus() }
    }
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.iptv_settings_backup_guide_title),
        subtitle = stringResource(R.string.iptv_settings_backup_guide_subtitle),
        width = 720.dp
    ) {
        Text(
            text = stringResource(
                R.string.iptv_settings_backup_guide_step,
                page + 1,
                pages.size
            ),
            style = MaterialTheme.typography.labelMedium,
            color = NuvioTheme.colors.TextTertiary
        )
        Text(
            text = pages[page].title,
            style = MaterialTheme.typography.titleLarge,
            color = NuvioTheme.colors.TextPrimary
        )
        Text(
            text = pages[page].body,
            style = MaterialTheme.typography.bodyMedium,
            color = NuvioTheme.colors.TextSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (page > 0) {
                SettingsDialogActionButton(
                    text = stringResource(R.string.iptv_settings_backup_guide_back),
                    onClick = { page -= 1 },
                    modifier = Modifier.weight(1f)
                )
            }
            if (page < pages.lastIndex) {
                SettingsDialogActionButton(
                    text = stringResource(R.string.iptv_settings_backup_guide_next),
                    onClick = { page += 1 },
                    primary = true,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(primaryFocus)
                )
            } else {
                SettingsDialogActionButton(
                    text = stringResource(R.string.iptv_settings_backup_guide_close),
                    onClick = onDismiss,
                    primary = true,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(primaryFocus)
                )
            }
        }
    }
}

@Composable
private fun LocalBackupExportDialog(
    downloadsAvailable: Boolean,
    onDismiss: () -> Unit,
    onExport: (passphrase: String?, toDownloads: Boolean) -> Unit
) {
    val context = LocalContext.current
    var passphrase by remember { mutableStateOf("") }
    NuvioDialog(
        onDismiss = onDismiss,
        title = context.getString(R.string.iptv_settings_backup_export_title),
        subtitle = context.getString(R.string.iptv_settings_export_backup_hint),
        width = 620.dp
    ) {
        Text(
            text = context.getString(R.string.iptv_settings_backup_passphrase),
            style = MaterialTheme.typography.labelMedium,
            color = NuvioTheme.colors.TextSecondary
        )
        LiveTextField(
            value = passphrase,
            onValueChange = { passphrase = it },
            hint = context.getString(R.string.iptv_settings_backup_passphrase_hint),
            password = true
        )
        // The file always carries the provider logins; saying so is part of choosing no passphrase.
        Text(
            text = context.getString(
                if (passphrase.isBlank()) R.string.iptv_settings_backup_no_passphrase_warning
                else R.string.iptv_settings_backup_encrypted_note
            ),
            style = MaterialTheme.typography.bodySmall,
            color = NuvioTheme.colors.TextSecondary
        )
        if (downloadsAvailable) {
            SettingsDialogActionButton(
                text = context.getString(R.string.iptv_settings_backup_save_downloads),
                onClick = { onExport(passphrase.ifBlank { null }, true) },
                primary = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        SettingsDialogActionButton(
            text = context.getString(R.string.iptv_settings_backup_choose_location),
            onClick = { onExport(passphrase.ifBlank { null }, false) },
            primary = !downloadsAvailable,
            modifier = Modifier.fillMaxWidth()
        )
        SettingsDialogActionButton(
            text = context.getString(R.string.action_cancel),
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun BackupPassphraseDialog(
    wrong: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val context = LocalContext.current
    var passphrase by remember { mutableStateOf("") }
    val fieldFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { fieldFocus.requestFocus() }
    }
    NuvioDialog(
        onDismiss = onDismiss,
        title = context.getString(R.string.iptv_settings_backup_locked_title),
        subtitle = context.getString(R.string.iptv_settings_backup_encrypted_note),
        width = 560.dp
    ) {
        LiveTextField(
            value = passphrase,
            onValueChange = { passphrase = it },
            hint = context.getString(R.string.iptv_settings_backup_passphrase),
            focusRequester = fieldFocus,
            password = true,
            onDone = { if (passphrase.isNotBlank()) onConfirm(passphrase) }
        )
        if (wrong) {
            Text(
                text = context.getString(R.string.iptv_settings_backup_wrong_passphrase),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextSecondary
            )
        }
        SettingsDialogActionButton(
            text = context.getString(R.string.iptv_settings_backup_unlock),
            onClick = { onConfirm(passphrase) },
            primary = true,
            enabled = passphrase.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        )
        SettingsDialogActionButton(
            text = context.getString(R.string.action_cancel),
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun BackupRestoreDialog(
    preview: LiveTvSettingsViewModel.BackupPreview,
    onAdd: () -> Unit,
    onReplace: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val summary = preview.summary
    val counts = context.getString(
        R.string.iptv_settings_backup_preview_counts,
        summary.playlists,
        summary.epgSources,
        summary.groups,
        summary.favourites
    )
    val saved = if (preview.createdAt > 0L) {
        val locale = context.resources.configuration.locales[0]
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)
            .format(Date(preview.createdAt))
    } else null
    NuvioDialog(
        onDismiss = onDismiss,
        title = context.getString(R.string.iptv_settings_backup_preview_title),
        subtitle = counts,
        width = 620.dp
    ) {
        if (saved != null) {
            Text(
                text = context.getString(R.string.iptv_settings_backup_preview_saved, saved),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextSecondary
            )
        }
        if (!preview.encrypted) {
            Text(
                text = context.getString(R.string.iptv_settings_backup_preview_plain_warning),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextSecondary
            )
        }
        Text(
            text = context.getString(R.string.iptv_settings_backup_replace_warning),
            style = MaterialTheme.typography.bodySmall,
            color = NuvioTheme.colors.TextSecondary
        )
        SettingsDialogActionButton(
            text = context.getString(R.string.iptv_settings_backup_merge),
            onClick = onAdd,
            primary = true,
            modifier = Modifier.fillMaxWidth()
        )
        SettingsDialogActionButton(
            text = context.getString(R.string.iptv_settings_backup_replace),
            onClick = onReplace,
            modifier = Modifier.fillMaxWidth()
        )
        SettingsDialogActionButton(
            text = context.getString(R.string.action_cancel),
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** A second, explicit confirmation before a restore replaces this TV's setup. */
@Composable
private fun BackupReplaceConfirmDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val context = LocalContext.current
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { cancelFocus.requestFocus() }
    }
    NuvioDialog(
        onDismiss = onDismiss,
        title = context.getString(R.string.iptv_settings_backup_replace),
        subtitle = context.getString(R.string.iptv_settings_backup_replace_warning),
        width = 520.dp
    ) {
        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
        ) {
            androidx.compose.foundation.layout.Box(Modifier.focusRequester(cancelFocus)) {
                SettingsDialogActionButton(text = context.getString(R.string.action_cancel), onClick = onDismiss)
            }
            SettingsDialogActionButton(
                text = context.getString(R.string.iptv_settings_backup_replace),
                onClick = onConfirm,
                primary = true
            )
        }
    }
}
