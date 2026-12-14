package org.digihori.pb.desktop

import java.nio.file.Files
import java.nio.file.Path
import org.digihori.pb.core.PbCassetteModel

internal typealias WavAudio = org.digihori.pb.session.WavAudio
internal typealias WavFrame = org.digihori.pb.session.WavFrame
internal typealias WavIssue = org.digihori.pb.session.WavIssue
internal typealias WavAnalysis = org.digihori.pb.session.WavAnalysis

internal object PbWav {
    fun encode(source: String, filename: String, model: PbCassetteModel = PbCassetteModel.PB100) =
        org.digihori.pb.session.PbWav.encode(source, filename, model)
    fun read(bytes: ByteArray) = org.digihori.pb.session.PbWav.read(bytes)
    fun read(path: Path): WavAudio = Files.newInputStream(path).use {
        read(it.readNBytes(org.digihori.pb.session.PbWav.MAX_FILE + 1))
    }
    fun analyze(audio: WavAudio, channel: Int, model: PbCassetteModel = PbCassetteModel.PB100) =
        org.digihori.pb.session.PbWav.analyze(audio, channel, model)
}
