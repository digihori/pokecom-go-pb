package org.digihori.pb.ios

import kotlinx.cinterop.*
import org.digihori.pb.session.ProgramBankFile
import org.digihori.pb.session.ProgramQrTransfer
import platform.zlib.Z_OK
import platform.zlib.uncompress

/** Swift receives null for a QR that cannot be loaded as bank source. */
@OptIn(ExperimentalForeignApi::class)
fun decodeProgramQr(payload: String): String? = runCatching {
    val source = ProgramQrTransfer.decode(payload) { bytes, expectedSize ->
        memScoped {
            val length = alloc<ULongVar>()
            length.value = expectedSize.toULong()
            val output = ByteArray(expectedSize)
            val status = bytes.usePinned { input ->
                output.usePinned { destination ->
                    uncompress(destination.addressOf(0).reinterpret(), length.ptr,
                        input.addressOf(0).reinterpret(), bytes.size.toULong())
                }
            }
            require(status == Z_OK && length.value == expectedSize.toULong())
            output
        }
    }
    ProgramBankFile.decode(source)
    source
}.getOrNull()
