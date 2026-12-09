@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.setup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.SetupFlow
import com.nuvio.tv.domain.model.SetupStep
import com.nuvio.tv.ui.components.ClassicLayoutPreview
import com.nuvio.tv.ui.components.GridLayoutPreview
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.ModernLayoutPreview
import com.nuvio.tv.ui.screens.account.AuthQrSignInScreen
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.BackupRestoreGuideDialog
import com.nuvio.tv.ui.screens.settings.LiveTvSourceForm
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * The first-run setup: an intro, then account, add-ons, Live TV and home layout.
 *
 * Every step can be skipped and every move is saved, so a flow abandoned half way reopens on the
 * same step. The account step is the existing sign-in screen in its onboarding mode (its
 * "continue without account" is the skip); the add-on and Live TV steps open the existing
 * managers rather than repeating them here.
 */
@Composable
fun SetupFlowScreen(
    onFinished: () -> Unit,
    onOpenAddonImport: () -> Unit,
    onOpenAddonManager: () -> Unit,
    onOpenLiveTvSource: (LiveTvSourceForm) -> Unit,
    viewModel: SetupFlowViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val finished by viewModel.finished.collectAsState()
    val selectedLayout by viewModel.selectedLayout.collectAsState()
    var backupGuideOpen by remember { mutableStateOf(false) }

    LaunchedEffect(finished) {
        if (finished) onFinished()
    }

    val current = state
    if (current == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator()
        }
        return
    }

    BackHandler(enabled = current.step != SetupStep.Welcome) { viewModel.back() }

    when (current.step) {
        SetupStep.Welcome -> SetupWelcomeStep(onContinue = viewModel::continueStep)
        SetupStep.Account -> AuthQrSignInScreen(
            onBackPress = viewModel::back,
            onContinue = viewModel::continueStep
        )
        SetupStep.Addons -> SetupAddonsStep(
            onOpenImport = onOpenAddonImport,
            onOpenSingleAddon = onOpenAddonManager,
            onContinue = viewModel::continueStep,
            onSkip = viewModel::skipStep
        )
        SetupStep.LiveTv -> SetupLiveTvStep(
            onAddSource = onOpenLiveTvSource,
            onOpenBackupGuide = { backupGuideOpen = true },
            onContinue = viewModel::continueStep,
            onSkip = viewModel::skipStep
        )
        SetupStep.Layout -> SetupLayoutStep(
            initialLayout = selectedLayout,
            onFinish = viewModel::finishWith
        )
    }

    if (backupGuideOpen) {
        BackupRestoreGuideDialog(onDismiss = { backupGuideOpen = false })
    }
}

@Composable
private fun SetupWelcomeStep(onContinue: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocusAfterFrames() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 96.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(R.string.setup_welcome_title),
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
            color = NuvioTheme.colors.TextPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))
        Text(
            text = stringResource(R.string.setup_welcome_body),
            style = MaterialTheme.typography.bodyLarge,
            color = NuvioTheme.colors.TextSecondary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxl))
        SetupButton(
            text = stringResource(R.string.setup_welcome_continue),
            primary = true,
            focusRequester = focusRequester,
            onClick = onContinue
        )
    }
}

@Composable
private fun SetupAddonsStep(
    onOpenImport: () -> Unit,
    onOpenSingleAddon: () -> Unit,
    onContinue: () -> Unit,
    onSkip: () -> Unit
) {
    val firstOption = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstOption.requestFocusAfterFrames() }

    SetupStepColumn(
        step = SetupStep.Addons,
        title = stringResource(R.string.setup_addons_title),
        body = stringResource(R.string.setup_addons_body)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SetupOptionCard(
                title = stringResource(R.string.setup_addons_import),
                body = stringResource(R.string.setup_addons_import_body),
                icon = Icons.Default.PlaylistAdd,
                onClick = onOpenImport,
                focusRequester = firstOption,
                modifier = Modifier.weight(1f)
            )
            SetupOptionCard(
                title = stringResource(R.string.setup_addons_single),
                body = stringResource(R.string.setup_addons_single_body),
                icon = Icons.Default.Add,
                onClick = onOpenSingleAddon,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md, Alignment.CenterHorizontally)
        ) {
            SetupButton(
                text = stringResource(R.string.setup_skip_addons),
                primary = false,
                onClick = onSkip
            )
            SetupButton(
                text = stringResource(R.string.setup_continue),
                primary = true,
                onClick = onContinue
            )
        }
    }
}

@Composable
private fun SetupLiveTvStep(
    onAddSource: (LiveTvSourceForm) -> Unit,
    onOpenBackupGuide: () -> Unit,
    onContinue: () -> Unit,
    onSkip: () -> Unit
) {
    val firstOption = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstOption.requestFocusAfterFrames() }

    SetupStepColumn(
        step = SetupStep.LiveTv,
        title = stringResource(R.string.setup_live_title),
        body = stringResource(R.string.setup_live_body)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SetupOptionCard(
                title = stringResource(R.string.setup_live_playlist),
                body = stringResource(R.string.setup_live_playlist_body),
                icon = Icons.Default.Link,
                onClick = { onAddSource(LiveTvSourceForm.PLAYLIST) },
                focusRequester = firstOption,
                modifier = Modifier.weight(1f)
            )
            SetupOptionCard(
                title = stringResource(R.string.setup_live_xtream),
                body = stringResource(R.string.setup_live_xtream_body),
                icon = Icons.Default.AccountCircle,
                onClick = { onAddSource(LiveTvSourceForm.XTREAM) },
                modifier = Modifier.weight(1f)
            )
            SetupOptionCard(
                title = stringResource(R.string.setup_live_portal),
                body = stringResource(R.string.setup_live_portal_body),
                icon = Icons.Default.LiveTv,
                onClick = { onAddSource(LiveTvSourceForm.PORTAL) },
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md, Alignment.CenterHorizontally)
        ) {
            SetupButton(
                text = stringResource(R.string.setup_skip_live),
                primary = false,
                onClick = onSkip
            )
            SetupButton(
                text = stringResource(R.string.setup_backup_guide),
                primary = false,
                onClick = onOpenBackupGuide
            )
            SetupButton(
                text = stringResource(R.string.setup_continue),
                primary = true,
                onClick = onContinue
            )
        }
    }
}

