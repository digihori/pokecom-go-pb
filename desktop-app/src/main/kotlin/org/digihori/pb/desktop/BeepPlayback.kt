package org.digihori.pb.desktop

import java.io.ByteArrayInputStream
import javax.sound.sampled.AudioSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.digihori.pb.core.PbBeep
import org.digihori.pb.session.PbBeepAudio

internal fun CoroutineScope.playBasicBeep(tone: PbBeep) {
    launch(Dispatchers.IO) {
        runCatching {
            AudioSystem.getAudioInputStream(ByteArrayInputStream(PbBeepAudio.wave(tone))).use { pcm ->
                AudioSystem.getSourceDataLine(pcm.format).use { line ->
                    line.open(pcm.format)
                    line.start()
                    val samples = pcm.readAllBytes()
                    line.write(samples, 0, samples.size)
                    line.drain()
                }
            }
        }
    }
}
