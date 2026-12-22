package com.shadowcore.app.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageDownloadProgressTest {

    @Test
    fun progressPercent_returnsZeroWhenTotalUnknown() {
        val progress = ImageDownloadProgress(
            version = "15",
            status = ImageStatus.DOWNLOADING,
            downloadedBytes = 1024,
            totalBytes = 0,
        )
        assertEquals(0f, progress.progressPercent, 0.0001f)
    }

    @Test
    fun progressPercent_computesFractionAccurately() {
        val progress = ImageDownloadProgress(
            version = "13",
            status = ImageStatus.DOWNLOADING,
            downloadedBytes = 250,
            totalBytes = 1000,
        )
        assertEquals(0.25f, progress.progressPercent, 0.0001f)
    }
}