@Composable
private fun SetupLayoutStep(
    initialLayout: HomeLayout,
    onFinish: (HomeLayout) -> Unit
) {
    var layout by remember(initialLayout) { mutableStateOf(initialLayout) }
    val continueFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { continueFocus.requestFocusAfterFrames() }

    SetupStepColumn(
        step = SetupStep.Layout,
        title = stringResource(R.string.setup_layout_title),
        body = stringResource(R.string.setup_layout_body)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xl, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HomeLayout.entries.forEach { option ->
                LayoutChoiceCard(
                    layout = option,
                    selected = layout == option,
                    onSelect = { layout = option },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md, Alignment.CenterHorizontally)
        ) {
            SetupButton(
                text = stringResource(R.string.setup_layout_skip),
                primary = false,
                onClick = { onFinish(layout) }
            )
            SetupButton(
                text = stringResource(R.string.setup_layout_continue),
                primary = true,
                focusRequester = continueFocus,
                onClick = { onFinish(layout) }
            )
        }
    }
}

/** The step's header, option area and buttons, with the step number shown so resuming is obvious. */
@Composable
private fun SetupStepColumn(
    step: SetupStep,
    title: String,
    body: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 64.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.setup_step_label, step.ordinal + 1, SetupFlow.totalSteps),
            style = MaterialTheme.typography.labelLarge,
            color = NuvioTheme.colors.TextTertiary
        )
        Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
            color = NuvioTheme.colors.TextPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
        Text(
            text = body,
            style = MaterialTheme.typography.bodyLarge,
            color = NuvioTheme.colors.TextSecondary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))
        content()
    }
}

@Composable
private fun SetupOptionCard(
    title: String,
    body: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null
) {
    Card(
        onClick = onClick,
        modifier = modifier
            .height(220.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = NuvioTheme.colors.FocusBackground
        ),
        border = CardDefaults.border(
            border = Border(
                border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border),
                shape = RoundedCornerShape(NuvioTheme.radii.md)
            ),
            focusedBorder = Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = RoundedCornerShape(NuvioTheme.radii.md)
            )
        ),
        shape = CardDefaults.shape(RoundedCornerShape(NuvioTheme.radii.md)),
        scale = CardDefaults.scale(focusedScale = 1f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(NuvioTheme.spacing.xl),
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = NuvioTheme.colors.TextSecondary
            )
            Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = NuvioTheme.colors.TextPrimary
            )
            Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextSecondary
            )
        }
    }
}

@Composable
private fun LayoutChoiceCard(
    layout: HomeLayout,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        onClick = onSelect,
        modifier = modifier.height(300.dp),
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = NuvioTheme.colors.BackgroundCard
        ),
        border = CardDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = if (selected) NuvioTheme.spacing.xxs else NuvioTheme.spacing.hairline,
                    color = if (selected) NuvioTheme.colors.FocusRing else NuvioTheme.colors.Border
                ),
                shape = RoundedCornerShape(NuvioTheme.radii.xl)
            ),
            focusedBorder = Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = RoundedCornerShape(NuvioTheme.radii.xl)
            )
        ),
        shape = CardDefaults.shape(RoundedCornerShape(NuvioTheme.radii.xl)),
        scale = CardDefaults.scale(focusedScale = 1.03f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(NuvioTheme.spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                when (layout) {
                    HomeLayout.MODERN -> ModernLayoutPreview(modifier = Modifier.fillMaxSize())
                    HomeLayout.GRID -> GridLayoutPreview(modifier = Modifier.fillMaxSize())
                    HomeLayout.CLASSIC -> ClassicLayoutPreview(modifier = Modifier.fillMaxSize())
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = stringResource(R.string.cd_selected),
                        tint = NuvioTheme.colors.FocusRing,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(NuvioTheme.spacing.xl)
                    )
                }
            }
            Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))
            Text(
                text = when (layout) {
                    HomeLayout.MODERN -> stringResource(R.string.layout_modern)
                    HomeLayout.GRID -> stringResource(R.string.layout_grid)
                    HomeLayout.CLASSIC -> stringResource(R.string.layout_classic)
                },
                style = MaterialTheme.typography.titleMedium,
                color = NuvioTheme.colors.TextPrimary
            )
        }
    }
}

@Composable
private fun SetupButton(
    text: String,
    primary: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null
) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .height(NuvioTheme.spacing.xxxl)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
        shape = ButtonDefaults.shape(RoundedCornerShape(NuvioTheme.spacing.xl)),
        colors = ButtonDefaults.colors(
            containerColor = if (primary) NuvioTheme.colors.Primary else NuvioTheme.colors.BackgroundCard,
            contentColor = if (primary) Color.White else NuvioTheme.colors.TextPrimary,
            focusedContainerColor = NuvioTheme.colors.FocusBackground,
            focusedContentColor = if (primary) Color.White else NuvioTheme.colors.Primary
        ),
        border = ButtonDefaults.border(
            focusedBorder = Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = RoundedCornerShape(NuvioTheme.spacing.xl)
            )
        )
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = NuvioTheme.spacing.md)
        )
    }
}
