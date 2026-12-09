@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.LoadingIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Import add-ons from a Stremio/Nuvio add-on collection link, a pasted list of URLs, or an exported
 * JSON file. Every add-on is fetched and validated first, then installed through the normal add-on
 * repository on confirm. Deliberately no account sign-in: the app only reads the URLs the user
 * supplies and their manifests.
 */
@Composable
fun AddonImportScreen(
    onBackPress: () -> Unit = {},
    onDone: () -> Unit = onBackPress,
    viewModel: AddonImportViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val fileReadError = stringResource(R.string.addon_import_file_error)

    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            input.bufferedReader().use { it.readText() }
                        }
                    }.getOrNull()
                }
                if (text.isNullOrBlank()) {
                    viewModel.onFileReadFailed(fileReadError)
                } else {
                    viewModel.loadJsonFile(text, uri.lastPathSegment?.substringAfterLast('/'))
                }
            }
        }
    }

    BackHandler { onBackPress() }

    SettingsStandaloneScaffold(
        title = stringResource(R.string.addon_import_title),
        subtitle = stringResource(R.string.addon_import_subtitle)
    ) {
        SettingsDetailHeader(
            title = stringResource(R.string.addon_import_title),
            subtitle = stringResource(R.string.addon_import_subtitle)
        )

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
            ) {
                SettingsGroupCard(title = stringResource(R.string.addon_import_link_title)) {
                    ImportTextField(
                        value = uiState.collectionUrl,
                        onValueChange = viewModel::onCollectionUrlChange,
                        hint = stringResource(R.string.addon_import_link_hint),
                        keyboardType = KeyboardType.Uri,
                        onDone = viewModel::loadCollectionUrl
                    )
                    Button(
                        onClick = viewModel::loadCollectionUrl,
                        enabled = !uiState.isLoadingPreview && !uiState.isApplying
                    ) {
                        Text(stringResource(R.string.addon_import_link_action))
                    }
                }

                SettingsGroupCard(title = stringResource(R.string.addon_import_list_title)) {
                    ImportTextField(
                        value = uiState.pastedUrls,
                        onValueChange = viewModel::onPastedUrlsChange,
                        hint = stringResource(R.string.addon_import_list_hint),
                        keyboardType = KeyboardType.Uri,
                        minLines = 4,
                        onDone = viewModel::loadPastedUrls
                    )
                    Button(
                        onClick = viewModel::loadPastedUrls,
                        enabled = !uiState.isLoadingPreview && !uiState.isApplying
                    ) {
                        Text(stringResource(R.string.addon_import_list_action))
                    }
                }

                SettingsGroupCard(title = stringResource(R.string.addon_import_file_title)) {
                    Text(
                        text = uiState.fileName ?: stringResource(R.string.addon_import_file_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Button(
                        onClick = { openFile.launch(arrayOf("*/*")) },
                        enabled = !uiState.isLoadingPreview && !uiState.isApplying
                    ) {
                        Text(stringResource(R.string.addon_import_file_action))
                    }
                }

                uiState.fatalError?.let { error ->
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.Error
                    )
                }

                if (uiState.isLoadingPreview) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LoadingIndicator(modifier = Modifier.height(NuvioTheme.spacing.xl))
                        Spacer(modifier = Modifier.width(NuvioTheme.spacing.md))
                        Text(
                            text = stringResource(R.string.addon_import_preview_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = NuvioTheme.colors.TextSecondary
                        )
                    }
                }

                if (uiState.entries.isNotEmpty()) {
                    SettingsGroupCard(title = stringResource(R.string.addon_import_preview_title)) {
                        Text(
                            text = stringResource(
                                R.string.addon_import_preview_summary,
                                uiState.addableCount,
                                uiState.alreadyInstalledCount,
                                uiState.failedCount + uiState.needsConsentCount
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = NuvioTheme.colors.TextPrimary
                        )
                        if (uiState.skippedBlankLines > 0 || uiState.skippedDuplicates > 0) {
                            Text(
                                text = stringResource(
                                    R.string.addon_import_preview_skipped,
                                    uiState.skippedBlankLines,
                                    uiState.skippedDuplicates
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = NuvioTheme.colors.TextTertiary
                            )
                        }

                        uiState.entries.forEach { entry ->
                            ImportEntryRow(entry = entry)
                        }

                        if (uiState.addableCount > 0) {
                            Button(
                                onClick = viewModel::confirm,
                                enabled = !uiState.isApplying
                            ) {
                                Text(
                                    text = if (uiState.isApplying) {
                                        stringResource(R.string.addon_import_applying)
                                    } else if (uiState.addableCount == 1) {
                                        stringResource(R.string.addon_import_confirm_one)
                                    } else {
                                        stringResource(R.string.addon_import_confirm, uiState.addableCount)
                                    }
                                )
                            }
                        } else {
                            if (uiState.result == null) {
                                Text(
                                    text = stringResource(R.string.addon_import_nothing),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = NuvioTheme.colors.TextSecondary
                                )
                            }
                        }
                    }
                }

                uiState.result?.let { result ->
                    SettingsGroupCard(title = stringResource(R.string.addon_import_result_title)) {
                        Text(
                            text = stringResource(
                                R.string.addon_import_result,
                                result.added,
                                result.alreadyInstalled,
                                result.failed
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = NuvioTheme.colors.TextPrimary
                        )
                        if (result.needsConsent > 0) {
                            Text(
                                text = stringResource(
                                    R.string.addon_import_result_consent,
                                    result.needsConsent
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = NuvioTheme.colors.TextSecondary
                            )
                        }
                        Button(onClick = onDone) {
                            Text(stringResource(R.string.addon_import_done))
                        }
                    }
                }
            }
            SettingsVerticalScrollIndicators(state = scrollState)
        }
    }
}

@Composable
private fun ImportEntryRow(entry: AddonImportEntry) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            text = entry.name ?: entry.raw,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium, textDirection = TextDirection.Content),
            color = NuvioTheme.colors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        entry.version?.takeIf { it.isNotBlank() }?.let { version ->
            Text(
                text = stringResource(R.string.addon_import_entry_version, version),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextTertiary,
                maxLines = 1
            )
        }
        val status = when {
            entry.added -> stringResource(R.string.addon_import_status_added)
            entry.problem != null -> stringResource(R.string.addon_import_status_failed, entry.problem)
            entry.needsConsent -> stringResource(R.string.addon_import_status_consent)
            entry.alreadyInstalled -> stringResource(R.string.addon_import_status_installed)
            else -> null
        }
        if (status != null) {
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    entry.problem != null -> NuvioTheme.colors.Error
                    entry.added || entry.alreadyInstalled -> NuvioTheme.colors.TextTertiary
                    else -> NuvioTheme.colors.TextSecondary
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ImportTextField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    keyboardType: KeyboardType,
    minLines: Int = 1,
    onDone: () -> Unit = {}
) {
    val focusRequester = remember { FocusRequester() }
    var isFocused by remember { mutableStateOf(false) }

    Card(
        onClick = { runCatching { focusRequester.requestFocus() } },
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundElevated,
            focusedContainerColor = NuvioTheme.colors.BackgroundElevated
        ),
        border = CardDefaults.border(
            focusedBorder = Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = RoundedCornerShape(10.dp)
            )
        ),
        shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
        scale = CardDefaults.scale(focusedScale = 1f)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (minLines > 1) 112.dp else 48.dp)
                .padding(horizontal = 14.dp, vertical = NuvioTheme.spacing.md)
        ) {
            if (value.isEmpty()) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextTertiary
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onFocusChanged { isFocused = it.isFocused },
                singleLine = minLines <= 1,
                minLines = minLines,
                keyboardOptions = KeyboardOptions(
                    keyboardType = keyboardType,
                    imeAction = if (minLines > 1) ImeAction.Default else ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = NuvioTheme.colors.TextPrimary,
                    textDirection = TextDirection.Content
                ),
                cursorBrush = SolidColor(
                    if (isFocused) NuvioTheme.colors.Primary else Color.Transparent
                )
            )
        }
    }
}
