// Worker-side adapter. read(firstFrame, count) must return a view of immutable
// interleaved little-endian PCM, and may be called again for the same range.
export async function decodeCasio(engine, format, read, options = {}) {
    const {sampleRate, bits, channels, totalFrames, encoding, blockAlign} = format;
    const {model, channel = "auto", signal, progress, maxFrames = 65536} = options;
    const error = code => ({event: "error", diagnostics: [{code, severity: "error", params: {}}]});
    if (!["PB-100", "PB-110"].includes(model) || ![1, 2].includes(channels) ||
        !Number.isInteger(sampleRate) || sampleRate < 8000 || sampleRate > 192000 ||
        ![8, 16, 24, 32].includes(bits) || blockAlign !== bits / 8 * channels ||
        !(encoding === "pcm" || (encoding === "float" && bits === 32)) ||
        !(channel === "auto" || (Number.isInteger(channel) && channel >= 0 && channel < channels))) {
        return error("UNSUPPORTED_FORMAT");
    }
    if (!Number.isSafeInteger(totalFrames) || totalFrames < 1 || totalFrames > 0xffffffff ||
        !Number.isSafeInteger(maxFrames) || maxFrames < 1) return error("INVALID_LENGTH");
    const limit = Math.min(maxFrames, Math.floor(8388608 / blockAlign));
    const n = Math.ceil(totalFrames / limit);
    const q = Math.floor(totalFrames / n);
    let firstError;
    for (const track of channel === "auto" ? (channels === 2 ? [0, 1] : [0]) : [channel]) {
        const decoder = new engine.CasioStream(sampleRate, bits, encoding === "float", channels,
            track, totalFrames, model === "PB-110");
        try {
            for (let pass = 1; ; pass++) {
                let first = 0;
                for (let i = 0; i < n; i++) {
                    if (signal?.aborted) return {event: "cancelled"};
                    const count = q + (i < totalFrames % n ? 1 : 0);
                    const data = await read(first, count);
                    if (signal?.aborted) return {event: "cancelled"};
                    if (!ArrayBuffer.isView(data) || data.byteLength !== count * blockAlign)
                        return error("TRUNCATED_INPUT");
                    // Yield within large slices even when read() resolves synchronously.
                    for (let j = 0; j < count; j += 32768) {
                        const frames = Math.min(count - j, 32768);
                        decoder.feed(new Int8Array(data.buffer, data.byteOffset + j * blockAlign,
                            frames * blockAlign), first);
                        first += frames;
                        progress?.({channel: track, pass, processedFrames: first, totalFrames});
                        if (first % 32768 < frames && signal) await new Promise(r => setTimeout(r, 0));
                        if (signal?.aborted) return {event: "cancelled"};
                    }
                }
                const result = decoder.finishPass();
                if (!result) continue;
                if (result.event === "result") return result;
                if (!firstError || result.meta.byteCount > (firstError.meta?.byteCount ?? -1)) firstError = result;
                break;
            }
        } catch (e) {
            if (signal?.aborted) return {event: "cancelled"};
            if (e.message !== "LIMIT_EXCEEDED") throw e;
            firstError ??= error("LIMIT_EXCEEDED");
        } finally {
            decoder.cancel();
        }
    }
    return firstError;
}
