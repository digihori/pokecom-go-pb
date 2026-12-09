package org.digihori.pb.desktop

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.Decoder
import org.digihori.pb.core.ProgramCapacity
import org.digihori.pb.session.ProgramBankFile
import org.digihori.pb.session.ProgramQrCompression
import org.digihori.pb.session.ProgramQrTransfer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ProgramQrTest {
    @Test fun expandedMemoryProgramRoundTripsThroughOneQr() {
        val random = Random(100)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val lines = (1..43).associate { line ->
            val content = (1..30).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
            line * 10 to "PRINT \"$content\""
        }
        val steps = lines.entries.sumOf { ProgramCapacity.lineSteps(it.key, it.value) }
        assertTrue(steps in 1500..ProgramCapacity.EXPANDED)
        val bank = lines.entries.joinToString("\n") { "${it.key} ${it.value}" }
        val banks = (0..9).associateWith { if (it == 8) bank else "" }
        val source = ProgramBankFile.encode(banks)
        val payload = ProgramQrTransfer.encode(source, ProgramQrCompression::compress)
        // The decoder takes a symbol matrix without the quiet border used for camera scanning.
        val symbol = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(com.google.zxing.EncodeHintType.MARGIN to 0))
        val read = Decoder().decode(symbol).text
        assertEquals(banks, ProgramBankFile.decode(ProgramQrTransfer.decode(read, ProgramQrCompression::decompress)))
        assertFailsWith<IllegalArgumentException> {
            ProgramQrTransfer.decode("https://example.org", ProgramQrCompression::decompress)
        }
    }
}
