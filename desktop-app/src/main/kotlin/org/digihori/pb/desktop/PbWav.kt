package org.digihori.pb.desktop

import java.nio.file.Files
import java.nio.file.Path

internal typealias WavAudio = org.digihori.pb.session.WavAudio
internal typealias WavFrame = org.digihori.pb.session.WavFrame
internal typealias WavIssue = org.digihori.pb.session.WavIssue
internal typealias WavAnalysis = org.digihori.pb.session.WavAnalysis

internal object PbWav {
    fun encode(source: String, filename: String) = org.digihori.pb.session.PbWav.encode(source, filename)
    fun read(bytes: ByteArray) = org.digihori.pb.session.PbWav.read(bytes)
    fun read(path: Path): WavAudio = Files.newInputStream(path).use {
        read(it.readNBytes(org.digihori.pb.session.PbWav.MAX_FILE + 1))
    }
    fun analyze(audio: WavAudio, channel: Int) = org.digihori.pb.session.PbWav.analyze(audio, channel)
}
