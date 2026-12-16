package app.tars

import app.tars.update.UpdateChecker
import org.junit.Assert.*
import org.junit.Test

class UpdateCheckerTest {
    @Test fun newer() {
        assertTrue(UpdateChecker.isNewer("0.2.0", "0.1.9"))
        assertTrue(UpdateChecker.isNewer("1.0", "0.9.9"))
        assertFalse(UpdateChecker.isNewer("0.1.0", "0.1.0"))
        assertFalse(UpdateChecker.isNewer("0.1.0", "0.1.1"))
    }
}
