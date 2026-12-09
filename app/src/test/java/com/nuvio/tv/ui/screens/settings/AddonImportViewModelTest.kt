package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.addonimport.AddonImportFetcher
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.repository.AddonRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AddonImportViewModelTest {

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private val repository = mockk<AddonRepository>()
    private val fetcher = mockk<AddonImportFetcher>()
    private val viewModel = AddonImportViewModel(repository, fetcher)

    private fun addon(
        baseUrl: String,
        name: String = "Addon $baseUrl",
        version: String = "1.0.0"
    ) = Addon(
        id = baseUrl,
        name = name,
        version = version,
        description = null,
        logo = null,
        baseUrl = baseUrl,
        catalogs = emptyList(),
        types = emptyList(),
        resources = emptyList()
    )

    @Test
    fun pasted_list_keeps_the_valid_lines_when_one_line_is_bad() = runTest {
        every { repository.getInstalledAddons() } returns flowOf(emptyList())
        coEvery { repository.fetchAddon("https://a.example") } returns
            NetworkResult.Success(addon("https://a.example"))
        coEvery { repository.fetchAddon("https://b.example") } returns
            NetworkResult.Success(addon("https://b.example"))

        viewModel.onPastedUrlsChange("https://a.example\nnot a url\nhttps://b.example")
        viewModel.loadPastedUrls()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(3, state.entries.size)
        assertNotNull(state.entries[1].problem)
        assertEquals(2, state.addableCount)
        assertEquals(1, state.failedCount)
        coVerify { repository.fetchAddon("https://a.example") }
        coVerify { repository.fetchAddon("https://b.example") }
    }

    @Test
    fun manifest_that_fails_validation_is_reported_per_addon() = runTest {
        every { repository.getInstalledAddons() } returns flowOf(emptyList())
        coEvery { repository.fetchAddon("https://missing.example") } returns
            NetworkResult.Error("HTTP 404")
        coEvery { repository.fetchAddon("https://incomplete.example") } returns
            NetworkResult.Success(addon("https://incomplete.example", name = "", version = ""))

        viewModel.onPastedUrlsChange("https://missing.example\nhttps://incomplete.example")
        viewModel.loadPastedUrls()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("HTTP 404", state.entries[0].problem)
        assertNotNull(state.entries[1].problem)
        assertEquals(0, state.addableCount)
        assertEquals(2, state.failedCount)
    }

    @Test
    fun collection_url_is_loaded_through_the_fetcher() = runTest {
        every { repository.getInstalledAddons() } returns flowOf(emptyList())
        coEvery { fetcher.fetchText("https://collection.example") } returns
            """{"addons":[{"transportUrl":"https://one.example/manifest.json"},"https://two.example"]}"""
        coEvery { repository.fetchAddon("https://one.example") } returns
            NetworkResult.Success(addon("https://one.example", name = "One"))
        coEvery { repository.fetchAddon("https://two.example") } returns
            NetworkResult.Success(addon("https://two.example", name = "Two"))

        viewModel.onCollectionUrlChange("https://collection.example/")
        viewModel.loadCollectionUrl()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(listOf("One", "Two"), state.entries.map { it.name })
        assertEquals(2, state.addableCount)
    }

    @Test
    fun confirmation_marks_already_installed_entries_and_does_not_reinstall_them() = runTest {
        val installed = addon("https://installed.example", name = "Installed")
        every { repository.getInstalledAddons() } returns flowOf(listOf(installed))
        coEvery { repository.fetchAddon("https://new.example") } returns
            NetworkResult.Success(addon("https://new.example", name = "New"))
        coEvery { repository.addAddon(any()) } just runs

        viewModel.onPastedUrlsChange("https://installed.example\nhttps://new.example")
        viewModel.loadPastedUrls()
        advanceUntilIdle()

        assertEquals(true, viewModel.uiState.value.entries[0].alreadyInstalled)
        assertEquals("Installed", viewModel.uiState.value.entries[0].name)
        assertEquals(1, viewModel.uiState.value.addableCount)
        coVerify(exactly = 0) { repository.fetchAddon("https://installed.example") }

        viewModel.confirm()
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.addAddon("https://new.example") }
        coVerify(exactly = 0) { repository.addAddon("https://installed.example") }
        val state = viewModel.uiState.value
        assertTrue(state.entries[0].alreadyInstalled)
        assertTrue(state.entries[1].added)
        assertEquals(1, state.result?.added)
        assertEquals(1, state.result?.alreadyInstalled)
    }

    @Test
    fun one_failed_add_does_not_stop_the_others() = runTest {
        every { repository.getInstalledAddons() } returns flowOf(emptyList())
        coEvery { repository.fetchAddon("https://one.example") } returns
            NetworkResult.Success(addon("https://one.example"))
        coEvery { repository.fetchAddon("https://two.example") } returns
            NetworkResult.Success(addon("https://two.example"))
        coEvery { repository.addAddon("https://one.example") } throws IllegalStateException("boom")
        coEvery { repository.addAddon("https://two.example") } just runs

        viewModel.onPastedUrlsChange("https://one.example\nhttps://two.example")
        viewModel.loadPastedUrls()
        advanceUntilIdle()

        viewModel.confirm()
        advanceUntilIdle()

        assertEquals("boom", viewModel.uiState.value.entries[0].problem)
        assertTrue(viewModel.uiState.value.entries[1].added)
        coVerify { repository.addAddon("https://two.example") }
    }
}
