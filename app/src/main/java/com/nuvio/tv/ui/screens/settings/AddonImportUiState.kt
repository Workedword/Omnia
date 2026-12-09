package com.nuvio.tv.ui.screens.settings

/**
 * One row of the import preview. It is built before anything is installed: a row with a [problem]
 * or [needsConsent] is never passed to the add-on repository on confirm.
 */
data class AddonImportEntry(
    val raw: String,
    val url: String? = null,
    val name: String? = null,
    val version: String? = null,
    val alreadyInstalled: Boolean = false,
    val needsConsent: Boolean = false,
    val added: Boolean = false,
    val problem: String? = null
) {
    val addable: Boolean
        get() = url != null && problem == null && !alreadyInstalled && !needsConsent && !added
}

data class AddonImportRun(
    val added: Int,
    val alreadyInstalled: Int,
    val failed: Int,
    val needsConsent: Int
)

data class AddonImportUiState(
    val collectionUrl: String = "",
    val pastedUrls: String = "",
    val fileName: String? = null,
    val isLoadingPreview: Boolean = false,
    val isApplying: Boolean = false,
    val fatalError: String? = null,
    val entries: List<AddonImportEntry> = emptyList(),
    val skippedBlankLines: Int = 0,
    val skippedDuplicates: Int = 0,
    val result: AddonImportRun? = null
) {
    val addableCount: Int get() = entries.count { it.addable }
    val alreadyInstalledCount: Int get() = entries.count { it.alreadyInstalled }
    val failedCount: Int get() = entries.count { it.problem != null }
    val needsConsentCount: Int get() = entries.count { it.needsConsent }
}
