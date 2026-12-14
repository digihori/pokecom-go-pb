package org.digihori.pb.desktop

import com.fazecast.jSerialComm.SerialPort
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.locks.LockSupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.digihori.pb.core.PbCassetteModel
import org.digihori.pb.session.ProgramBankFile

internal data class SerialTransmission(val source: String, val loadCommand: String, val bytes: ByteArray)

internal object PbSerial {
    const val BAUD = 9600
    const val MAX_RECEIVE_BYTES = 128 * 1024

    // Include the 8N1 frame time so the extra millisecond is between frames.
    private const val WRITE_INTERVAL_NANOS = (10_000_000_000L + BAUD - 1) / BAUD + 1_000_000L

    fun prepare(source: String, model: PbCassetteModel = PbCassetteModel.PB100): SerialTransmission {
        val allBanks = ProgramBankFile.hasBankHeadings(source)
        val segments = PbCassette.encode(source, filename = null, wav = false, allBanks = allBanks, model = model)
        return SerialTransmission(source, if (allBanks) "LOAD A" else "LOAD", encodeSegments(segments))
    }

    fun encode(source: String, model: PbCassetteModel = PbCassetteModel.PB100): ByteArray = prepare(source, model).bytes

    fun encodeSegments(segments: List<ByteArray>): ByteArray = ByteArrayOutputStream().apply {
        for ((index, segment) in segments.withIndex()) {
            repeat(if (index == 0) 320 else 224) { write(0x6F) }
            for (byte in segment) {
                val word = PbCassette.word(byte.toInt() and 0xFF)
                write(0x30 + (word and 0x3F))
                write(0x30 + (word shr 6))
            }
        }
    }.toByteArray()

    fun decode(raw: ByteArray, model: PbCassetteModel = PbCassetteModel.PB100): CassetteProgram =
        PbCassette.decode(decodeSegments(raw), model)

    fun decodeSegments(raw: ByteArray): List<List<Int>> {
        val segments = mutableListOf<MutableList<Int>>()
        var low = -1
        var leader = false
        val bytes = raw.filter { (it.toInt() and 0xFF) in 0x30..0x6F }
        for ((index, char) in bytes.withIndex()) {
            val part = char.toInt() - 0x30
            if (low < 0) {
                low = part
                continue
            }
            val word = low or (part shl 6)
            low = -1
            if (word == 0xFFF) {
                leader = true
                continue
            }
            require(PbCassette.validWord(word)) { "Invalid framing or parity at word ${index / 2 + 1}" }
            if (leader || segments.isEmpty()) segments.add(mutableListOf())
            segments.last().add((word shr 1) and 0xFF)
            leader = false
        }
        require(low < 0) { "Incomplete serial word" }
        return segments
    }

    suspend fun send(
        bytes: ByteArray,
        write: (Byte) -> Unit,
        progress: (Int) -> Unit,
        clock: () -> Long = System::nanoTime,
        pause: (Long) -> Unit = LockSupport::parkNanos,
    ) = withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        for ((index, value) in bytes.withIndex()) {
            context.ensureActive()
            write(value)
            val sent = index + 1
            if (sent == bytes.size) {
                progress(sent)
                break
            }
            val until = clock() + WRITE_INTERVAL_NANOS
            if (sent % 64 == 0) progress(sent)
            while (true) {
                context.ensureActive()
                val remaining = until - clock()
                if (remaining <= 0) break
                pause(remaining)
            }
        }
    }
}

internal data class DesktopSerialPort(val path: String, val description: String) {
    companion object {
        fun list(): List<DesktopSerialPort> = SerialPort.getCommPorts().map {
            DesktopSerialPort(it.systemPortPath, it.descriptivePortName)
        }
    }

    fun connect(): DesktopSerialConnection {
        val port = SerialPort.getCommPort(path)
        if (!port.setComPortParameters(PbSerial.BAUD, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY) ||
            !port.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED) ||
            !port.setComPortTimeouts(SerialPort.TIMEOUT_NONBLOCKING, 0, 0) || !port.openPort()) {
            if (port.isOpen) port.closePort()
            throw IOException("Could not configure or open $path (driver error ${port.lastErrorCode})")
        }
        return DesktopSerialConnection(port)
    }
}

internal class DesktopSerialConnection(private val port: SerialPort) : AutoCloseable {
    private val singleByte = ByteArray(1)

    @Synchronized fun read(buffer: ByteArray): Int {
        val read = port.readBytes(buffer, buffer.size)
        if (read < 0) throw IOException("Serial receive failed (driver error ${port.lastErrorCode})")
        return read
    }

    @Synchronized fun write(byte: Byte) {
        singleByte[0] = byte
        if (port.writeBytes(singleByte, 1) != 1) throw IOException("Serial send failed (driver error ${port.lastErrorCode})")
    }

    @Synchronized override fun close() {
        port.closePort()
    }
}
