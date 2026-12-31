package com.viruchith.shredder

import com.viruchith.shredder.MainActivity.SortOrder
import com.viruchith.shredder.MainActivity.SortType
import com.viruchith.shredder.browser.BrowserNode
import com.viruchith.shredder.browser.FileBrowserModel
import com.viruchith.shredder.browser.FileSelectionLogic
import com.viruchith.shredder.destructive.DestructiveOrchestrator
import com.viruchith.shredder.updater.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * ShredderUnitTest contains unit tests for the extracted pure Kotlin logic
 * including file listing, sorting, searching, selection, multi-volume path safety, and engine metrics.
 */
class ShredderUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ==========================================
    // FileSelectionLogic Tests
    // ==========================================

    @Test
    fun testToggleSelection_addsAndRemovesFile() {
        val file1 = File("file1.txt")
        val file2 = File("file2.txt")
        var selected = emptyList<File>()

        selected = FileSelectionLogic.toggleSelection(selected, file1)
        assertEquals(1, selected.size)
        assertTrue(selected.contains(file1))

        selected = FileSelectionLogic.toggleSelection(selected, file2)
        assertEquals(2, selected.size)
        assertTrue(selected.contains(file2))

        selected = FileSelectionLogic.toggleSelection(selected, file1)
        assertEquals(1, selected.size)
        assertFalse(selected.contains(file1))
        assertTrue(selected.contains(file2))
    }

    @Test
    fun testSelectAll_addsMissingFiles() {
        val file1 = File("file1.txt")
        val file2 = File("file2.txt")
        val file3 = File("file3.txt")

        val currentFiles = listOf(file1, file2, file3)
        val selected = listOf(file1)

        val result = FileSelectionLogic.selectAll(selected, currentFiles)
        assertEquals(3, result.size)
        assertTrue(result.contains(file1))
        assertTrue(result.contains(file2))
        assertTrue(result.contains(file3))
    }

    @Test
    fun testDeselectAll_removesCurrentFiles() {
        val file1 = File("file1.txt")
        val file2 = File("file2.txt")
        val file3 = File("file3.txt")

        val currentFiles = listOf(file1, file2)
        val selected = listOf(file1, file2, file3)

        val result = FileSelectionLogic.deselectAll(selected, currentFiles)
        assertEquals(1, result.size)
        assertTrue(result.contains(file3))
        assertFalse(result.contains(file1))
        assertFalse(result.contains(file2))
    }

    @Test
    fun testIsAllSelected() {
        val file1 = File("file1.txt")
        val file2 = File("file2.txt")

        val currentFiles = listOf(file1, file2)

        assertFalse(FileSelectionLogic.isAllSelected(emptyList(), currentFiles))
        assertFalse(FileSelectionLogic.isAllSelected(listOf(file1), currentFiles))
        assertTrue(FileSelectionLogic.isAllSelected(listOf(file1, file2), currentFiles))
    }

    @Test
    fun testGenericSelectionLogic_worksForNonFileEntries() {
        val node1 = "saf:doc1"
        val node2 = "saf:doc2"
        val selected = FileSelectionLogic.toggleSelection(emptyList(), node1)
        assertEquals(listOf(node1), selected)
        assertFalse(FileSelectionLogic.isAllSelected(selected, listOf(node1, node2)))
        val all = FileSelectionLogic.selectAll(selected, listOf(node1, node2))
        assertTrue(FileSelectionLogic.isAllSelected(all, listOf(node1, node2)))
    }

    // ==========================================
    // FileBrowserModel Tests
    // ==========================================

    @Test
    fun testProcessFiles_filtersBySearchQuery() {
        val file1 = tempFolder.newFile("apple.txt")
        val file2 = tempFolder.newFile("banana.txt")
        val file3 = tempFolder.newFile("pineapple.txt")

        val files = listOf(file1, file2, file3)

        val results = FileBrowserModel.processFiles(
            files = files,
            searchQuery = "apple",
            sortType = SortType.NAME,
            sortOrder = SortOrder.ASC
        )

        assertEquals(2, results.size)
        assertTrue(results.contains(file1))
        assertTrue(results.contains(file3))
        assertFalse(results.contains(file2))
    }

    @Test
    fun testProcessFiles_sortsByNameAscendingAndDescending() {
        val fileA = tempFolder.newFile("charles.txt")
        val fileB = tempFolder.newFile("alpha.txt")
        val fileC = tempFolder.newFile("bravo.txt")

        val files = listOf(fileA, fileB, fileC)

        val ascResults = FileBrowserModel.processFiles(
            files = files,
            searchQuery = "",
            sortType = SortType.NAME,
            sortOrder = SortOrder.ASC
        )
        assertEquals("alpha.txt", ascResults[0].name)
        assertEquals("bravo.txt", ascResults[1].name)
        assertEquals("charles.txt", ascResults[2].name)

        val descResults = FileBrowserModel.processFiles(
            files = files,
            searchQuery = "",
            sortType = SortType.NAME,
            sortOrder = SortOrder.DESC
        )
        assertEquals("charles.txt", descResults[0].name)
        assertEquals("bravo.txt", descResults[1].name)
        assertEquals("alpha.txt", descResults[2].name)
    }

    @Test
    fun testProcessFiles_ensuresDirectoriesAlwaysAppearFirst() {
        val file = tempFolder.newFile("some_file.txt")
        val dir1 = tempFolder.newFolder("zebra_folder")
        val dir2 = tempFolder.newFolder("apple_folder")

        val files = listOf(file, dir1, dir2)

        val results = FileBrowserModel.processFiles(
            files = files,
            searchQuery = "",
            sortType = SortType.NAME,
            sortOrder = SortOrder.ASC
        )

        assertEquals(3, results.size)
        assertEquals("apple_folder", results[0].name)
        assertEquals("zebra_folder", results[1].name)
        assertEquals("some_file.txt", results[2].name)
    }

    @Test
    fun testProcessNodes_sortsSafStyleNodesBySizeWithDirsFirst() {
        val nodes = listOf(
            BrowserNode("1", "small.bin", isDirectory = false, size = 100L, lastModified = 10L, item = "small"),
            BrowserNode("2", "large.bin", isDirectory = false, size = 5000L, lastModified = 20L, item = "large"),
            BrowserNode("3", "Backup", isDirectory = true, size = 0L, lastModified = 5L, item = "backup")
        )

        val sorted = FileBrowserModel.processNodes(
            nodes = nodes,
            searchQuery = "",
            sortType = SortType.SIZE,
            sortOrder = SortOrder.DESC
        )

        assertEquals(listOf("backup", "large", "small"), sorted.map { it.item })
    }

    // ==========================================
    // DestructiveOrchestrator Multi-Volume Tests
    // ==========================================

    @Test
    fun testDestructiveOrchestrator_allowsExternalTopLevelDirsWhileProtectingRootsAndAndroidDirs() {
        val primaryRoot = tempFolder.newFolder("emulated_0")
        val primaryDownload = File(primaryRoot, "Download").apply { mkdirs() }
        val primaryDcim = File(primaryRoot, "DCIM").apply { mkdirs() }
        val primaryFile = File(primaryDownload, "report.pdf").apply { writeText("primary") }

        val sdRoot = tempFolder.newFolder("1234-5678")
        val sdDownload = File(sdRoot, "Download").apply { mkdirs() }
        val sdDcim = File(sdRoot, "DCIM").apply { mkdirs() }
        val sdAndroidData = File(sdRoot, "Android/data").apply { mkdirs() }
        val sdUserFolder = File(sdRoot, "WorkDocs").apply { mkdirs() }
        val sdPhoto = File(sdDcim, "photo.jpg").apply { writeText("secret") }
        val sdDoc = File(sdUserFolder, "secret.pdf").apply { writeText("secret") }

        val extraRoots = listOf(sdRoot)
        val primaryLower = primaryRoot.canonicalPath.lowercase()
        val allRootsLower = setOf(primaryLower, sdRoot.canonicalPath.lowercase())

        // Primary root and primary top-level user directories remain protected
        assertTrue(
            DestructiveOrchestrator.isHighRiskCanonicalPath(primaryLower, allRootsLower, primaryLower)
        )
        assertTrue(
            DestructiveOrchestrator.isHighRiskCanonicalPath(
                primaryDownload.canonicalPath.lowercase(),
                allRootsLower,
                primaryLower
            )
        )
        assertTrue(
            DestructiveOrchestrator.isHighRiskCanonicalPath(
                primaryDcim.canonicalPath.lowercase(),
                allRootsLower,
                primaryLower
            )
        )
        assertFalse(
            DestructiveOrchestrator.isHighRiskCanonicalPath(
                primaryFile.canonicalPath.lowercase(),
                allRootsLower,
                primaryLower
            )
        )

        // Secondary volume root and /Android/data remain protected
        assertTrue(DestructiveOrchestrator.isHighRiskPath(sdRoot, extraRoots))
        assertTrue(DestructiveOrchestrator.isHighRiskPath(sdAndroidData, extraRoots))

        // Top-level Download / DCIM / user folders on external pendrive/SD card are safely shreddable
        assertFalse(DestructiveOrchestrator.isHighRiskPath(sdDownload, extraRoots))
        assertFalse(DestructiveOrchestrator.isHighRiskPath(sdDcim, extraRoots))
        assertFalse(DestructiveOrchestrator.isHighRiskPath(sdUserFolder, extraRoots))
        assertFalse(DestructiveOrchestrator.isHighRiskPath(sdPhoto, extraRoots))
        assertFalse(DestructiveOrchestrator.isHighRiskPath(sdDoc, extraRoots))

        val filtered = DestructiveOrchestrator.filterSafelyShreddable(
            listOf(sdRoot, sdDownload, sdDcim, sdAndroidData, sdPhoto, sdDoc),
            extraRoots
        )
        assertEquals(listOf(sdDownload, sdDcim, sdPhoto, sdDoc), filtered)
    }

    @Test
    fun testDestructiveOrchestrator_safRulesProtectPrimaryUserDirsButAllowExternalVolumeDownload() {
        // Primary SAF tree: root, /Android/data, and top-level /Download are high-risk; files inside are allowed
        assertTrue(DestructiveOrchestrator.isHighRiskSafDocId("primary:", "primary:", "primary"))
        assertTrue(DestructiveOrchestrator.isHighRiskSafDocId("primary:Android/data", "primary:", "primary"))
        assertTrue(DestructiveOrchestrator.isHighRiskSafDocId("primary:Download", "primary:", "primary"))
        assertFalse(DestructiveOrchestrator.isHighRiskSafDocId("primary:Download/file.txt", "primary:", "primary"))

        // External USB/SD SAF tree: root and /Android/data stay protected, while /Download and /DCIM are allowed
        assertTrue(DestructiveOrchestrator.isHighRiskSafDocId("32EC-10F9:", "32EC-10F9:", "32EC-10F9"))
        assertTrue(DestructiveOrchestrator.isHighRiskSafDocId("32EC-10F9:Android/data", "32EC-10F9:", "32EC-10F9"))
        assertFalse(DestructiveOrchestrator.isHighRiskSafDocId("32EC-10F9:Download", "32EC-10F9:", "32EC-10F9"))
        assertFalse(DestructiveOrchestrator.isHighRiskSafDocId("32EC-10F9:DCIM", "32EC-10F9:", "32EC-10F9"))
        assertFalse(DestructiveOrchestrator.isHighRiskSafDocId("32EC-10F9:Download/item.bin", "32EC-10F9:", "32EC-10F9"))
    }

    @Test
    fun testDestructiveOrchestrator_overrideAllowsOverridableDirsButNeverCriticalRoots() {
        val primaryRoot = tempFolder.newFolder("primary_override")
        val primaryDownload = File(primaryRoot, "Download").apply { mkdirs() }
        val primaryAndroidData = File(primaryRoot, "Android/data").apply { mkdirs() }
        val sdRoot = tempFolder.newFolder("usb_override")

        val primaryLower = primaryRoot.canonicalPath.lowercase()
        val sdLower = sdRoot.canonicalPath.lowercase()
        val allRoots = setOf(primaryLower, sdLower)

        // Default mode blocks overridable directories
        assertTrue(
            DestructiveOrchestrator.isHighRiskCanonicalPath(
                primaryDownload.canonicalPath.lowercase(),
                allRoots,
                primaryLower,
                allowOverridable = false
            )
        )
        assertTrue(
            DestructiveOrchestrator.isHighRiskCanonicalPath(
                primaryAndroidData.canonicalPath.lowercase(),
                allRoots,
                primaryLower,
                allowOverridable = false
            )
        )

        // Override mode permits primary Download & Android/data, but strictly blocks volume/OS roots
        assertFalse(
            DestructiveOrchestrator.isHighRiskCanonicalPath(
                primaryDownload.canonicalPath.lowercase(),
                allRoots,
                primaryLower,
                allowOverridable = true
            )
        )
        assertFalse(
            DestructiveOrchestrator.isHighRiskCanonicalPath(
                primaryAndroidData.canonicalPath.lowercase(),
                allRoots,
                primaryLower,
                allowOverridable = true
            )
        )
        assertTrue(
            DestructiveOrchestrator.isHighRiskCanonicalPath(
                primaryLower,
                allRoots,
                primaryLower,
                allowOverridable = true
            )
        )
        assertTrue(
            DestructiveOrchestrator.isHighRiskCanonicalPath(
                sdLower,
                allRoots,
                primaryLower,
                allowOverridable = true
            )
        )
        assertTrue(
            DestructiveOrchestrator.isHighRiskCanonicalPath(
                "/system",
                allRoots,
                primaryLower,
                allowOverridable = true
            )
        )

        // SAF override permits primary:Download & Android/data, but strictly blocks SAF tree roots
        assertFalse(
            DestructiveOrchestrator.isHighRiskSafDocId(
                "primary:Download",
                "primary:",
                "primary",
                allowOverridable = true
            )
        )
        assertFalse(
            DestructiveOrchestrator.isHighRiskSafDocId(
                "32EC-10F9:Android/data",
                "32EC-10F9:",
                "32EC-10F9",
                allowOverridable = true
            )
        )
        assertTrue(
            DestructiveOrchestrator.isHighRiskSafDocId(
                "primary:",
                "primary:",
                "primary",
                allowOverridable = true
            )
        )
        assertTrue(
            DestructiveOrchestrator.isHighRiskSafDocId(
                "32EC-10F9:",
                "32EC-10F9:",
                "32EC-10F9",
                allowOverridable = true
            )
        )
    }

    @Test
    fun testAllowHighRiskOverride_defaultsToFalse() {
        assertFalse(ShredderEngine.allowHighRiskOverride)
        assertFalse(ShredderEngine.allowHighRiskOverrideFlow.value)
    }

    // ==========================================
    // ShredderEngine Calculations & Recursion Tests
    // ==========================================

    @Test
    fun testCalculateTotalSizeAndCountFiles_withSafeRecursion() {
        val root = tempFolder.newFolder("root_test")
        val file1 = File(root, "file1.bin")
        file1.writeBytes(ByteArray(100))

        val subDir = File(root, "sub")
        subDir.mkdir()
        val file2 = File(subDir, "file2.bin")
        file2.writeBytes(ByteArray(250))

        val filesList = listOf(root)

        val fileCount = ShredderEngine.countFiles(filesList)
        assertEquals(2, fileCount)

        val totalSize = ShredderEngine.calculateTotalSize(filesList)
        assertEquals(350L, totalSize)
    }

    @Test
    fun testCalculateTotalSize_avoidsInfiniteLoopsWithSymlinks() {
        val root = tempFolder.newFolder("loop_test")
        val file1 = File(root, "real_file.bin")
        file1.writeBytes(ByteArray(50))

        val filesList = listOf(root, root, file1)

        val totalSize = ShredderEngine.calculateTotalSize(filesList)
        assertEquals(50L, totalSize)

        val count = ShredderEngine.countFiles(filesList)
        assertEquals(1, count)
    }

    // ==========================================
    // ShredAlgorithm Configuration Tests
    // ==========================================

    @Test
    fun testShredAlgorithms_specificationAndPasses() {
        val fast = ShredAlgorithm.Fast
        assertEquals("Fast (1-pass)", fast.name)
        assertEquals(1, fast.passes.size)
        assertTrue(fast.passes[0].type is PassType.RANDOM)

        val standard = ShredAlgorithm.Standard
        assertEquals("Standard (3-pass)", standard.name)
        assertEquals(3, standard.passes.size)
        assertTrue(standard.passes[0].type is PassType.RANDOM)
        assertTrue(standard.passes[1].type is PassType.PATTERN)
        assertTrue(standard.passes[2].type is PassType.RANDOM)

        val dod = ShredAlgorithm.DoD5220_22M
        assertEquals(7, dod.passes.size)
        assertTrue(dod.passes[0].type is PassType.ZEROS)
        assertTrue(dod.passes[1].type is PassType.ONES)
        assertTrue(dod.passes[2].type is PassType.RANDOM)
        assertTrue(dod.passes[3].type is PassType.PATTERN)
        assertTrue(dod.passes[4].type is PassType.ZEROS)
        assertTrue(dod.passes[5].type is PassType.ONES)
        assertTrue(dod.passes[6].type is PassType.RANDOM)

        val schneier = ShredAlgorithm.Schneier
        assertEquals(7, schneier.passes.size)
        assertTrue(schneier.passes[0].type is PassType.ZEROS)
        assertTrue(schneier.passes[1].type is PassType.ONES)
        assertTrue(schneier.passes[2].type is PassType.RANDOM)

        val gutmann = ShredAlgorithm.Gutmann
        assertEquals(35, gutmann.passes.size)
        repeat(4) { i ->
            assertTrue(gutmann.passes[i].type is PassType.RANDOM)
        }
        for (i in 31..34) {
            assertTrue(gutmann.passes[i].type is PassType.RANDOM)
        }
    }

    @Test
    fun testShredAlgorithm_fromNameFallback() {
        val parsed = ShredAlgorithm.fromName("Schneier (7-pass)")
        assertEquals(ShredAlgorithm.Schneier, parsed)

        val invalid = ShredAlgorithm.fromName("NonExistentAlgorithm")
        assertEquals(ShredAlgorithm.Standard, invalid)
    }

    @Test
    fun testFreeSpaceProgress_clampsAtNinetyNineUntilCleanup() {
        val p0 = ShredderEngine.computeFreeSpaceWipeProgress(0L, 100L)
        val pMid = ShredderEngine.computeFreeSpaceWipeProgress(50L, 100L)
        val pOver = ShredderEngine.computeFreeSpaceWipeProgress(200L, 100L)

        assertEquals(0f, p0, 0.0001f)
        assertEquals(0.5f, pMid, 0.0001f)
        assertEquals(0.99f, pOver, 0.0001f)
    }

    @Test
    fun testFreeSpaceWipe_cancelTransitionsToCancelled() {
        val storageRoot = tempFolder.newFolder("free_space_root")
        val sessionId = ShredderEngine.newSessionId()
        val latch = CountDownLatch(1)
        var finalResult: FreeSpaceWipeResult? = null

        ShredderEngine.wipeFreeSpaceSafely(storageRoot, sessionId) { result ->
            finalResult = result
            latch.countDown()
        }

        assertTrue(ShredderEngine.requestCancelFreeSpaceWipe(sessionId))

        if (!latch.await(20, TimeUnit.SECONDS)) {
            fail("Timed out waiting for free-space wipe cancellation result")
        }

        assertTrue(finalResult is FreeSpaceWipeResult.Cancelled)
        val state = ShredderEngine.freeSpaceWipeStateFlow.value
        assertEquals(FreeSpaceWipeStatus.CANCELLED, state.status)
    }

    @Test
    fun testIsOutOfSpaceFailure_handlesSyncFailedWhenDiskNearlyFull() {
        val syncEx = java.io.SyncFailedException("sync failed")
        assertTrue(ShredderEngine.isOutOfSpaceFailure(syncEx, 1024L * 1024L))
        assertFalse(ShredderEngine.isOutOfSpaceFailure(syncEx, 512L * 1024L * 1024L))
        assertFalse(ShredderEngine.isOutOfSpaceFailure(syncEx, null))

        val enospcMsg = java.io.IOException("write failed: ENOSPC (No space left on device)")
        assertTrue(ShredderEngine.isOutOfSpaceFailure(enospcMsg, 512L * 1024L * 1024L))
    }

    @Test
    fun testDeleteAfterShred_defaultsToFalse() {
        assertFalse(ShredderEngine.deleteAfterShred)
        assertFalse(ShredderEngine.deleteAfterShredFlow.value)
    }

    @Test
    fun testShredFiles_inPlaceByDefault_overwritesWithoutDeletingFilesOrDirs() {
        val root = tempFolder.newFolder("in_place_test")
        val sub = File(root, "sub").apply { mkdir() }
        val originalAlpha = ByteArray(256) { 'A'.code.toByte() }
        val originalBeta = ByteArray(512) { 'B'.code.toByte() }
        val alpha = File(root, "alpha.txt").apply { writeBytes(originalAlpha) }
        val beta = File(sub, "beta.bin").apply { writeBytes(originalBeta) }
        val empty = File(root, "empty.txt").apply { writeBytes(ByteArray(0)) }

        val latch = CountDownLatch(1)
        ShredderEngine.shredFiles(listOf(alpha, sub, empty)) {
            latch.countDown()
        }
        assertTrue("Timed out waiting for in-place shred", latch.await(20, TimeUnit.SECONDS))

        assertTrue("File should remain in place", alpha.exists())
        assertTrue("Subdirectory should remain in place", sub.exists() && sub.isDirectory)
        assertTrue("Nested file should remain in place", beta.exists())
        assertTrue("Zero-byte file should remain in place", empty.exists())

        assertEquals(originalAlpha.size.toLong(), alpha.length())
        assertEquals(originalBeta.size.toLong(), beta.length())
        assertEquals(0L, empty.length())

        assertFalse("File contents must be overwritten", originalAlpha.contentEquals(alpha.readBytes()))
        assertFalse("Nested file contents must be overwritten", originalBeta.contentEquals(beta.readBytes()))
    }

    @Test
    fun testShredFiles_withDeleteEnabled_deletesFilesAndDirs() {
        val root = tempFolder.newFolder("delete_test")
        val sub = File(root, "sub").apply { mkdir() }
        val gamma = File(sub, "gamma.bin").apply { writeBytes(ByteArray(256) { 'G'.code.toByte() }) }

        val latch = CountDownLatch(1)
        ShredderEngine.shredFiles(listOf(sub), deleteAfterShred = true) {
            latch.countDown()
        }
        assertTrue("Timed out waiting for shred & delete", latch.await(20, TimeUnit.SECONDS))

        assertFalse("File should be deleted when deleteAfterShred is true", gamma.exists())
        assertFalse("Directory should be deleted when deleteAfterShred is true", sub.exists())
    }

    @Test
    fun testShredFiles_inPlaceFailure_doesNotDeleteReadOnlyFile() {
        val root = tempFolder.newFolder("readonly_test")
        val original = ByteArray(64) { 'R'.code.toByte() }
        val readOnlyFile = File(root, "readonly.txt").apply {
            writeBytes(original)
            setReadOnly()
        }
        try {
            val latch = CountDownLatch(1)
            ShredderEngine.shredFiles(listOf(readOnlyFile), deleteAfterShred = false) {
                latch.countDown()
            }
            assertTrue("Timed out waiting for read-only shred", latch.await(20, TimeUnit.SECONDS))

            assertTrue("Read-only file must not be deleted on in-place failure", readOnlyFile.exists())
        } finally {
            readOnlyFile.setWritable(true)
        }
    }

    @Test
    fun testSemVerComparison_higherVersion_returnsTrue() {
        assertTrue(AppUpdateManager.isNewerVersion("1.6.2", "1.7.0"))
        assertTrue(AppUpdateManager.isNewerVersion("1.6.2", "1.6.3"))
        assertTrue(AppUpdateManager.isNewerVersion("1.6.2", "2.0.0"))
        assertTrue(AppUpdateManager.isNewerVersion("1.6.2", "1.6.2.1"))
    }

    @Test
    fun testSemVerComparison_sameOrLowerVersion_returnsFalse() {
        assertFalse(AppUpdateManager.isNewerVersion("1.6.2", "1.6.2"))
        assertFalse(AppUpdateManager.isNewerVersion("1.6.2", "1.6.1"))
        assertFalse(AppUpdateManager.isNewerVersion("1.6.2", "1.5.9"))
        assertFalse(AppUpdateManager.isNewerVersion("2.0.0", "1.9.9"))
    }

    @Test
    fun testSemVerComparison_vPrefixAndBuildMetadata_handledCorrectly() {
        assertTrue(AppUpdateManager.isNewerVersion("1.6.2", "v1.7.0"))
        assertTrue(AppUpdateManager.isNewerVersion("v1.6.2", "v1.7.0"))
        assertTrue(AppUpdateManager.isNewerVersion("1.6.2-beta1", "1.7.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.6.2", "v1.6.2"))
    }

    @Test
    fun testSemVerComparison_prereleaseVsRelease_handledCorrectly() {
        assertTrue(AppUpdateManager.isNewerVersion("1.7.0-rc.1", "1.7.0"))
        assertFalse(AppUpdateManager.isNewerVersion("1.7.0", "1.7.0-rc.1"))
    }

    @Test
    fun testShredFiles_failedOverwrite_doesNotDeleteFileEvenIfDeleteModeEnabled() {
        val root = tempFolder.newFolder("readonly_delete_test")
        val original = ByteArray(64) { 'R'.code.toByte() }
        val readOnlyFile = File(root, "readonly_delete.txt").apply {
            writeBytes(original)
            setReadOnly()
        }
        try {
            val latch = CountDownLatch(1)
            ShredderEngine.shredFiles(listOf(readOnlyFile), deleteAfterShred = true) {
                latch.countDown()
            }
            assertTrue("Timed out waiting for shred", latch.await(20, TimeUnit.SECONDS))

            assertTrue("File must NOT be deleted when overwrite fails, even if deleteAfterShred is true", readOnlyFile.exists())
        } finally {
            readOnlyFile.setWritable(true)
        }
    }
}
