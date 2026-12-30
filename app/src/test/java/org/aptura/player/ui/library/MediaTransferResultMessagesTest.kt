package org.aptura.player.ui.library

import org.aptura.player.core.media.MediaTransferFailure
import org.aptura.player.core.media.MediaTransferJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A move has two independent outcomes: the copy and Android's deletion decision. The dialog must never hide a
 * successful copy just because deletion was denied, or the user will retry the move and duplicate every file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaTransferResultMessagesTest {

    private fun uri(index: Int) = "content://source/$index"

    private fun job(total: Int, copied: Int, failed: Int = 0) = MediaTransferJob(
        id = "job",
        sources = (1..total).map(::uri),
        destination = "content://tree/root",
        isMove = true,
        fromClipboard = false,
        copiedUris = (1..copied).map(::uri),
        failedUris = ((copied + 1)..(copied + failed)).map(::uri)
    )

    private fun titles(vararg indexes: Int) = indexes.associate { uri(it) to "Video $it" }

    @Test
    fun everyOriginalDeleted_reportsACompleteMove() {
        val result = moveResultMessage(
            job = job(total = 2, copied = 2),
            deletedUris = listOf(uri(1), uri(2)),
            notDeletedUris = emptyList(),
            titlesByUri = titles(1, 2)
        )

        assertEquals("Move complete", result.title)
        assertTrue(result.message.contains("2 of 2 videos moved"))
        assertTrue(result.message.contains("originals were removed"))
    }

    @Test
    fun deletionDenied_saysTheCopiesExistInsteadOfOnlyMoveNotCompleted() {
        val result = moveResultMessage(
            job = job(total = 2, copied = 2),
            deletedUris = emptyList(),
            notDeletedUris = listOf(uri(1), uri(2)),
            titlesByUri = titles(1, 2)
        )

        assertEquals("Copied, originals kept", result.title)
        assertTrue(result.message.contains("2 of 2 videos copied to the selected folder"))
        assertTrue("the user must be told the copies exist", result.message.contains("both places"))
        assertTrue(result.message.contains("Video 1"))
        assertTrue(result.message.contains("Delete the originals from the library after checking the copies"))
        assertFalse("a denied deletion must not be described as if nothing happened", result.message.contains("Move not completed"))
    }

    @Test
    fun partialDeletion_reportsCopiedDeletedAndKeptSeparately() {
        val result = moveResultMessage(
            job = job(total = 3, copied = 3),
            deletedUris = listOf(uri(1)),
            notDeletedUris = listOf(uri(2), uri(3)),
            titlesByUri = titles(1, 2, 3)
        )

        assertEquals("Move partially complete", result.title)
        assertTrue(result.message.contains("3 of 3 videos copied"))
        assertTrue(result.message.contains("1 original deleted"))
        assertTrue(result.message.contains("2 originals"))
        assertTrue(result.message.contains("Video 2") && result.message.contains("Video 3"))
    }

    @Test
    fun failedCopies_areNamedAsStillInTheLibrary() {
        val result = moveResultMessage(
            job = job(total = 3, copied = 2, failed = 1),
            deletedUris = listOf(uri(1), uri(2)),
            notDeletedUris = emptyList(),
            titlesByUri = titles(1, 2, 3)
        )

        assertEquals("Move partially complete", result.title)
        assertTrue(result.message.contains("2 of 3 videos copied"))
        assertTrue(result.message.contains("Not copied (originals kept)"))
        assertTrue(result.message.contains("Video 3"))
    }

    @Test
    fun longFailureLists_areBounded() {
        val uris = (1..5).map(::uri)
        val names = describeVideoUris(uris, (1..5).associate { uri(it) to "Video $it" })

        assertEquals("Video 1, Video 2, Video 3, and 2 more", names)
    }

    @Test
    fun aCancelledMove_saysHowFarItGotAndThatNothingWasDeleted() {
        val result = cancelledMessage(job(total = 3, copied = 1).copy(cancelled = true, fromClipboard = true))

        assertEquals("Transfer cancelled", result.title)
        assertTrue(result.message.startsWith("1 of 3 videos were copied"))
        assertTrue(result.message.contains("The unfinished file was removed"))
        assertTrue(result.message.contains("No originals were deleted"))
        assertTrue(result.message.endsWith("The clipboard still holds every item."))
    }

    @Test
    fun withoutEnoughSpace_bothSizesAreNamed() {
        val full = job(total = 2, copied = 0).copy(
            failure = MediaTransferFailure.NOT_ENOUGH_SPACE,
            requiredBytes = 2_000_000_000L,
            availableBytes = 1_000_000_000L
        )
        val result = failedMessage(full)

        assertEquals("Not enough space", result.title)
        assertTrue(result.message.contains(MediaFormatters.formatFileSize(2_000_000_000L)))
        assertTrue(result.message.contains(MediaFormatters.formatFileSize(1_000_000_000L)))
        assertTrue(result.message.contains("Nothing was copied"))

        val halfway = failedMessage(full.copy(copiedUris = listOf(uri(1))))
        assertTrue(halfway.message.contains("1 of 2 videos were already copied"))
        assertTrue(halfway.message.contains("The remaining 1 video needs"))
        assertTrue(halfway.message.contains("No originals were deleted"))
    }

    @Test
    fun aTransferThatBroke_saysWhatIsLeft() {
        val move = failedMessage(job(total = 2, copied = 0).copy(failure = MediaTransferFailure.UNKNOWN))
        val copy = failedMessage(job(total = 2, copied = 1).copy(failure = MediaTransferFailure.PROVIDER, isMove = false))

        assertEquals("Move not completed", move.title)
        assertTrue(move.message.contains("Nothing was copied. No originals were deleted."))
        assertEquals("Copy not completed", copy.title)
        assertTrue(copy.message.contains("1 of 2 videos were copied. Your original files are unchanged."))
    }

    @Test
    fun aFinishedCopy_namesTheVideosItCouldNotCopy() {
        fun copy(copied: Int, failed: Int) =
            copiedMessage(job(total = copied + failed, copied = copied, failed = failed).copy(isMove = false), titles(1, 2, 3))

        assertEquals("Copy complete", copy(copied = 2, failed = 0).title)
        assertEquals("Copy not completed", copy(copied = 0, failed = 1).title)
        val partly = copy(copied = 1, failed = 1)
        assertEquals("Copy partially complete", partly.title)
        assertEquals("1 video copied to the selected folder.\nNot copied (originals kept): Video 2.", partly.message)
    }

    @Test
    fun aMoveThatCopiedNothing_deletesNothingAndSaysSo() {
        val result = copiedMessage(job(total = 1, copied = 0, failed = 1), titles(1))

        assertEquals("Move not completed", result.title)
        assertTrue(result.message.contains("No originals were deleted"))
        assertTrue(result.message.contains("Video 1"))
    }

    @Test
    fun keptOriginals_areCountedWithTheCopies() {
        assertTrue(originalsKeptMessage(job(total = 1, copied = 1)).message.startsWith("The video was copied"))
        assertTrue(originalsKeptMessage(job(total = 2, copied = 2)).message.startsWith("All 2 videos"))
        assertTrue(originalsKeptMessage(job(total = 3, copied = 2, failed = 1)).message.contains("1 failed to copy"))
    }

    @Test
    fun aMoveInPlace_reportsOnlyWhatHappened() {
        fun moved(ok: Int, failed: Int) = movedInPlaceMessage(
            MoveBatchResult((1..ok).map(::uri), (1..failed).map { uri(100 + it) }, "Movies"),
            "Movies"
        )

        assertEquals(TransferResultMessage("Move complete", "Moved 1 video to Movies."), moved(1, 0))
        assertEquals("Move partially complete", moved(1, 1)?.title)
        assertEquals("Could not move the selected videos to Movies.", moved(0, 2)?.message)
        assertEquals(null, moved(0, 0))
    }
}
