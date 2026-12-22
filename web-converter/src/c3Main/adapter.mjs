// Module Worker dependencies are evaluated in order, in a vendor-local scope.
import "./kotlin-kotlin-stdlib.mjs";
import "./pokecom-go-pb-pb-core.mjs";
import "./pokecom-go-pb-pb-session.mjs";
import "./pokecom-go-pb-web-converter.mjs";
import {decodeCasio} from "./stream.mjs";
import {version, capabilities} from "./version.mjs";

const engine = globalThis["org.digihori.pb:web-converter"];
const error = (code, params = {}) => ({event:"error", diagnostics:[{code,severity:"error",params}]});
const success = fields => ({event:"result", diagnostics:[], ...fields});

function fail(code) {
    throw Object.assign(new Error(code), {diagnostic:code});
}

// Standalone File path for the CASIO worker. Common Web may instead call
// decodeCasio with a prevalidated PCM reader, without this RIFF scan.
async function wave(file, signal) {
    if (!(file instanceof Blob)) fail("INVALID_INPUT");
    const view = async (offset, bytes) => {
        signal?.throwIfAborted();
        const buf = await file.slice(offset, offset+bytes).arrayBuffer();
        if (buf.byteLength !== bytes) fail("TRUNCATED_INPUT");
        return new DataView(buf);
    };
    const riff = await view(0, 12);
    if (riff.getUint32(0) !== 0x52494646 || riff.getUint32(8) !== 0x57415645) fail("UNSUPPORTED_FORMAT");
    const end = 8 + riff.getUint32(4,true);
    if (end > file.size) fail("TRUNCATED_INPUT");
    if (end !== file.size) fail("INVALID_LENGTH");
    let fmt, data, length, chunks = 0;
    for (let at = 12; at < end;) {
        if (++chunks > 4096) fail("LIMIT_EXCEEDED");
        if (end-at < 8) fail("TRUNCATED_INPUT");
        const hdr = await view(at,8);
        const size = hdr.getUint32(4,true);
        at += 8;
        if (size > end-at) fail("TRUNCATED_INPUT");
        switch (hdr.getUint32(0)) {
            case 0x666d7420: { // fmt
                if (fmt || size < 16) fail("UNSUPPORTED_FORMAT");
                const fields = await view(at,16);
                const tag = fields.getUint16(0,true);
                if (tag !== 1 && tag !== 3) fail("UNSUPPORTED_FORMAT");
                fmt = {encoding:tag === 1 ? "pcm" : "float", channels:fields.getUint16(2,true),
                    sampleRate:fields.getUint32(4,true), blockAlign:fields.getUint16(12,true),
                    bits:fields.getUint16(14,true)};
                if (!fmt.blockAlign || fields.getUint32(8,true) !== fmt.sampleRate * fmt.blockAlign)
                    fail("INVALID_LENGTH");
                break;
            }
            case 0x64617461: // data
                if (data !== undefined) fail("UNSUPPORTED_FORMAT");
                data = at;
                length = size;
                break;
        }
        at += size;
        // The historical encoder can omit the last odd data pad.
        if (size % 2 && (at !== end || data !== at-size)) at++;
        if (at > end) fail("TRUNCATED_INPUT");
    }
    if (!fmt || data === undefined) fail("UNSUPPORTED_FORMAT");
    if (!length || length % fmt.blockAlign) fail("INVALID_LENGTH");
    fmt.totalFrames = length / fmt.blockAlign;
    return {fmt, read:async (i,n) => {
        const start = data + i * fmt.blockAlign;
        return new Uint8Array(await file.slice(start,start+n*fmt.blockAlign).arrayBuffer());
    }};
}

export async function execute(job, signal, progress) {
    const {op, model, format} = job;
    if (job.api !== version.api || job.vendor !== version.vendor) return error("API_MISMATCH");
    if (op === "getVersion") return success(version);
    if (op === "capabilities") return success({capabilities});
    if (!capabilities.models.some(m => m.id === model)) return error("UNSUPPORTED_MODEL");
    if (format !== undefined && !["SAVE","SAVE A"].includes(format)) return error("UNSUPPORTED_FORMAT");
    if (op === "validate" || op === "encode") {
        if (!format || typeof job.text !== "string" || typeof job.name !== "string" ||
            (job.bank !== undefined && (!Number.isInteger(job.bank) || job.bank < 0 || job.bank > 9)) ||
            (job.expanded !== undefined && typeof job.expanded !== "boolean")) return error("INVALID_INPUT");
        let out;
        try {
            out = engine.convert(job.text,job.name,format === "SAVE A",job.bank ?? 0,
                model === "PB-110",job.expanded ?? false);
        } catch (e) {
            return error("INVALID_INPUT",{detail:e.message});
        }
        const meta = {name:job.name,steps:out.steps,lines:out.lines,bank:out.bank,banks:out.banks};
        if (out.error) return {...error("VALIDATION_ERROR",{detail:out.error}),meta};
        const result = success({format,meta});
        if (op === "encode") {
            result.kind = "wav";
            result.bytes = out.wav.buffer;
        }
        return result;
    }
    if (op !== "analyze" && op !== "decode") return error("UNSUPPORTED_OPERATION");
    try {
        const {fmt, read} = await wave(job.file, signal);
        const result = await decodeCasio(engine,fmt,read,{model,channel:job.channel,signal,progress});
        if (result.meta) result.meta.pcm = fmt;
        if (result.event === "result") {
            if (format && result.format !== format) return error("FORMAT_MISMATCH",{detected:result.format});
            if (op === "analyze") {
                delete result.text;
                result.candidates = [result.format];
            }
        }
        return result;
    } catch (e) {
        if (signal?.aborted) return {event:"cancelled"};
        return error(e.diagnostic ?? (e instanceof DOMException ? "READ_ERROR" : "INTERNAL_ERROR"));
    }
}
