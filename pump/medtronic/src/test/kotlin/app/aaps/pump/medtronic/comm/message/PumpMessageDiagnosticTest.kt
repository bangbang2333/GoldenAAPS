package app.aaps.pump.medtronic.comm.message

import app.aaps.core.interfaces.logging.AAPSLogger
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

class PumpMessageDiagnosticTest {

    private val logger: AAPSLogger = mock()

    @Test
    fun `diagnostics classify missing command without exposing addresses`() {
        val response = PumpMessage(logger, byteArrayOf())
        val diagnostic = response.diagnosticSummary(byteArrayOf(1, 2, 3))

        assertFalse(response.isValid())
        assertTrue(diagnostic.contains("receivedLength=0"))
        assertTrue(diagnostic.contains("commandByte=missing"))
        assertTrue(diagnostic.contains("commandType=missing"))
        assertFalse(diagnostic.contains("01 02 03"))
    }

    @Test
    fun `diagnostics report command recognition and address match without address bytes`() {
        val response = PumpMessage(
            logger,
            byteArrayOf(0xA7.toByte(), 1, 2, 3, 0x80.toByte(), 0)
        )
        val diagnostic = response.diagnosticSummary(byteArrayOf(1, 2, 3))

        assertTrue(diagnostic.contains("addressMatches=true"))
        assertTrue(diagnostic.contains("commandByte=0x80"))
        assertTrue(diagnostic.contains("commandRecognized=true"))
        assertFalse(diagnostic.contains("01 02 03"))
    }
}
