package com.nuvio.tv.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.addonimport.AddonImportCandidate
import com.nuvio.tv.data.addonimport.AddonImportFetcher
import com.nuvio.tv.data.addonimport.AddonImportParseResult
import com.nuvio.tv.data.addonimport.AddonImportParser
import com.nuvio.tv.data.repository.isTrackingAddon
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.repository.AddonRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject

/**
 * Preview-then-confirm importer for add-on URLs supplied by the user. It never talks to a Stremio
 * or Nuvio account: the only requests are the supplied collection URL and the manifests of the
 * URLs found in it. Installing goes through AddonRepository.addAddon, the same path the add-on
 * manager uses, one URL at a time so the user's order is kept.
 */
@HiltViewModel
class AddonImportViewModel @Inject constructor(
    private val addonRepository: AddonRepository,
    private val fetcher: AddonImportFetcher
) : ViewModel() {

    private val _uiState = MutableStateFlow(AddonImportUiState())
    val uiState: StateFlow<AddonImportUiState> = _uiState.asStateFlow()

    private var previewJob: Job? = null

    fun onCollectionUrlChange(value: String) {
        _uiState.update { it.copy(collectionUrl = value, fatalError = null, result = null) }
    }

    fun onPastedUrlsChange(value: String) {
        _uiState.update { it.copy(pastedUrls = value, fatalError = null, result = null) }
    }

    fun loadCollectionUrl() {
        val url = AddonImportParser.canonicalUrl(_uiState.value.collectionUrl)
        if (url == null) {
            _uiState.update {
                it.copy(fatalError = AddonImportParser.INVALID_URL_ERROR, entries = emptyList())
            }
            return
        }
        previewJob?.cancel()
        _uiState.update {
            it.copy(isLoadingPreview = true, fatalError = null, entries = emptyList(), result = null)
        }
        previewJob = viewModelScope.launch {
            val text = try {
                fetcher.fetchText(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingPreview = false,
                        fatalError = e.message?.takeIf { value -> value.isNotBlank() }
                            ?: "Could not load the collection."
                    )
                }
                return@launch
            }
            showPreview(AddonImportParser.parseCollectionJson(text), fileName = null)
        }
    }

    fun loadPastedUrls() {
        val parsed = AddonImportParser.parseUrlList(_uiState.value.pastedUrls)
        if (parsed.candidates.isEmpty()) {
            _uiState.update {
                it.copy(
                    isLoadingPreview = false,
                    fatalError = AddonImportParser.NO_URLS_ERROR,
                    entries = emptyList(),
                    result = null
                )
            }
            return
        }
        publishPreview(parsed, fileName = null)
    }

    fun loadJsonFile(text: String, fileName: String?) {
        publishPreview(AddonImportParser.parseFile(text), fileName = fileName)
    }

    fun onFileReadFailed(message: String) {
        _uiState.update {
            it.copy(isLoadingPreview = false, fatalError = message, entries = emptyList())
        }
    }

    /** Applies the preview in order. Each add-on is independent, so one failure does not stop the rest. */
    fun confirm() {
        val state = _uiState.value
        val targets = state.entries.filter { it.addable }
        if (targets.isEmpty() || state.isApplying) return

        val installedBefore = state.alreadyInstalledCount
        val consentBefore = state.needsConsentCount

        _uiState.update { it.copy(isApplying = true, result = null) }
        viewModelScope.launch {
            val updated = state.entries.toMutableList()
            var added = 0
            for (target in targets) {
                val url = target.url ?: continue
                val index = updated.indexOf(target)
                if (index < 0) continue
                try {
                    addonRepository.addAddon(url)
                    updated[index] = updated[index].copy(added = true, alreadyInstalled = true)
                    added++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    updated[index] = updated[index].copy(
                        problem = e.message?.takeIf { it.isNotBlank() } ?: "Could not add this add-on."
                    )
                }
            }
            _uiState.update {
                it.copy(
                    isApplying = false,
                    entries = updated,
                    result = AddonImportRun(
                        added = added,
                        alreadyInstalled = installedBefore,
                        failed = updated.count { entry -> entry.problem != null },
                        needsConsent = consentBefore
                    )
                )
            }
        }
    }

    private fun publishPreview(parsed: AddonImportParseResult, fileName: String?) {
        previewJob?.cancel()
        if (parsed.fatalError != null) {
            _uiState.update {
                it.copy(
                    isLoadingPreview = false,
                    fatalError = parsed.fatalError,
                    entries = emptyList(),
                    fileName = fileName
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                isLoadingPreview = true,
                fatalError = null,
                fileName = fileName,
                entries = emptyList(),
                skippedBlankLines = 0,
                skippedDuplicates = 0,
                result = null
            )
        }
        previewJob = viewModelScope.launch {
            showPreview(parsed, fileName)
        }
    }

    private suspend fun showPreview(parsed: AddonImportParseResult, fileName: String?) {
        _uiState.update {
            it.copy(
                isLoadingPreview = true,
                fatalError = null,
                fileName = fileName,
                entries = emptyList(),
                skippedBlankLines = 0,
                skippedDuplicates = 0,
                result = null
            )
        }
        val installed = runCatching { addonRepository.getInstalledAddons().first() }
            .getOrDefault(emptyList())
        val limiter = Semaphore(MAX_PARALLEL_FETCHES)
        val entries = coroutineScope {
            parsed.candidates.map { candidate ->
                async { limiter.withPermit { toEntry(candidate, installed) } }
            }.awaitAll()
        }
        _uiState.update {
            it.copy(
                isLoadingPreview = false,
                entries = entries,
                skippedBlankLines = parsed.skippedBlankLines,
                skippedDuplicates = parsed.skippedDuplicates
            )
        }
    }

    private suspend fun toEntry(candidate: AddonImportCandidate, installed: List<Addon>): AddonImportEntry {
        val url = candidate.url
            ?: return AddonImportEntry(
                raw = candidate.raw,
                problem = candidate.problem ?: AddonImportParser.INVALID_URL_ERROR
            )

        val existing = installed.firstOrNull { it.baseUrl.equals(url, ignoreCase = true) }
        if (existing != null) {
            return AddonImportEntry(
                raw = candidate.raw,
                url = url,
                name = existing.displayName.ifBlank { existing.name },
                version = existing.version,
                alreadyInstalled = true
            )
        }

        val result = try {
            addonRepository.fetchAddon(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NetworkResult.Error(e.message?.takeIf { it.isNotBlank() } ?: "Could not load the manifest.")
        }

        return when (result) {
            is NetworkResult.Success -> {
                val addon = result.data
                val missing = addon.id.isBlank() || addon.name.isBlank() || addon.version.isBlank()
                AddonImportEntry(
                    raw = candidate.raw,
                    url = url,
                    name = addon.name.takeIf { it.isNotBlank() },
                    version = addon.version.takeIf { it.isNotBlank() },
                    needsConsent = addon.isTrackingAddon,
                    problem = if (missing) "This manifest is missing its id, name or version." else null
                )
            }
            is NetworkResult.Error -> AddonImportEntry(
                raw = candidate.raw,
                url = url,
                problem = result.message.takeIf { it.isNotBlank() } ?: "Could not load the manifest."
            )
            NetworkResult.Loading -> AddonImportEntry(
                raw = candidate.raw,
                url = url,
                problem = "Could not load the manifest."
            )
        }
    }

    private companion object {
        const val MAX_PARALLEL_FETCHES = 4
    }
}
