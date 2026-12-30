package com.nikonlink.app.shared.update

import org.junit.Assert.*
import org.junit.Test

class PreviewChannelTest {
    @Test fun manualCheckSelectsHighestPublishedApkFromOurRepository() {
        assertTrue(UpdateChecker.RELEASES_API_URL.startsWith("https://api.github.com/repos/xiaoqingfeng0526/N-link/releases?"))
        assertEquals("https://github.com/xiaoqingfeng0526/N-link/releases", UpdateChecker.RELEASES_PAGE_URL)
        val raw = """[
          {"tag_name":"v4.0.0","draft":true,"assets":[{"name":"test.apk","browser_download_url":"draft"}]},
          {"tag_name":"v3.8.0","assets":[]},
          {"tag_name":"v3.5.0-preview.20261212.2","prerelease":true,"assets":[{"name":"test.apk","browser_download_url":"preview"}]},
          {"tag_name":"v3.5.0-preview.20261212","assets":[{"name":"test.apk","browser_download_url":"older"}]}
        ]"""
        assertEquals("preview", UpdateChecker.latestInstallable(raw)?.apkDownloadUrl())
        assertNull(UpdateChecker.latestInstallable("[]"))
    }
}
