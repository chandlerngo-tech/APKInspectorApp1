package com.example.apkinspector.viewmodel

import com.example.apkinspector.data.ApkImporter
import com.example.apkinspector.data.InstalledAppRepository
import com.example.apkinspector.model.ApkSource
import com.example.apkinspector.model.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * ViewModel test with a fake repository (Advanced State Management deck: depend on an
 * interface, swap the implementation in tests). Dispatchers.Main is replaced because
 * viewModelScope runs on Main, which doesn't exist on the JVM.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppListViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    private class FakeRepository(private val result: () -> List<InstalledApp>) : InstalledAppRepository {
        override suspend fun getInstalledApps() = result()
        override suspend fun getApp(packageName: String) = result().first { it.packageName == packageName }
    }

    private val noImport = ApkImporter { ApkSource.Imported("unused.apk") }

    private val apps = listOf(
        InstalledApp("Gmail", "com.google.android.gm", "1.0", "/data/app/gm/base.apk"),
        InstalledApp("Chrome", "com.android.chrome", "2.0", "/data/app/chrome/base.apk"),
        InstalledApp("Maps", "com.google.android.apps.maps", "3.0", "/data/app/maps/base.apk")
    )

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun loadsAllApps() = runTest(dispatcher) {
        val vm = AppListViewModel(FakeRepository { apps }, noImport)
        backgroundScope.launch { vm.uiState.collect {} }

        val state = vm.uiState.first { !it.isLoading }
        assertEquals(3, state.totalApps)
        assertEquals(3, state.apps.size)
        assertNull(state.errorMessage)
    }

    @Test fun filtersByNameOrPackage() = runTest(dispatcher) {
        val vm = AppListViewModel(FakeRepository { apps }, noImport)
        backgroundScope.launch { vm.uiState.collect {} }
        vm.uiState.first { !it.isLoading }

        vm.onQueryChange("google")
        val byPackage = vm.uiState.first { it.apps.size == 2 }
        assertEquals(listOf("Gmail", "Maps"), byPackage.apps.map { it.name })

        vm.onQueryChange("CHROME")
        val byName = vm.uiState.first { it.apps.size == 1 }
        assertEquals("com.android.chrome", byName.apps.single().packageName)
        assertEquals(3, byName.totalApps)
    }

    @Test fun repositoryFailureBecomesErrorState() = runTest(dispatcher) {
        val vm = AppListViewModel(FakeRepository { error("PackageManager died") }, noImport)
        backgroundScope.launch { vm.uiState.collect {} }

        val state = vm.uiState.first { !it.isLoading }
        assertEquals("PackageManager died", state.errorMessage)
        assertEquals(0, state.totalApps)
    }
}
