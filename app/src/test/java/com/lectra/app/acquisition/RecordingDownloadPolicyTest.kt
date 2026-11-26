package com.lectra.app.acquisition

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingDownloadPolicyTest {
    @Test fun `only expected HTTPS download hosts are accepted`() {
        assertTrue(RecordingDownloadPolicy.isAllowedUrl("https://d123.cloudfront.net/video.mp4?synthetic=1"))
        assertTrue(RecordingDownloadPolicy.isAllowedUrl("https://au.bbcollab.com/download/synthetic"))
        assertTrue(RecordingDownloadPolicy.isAllowedUrl("https://au-lti.bbcollab.com/download/synthetic"))
        assertFalse(RecordingDownloadPolicy.isAllowedUrl("http://d123.cloudfront.net/video.mp4"))
        assertFalse(RecordingDownloadPolicy.isAllowedUrl("https://cloudfront.net/video.mp4"))
        assertFalse(RecordingDownloadPolicy.isAllowedUrl("https://d123.cloudfront.net.evil.test/video.mp4"))
        assertFalse(RecordingDownloadPolicy.isAllowedUrl("https://user@d123.cloudfront.net/video.mp4"))
        assertFalse(RecordingDownloadPolicy.isAllowedUrl("https://d123.cloudfront.net:444/video.mp4"))
    }
}
