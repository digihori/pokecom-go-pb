package org.digihori.pb.session

class CassetteTransfer(
    val command: String,
    val outgoing: List<ByteArray>?,
    val accepts: (List<List<Int>>) -> Boolean,
)

internal class CassetteFileCancelled : RuntimeException()
