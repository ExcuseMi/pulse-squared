package io.github.excusemi.pulsesquared

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** The NOTICE inside the app (an asset, part of every APK) is the repository's NOTICE: the attributions go out with the app. */
class NoticeAssetTest {
    @Test fun theAssetIsTheRepositoryNotice() {
        assertEquals("copy NOTICE to app/src/main/assets/NOTICE", File("../NOTICE").readText(), File("src/main/assets/NOTICE").readText())
    }
}
