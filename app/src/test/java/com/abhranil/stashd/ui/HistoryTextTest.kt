package com.abhranil.stashd.ui

import com.abhranil.stashd.data.db.FailureReason
import com.abhranil.stashd.data.db.FileTaskEntity
import com.abhranil.stashd.data.db.TaskState
import com.abhranil.stashd.ui.screens.reasonText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTextTest {
    private val picked = FileTaskEntity(
        batchId = 1, sourceKey = "source", fileId = "content://example/source", resourceKey = null,
        dirSegments = emptyList(), plannedName = "report.pdf", size = 150, md5 = null,
        modifiedTime = 1, state = TaskState.FAILED, errorReason = FailureReason.FORBIDDEN,
    )

    @Test fun pickerFailuresExplainHowToReselectOrExportTheSource() {
        assertTrue(reasonText(picked).contains("Android file picker"))
        val virtual = picked.copy(state = TaskState.SKIPPED, errorReason = FailureReason.CANNOT_DOWNLOAD)
        assertTrue(reasonText(virtual).contains("Export a copy"))
        assertFalse(reasonText(virtual).contains("Drive"))
    }

    @Test fun partialProgressOnlyClaimsKeptBytesWithAnActualPartialAndExplainsProviderLimits() {
        val failed = picked.copy(bytesDone = 100, errorReason = FailureReason.RETRIES_EXHAUSTED)
        assertEquals(reasonText(failed.copy(bytesDone = 0)), reasonText(failed))
        val partial = failed.copy(tempName = "report.pdf.stashdpart")
        assertTrue(reasonText(partial).contains("100 B of 150 B kept"))
        assertTrue(reasonText(partial).contains("may restart"))
        assertFalse(reasonText(partial.copy(fileId = "drive-file-id")).contains("provider"))
    }
}
