import assert from "node:assert/strict";
import {readFileSync, openSync, readSync, closeSync} from "node:fs";
import {createHash} from "node:crypto";
import vm from "node:vm";
import {decodeCasio} from "./build/stream/stream.mjs";

const ctx = vm.createContext({});
for (const file of ["kotlin-kotlin-stdlib", "pokecom-go-pb-pb-core", "pokecom-go-pb-pb-session",
    "pokecom-go-pb-web-converter"]) {
    vm.runInContext(readFileSync(new URL("./build/stream/" + file + ".js", import.meta.url), "utf8"), ctx);
}
const engine = ctx["org.digihori.pb:web-converter"];
const model = "PB-100";
function encode(source, all = false, v2 = false) {
    const out = engine.convert(source, "TEST", all, 0, v2, true);
    assert.equal(out.error, "");
    return Buffer.from(out.wav).subarray(44);
}
const pcm = encode("10 END");
const format = (data, channels = 1) => ({sampleRate: 22050, bits: 8, channels,
    totalFrames: data.length / channels, encoding: "pcm", blockAlign: channels});
const run = (data, options = {}, channels = 1) => decodeCasio(engine, format(data, channels),
    (i, n) => data.subarray(i * channels, (i+n) * channels), {model, ...options});

function split(data, step, v2 = false) {
    const d = new engine.CasioStream(22050, 8, false, 1, 0, data.length, v2);
    for (;;) {
        for (let i = 0; i < data.length;) {
            const end = Math.min(data.length, i + step(i));
            d.feed(data.subarray(i, end), i);
            i = end;
        }
        const result = d.finishPass();
        if (result) return result;
    }
}
let seed = 1234;
const random = () => 1 + ((seed = Math.imul(seed, 1664525) + 1013904223 >>> 0) % 7901);
async function compare(data, v2 = false) {
    const full = split(data, () => data.length, v2);
    assert.deepEqual(split(data, random, v2), full);
    const equal = await run(data, {maxFrames: 4093, model: v2 ? "PB-110" : model});
    assert.deepEqual(equal, full);
    return full;
}
const single = await compare(pcm);

assert.equal(single.text, "10 END");
assert.deepEqual(split(pcm, () => 1), single);
assert.equal(single.meta.name, "TEST");
assert.equal(single.meta.byteCount, 18);
assert.equal((await compare(encode("10 BEEP 1", false, true), true)).text, "10 BEEP 1");
const lines = Array.from({length: 40}, (_, i) => (i+1) + " END").join("\n");
const multi = await compare(encode(lines));
assert.equal(multi.text, lines);
assert.ok(multi.meta.segments.length > 2);
const banks = await compare(encode("[P2]\n10 END\n[P9]\n10 X=1", true));
assert.equal(banks.format, "SAVE A");
assert.equal(banks.meta.segments.length, 2);
assert.equal(banks.text, Array.from({length:10}, (_, i) =>
    "[P"+i+"]\n" + (i===2 ? "10 END\n" : i===9 ? "10 X=1\n" : "")).join(""));

const stereo = Buffer.alloc(2 * pcm.length, 128);
for (let i=0; i<pcm.length; i++) stereo[2*i+1] = pcm[i];
assert.equal((await run(stereo, {}, 2)).meta.channel, 1);
assert.equal((await run(stereo, {channel: 1}, 2)).text, "10 END");
assert.equal((await run(stereo, {channel: 0}, 2)).diagnostics[0].code, "NO_SIGNAL");
const damaged = Buffer.from(pcm);
const start = single.meta.segments[1].firstFrame;
damaged.fill(128, start + 940, start + 1130);
const invalid = await compare(damaged);
assert.equal(invalid.event, "error");
assert.equal(invalid.diagnostics[0].code, "INVALID_FRAME");
assert.equal(invalid.diagnostics[0].blockIndex, 1);
assert.ok(Math.abs(invalid.diagnostics[0].frameOffset - start - 882) < 10);
assert.equal((await compare(pcm.subarray(0,-2000))).event, "error");
assert.deepEqual(split(damaged, () => 1), invalid);
const cancelledRead = new AbortController();
const interrupted = await decodeCasio(engine, format(pcm), async (i,n) => {
    cancelledRead.abort();
    return pcm.subarray(i,i+n);
}, {model,signal:cancelledRead.signal});
assert.equal(interrupted.event,"cancelled");
const ctrl = new AbortController();
assert.equal((await run(pcm, {signal:ctrl.signal, progress: () => ctrl.abort()})).event, "cancelled");
assert.deepEqual(await run(pcm), single);
assert.equal((await decodeCasio(engine, format(pcm), () => pcm.subarray(0,1), {model})).diagnostics[0].code,
    "TRUNCATED_INPUT");
assert.equal((await run(pcm, {channel: 1})).diagnostics[0].code, "UNSUPPORTED_FORMAT");
const partial = new engine.CasioStream(22050, 8, false, 1, 0, pcm.length, false);
assert.throws(() => partial.feed(pcm, 1), /INVALID_CHUNK/);
partial.feed(pcm.subarray(0, 2), 0);
assert.throws(() => partial.finishPass(), /TRUNCATED_INPUT/);
partial.cancel();
assert.throws(() => partial.feed(pcm, 0), /CLOSED/);

// Legacy square-wave serial words, including a PUT header and one numeric slot.
function square(blocks, cell = 72) {
    const samples = [];
    function bit(mark) {
        for (let i=0; i<cell; i++) samples.push((i * (mark ? 8 : 4)) % cell < cell/2 ? 255 : 0);
    }
    for (const block of blocks) {
        for (let i=0; i<100; i++) bit(true);
        for (const byte of block) {
            bit(false);
            let parity = 0;
            for (let i=0; i<8; i++) {
                const b = byte >> i & 1;
                bit(b);
                parity ^= b;
            }
            bit(parity);
            bit(true);
            bit(true);
        }
    }
    return Buffer.from(samples);
}
const put = await compare(square([[0xef,...Array(9).fill(0),8], [2,...Array(8).fill(0),0xf0,0]]));
assert.equal(put.format, "PUT");
assert.equal(put.diagnostics[0].code, "UNSUPPORTED_FORMAT");
assert.equal(put.text, undefined);
const words = [[0xdf,...Array(8).fill(0),0x10,0], [2,0x10,0,0xaa,0xff,0xf0,0]];
const old = square(words);
let passes = 0;
const slow = await run(square(words,78), {progress: p => passes = p.pass});
assert.equal(slow.text, "10 END");
assert.equal(passes, 3);
assert.equal((await compare(old)).text, "10 END");
// All supported sample representations must preserve the same frame offsets.
for (const [encoding, bits] of [["pcm",16], ["pcm",24], ["pcm",32], ["float",32]]) {
    const width = bits / 8;
    const bytes = Buffer.alloc(old.length * width);
    old.forEach((v, i) => {
        if (encoding === "float") bytes.writeFloatLE((v-128)/128, i*width);
        else bytes.writeIntLE((v-128) * 2**(bits-8), i*width, width);
    });
    const result = await decodeCasio(engine, {...format(old), encoding, bits, blockAlign:width},
        (i,n) => bytes.subarray(i*width,(i+n)*width), {model});
    assert.deepEqual(result, await run(old));
}

// Simulate a long file without ever allocating its silence prefix as a whole.
const prefix = 8000001;
const long = await decodeCasio(engine, {...format(old), totalFrames:prefix+old.length}, (i,n) => {
    assert.ok(n <= 65536);
    const bytes = Buffer.alloc(n,128);
    if (i+n > prefix) old.copy(bytes, Math.max(0,prefix-i), Math.max(0,i-prefix));
    return bytes;
}, {model});
assert.equal(long.text, "10 END");
assert.equal(long.meta.segments[0].firstFrame, prefix + (await run(old)).meta.segments[0].firstFrame);

for (const totalFrames of [63,64,65,127,128,129]) {
    let cursor = 0;
    const sizes = [];
    await decodeCasio(engine, {...format(old), totalFrames}, (i,n) => {
        assert.equal(i,cursor);
        cursor += n;
        sizes.push(n);
        return Buffer.alloc(n,128);
    }, {model,maxFrames:64});
    assert.equal(cursor,totalFrames);
    assert.ok(Math.max(...sizes) <= 64 && Math.max(...sizes)-Math.min(...sizes) <= 1);
}
console.log("C2 generated tests passed");

// Optional local FOX fixtures. Read only chunk headers and the current PCM slice.
for (const file of process.argv.slice(2)) {
    const fd = openSync(file);
    try {
        const read = (at, n) => {
            const buf = Buffer.alloc(n);
            assert.equal(readSync(fd, buf, 0, n, at), n);
            return buf;
        };
        const riff = read(0,12);
        assert.equal(riff.toString("ascii",8), "WAVE");
        let offset = 12;
        let size;
        for (;;) {
            const header = read(offset, 8);
            const id = header.toString("ascii",0,4);
            size = header.readUInt32LE(4);
            offset += 8;
            if (id === "data") break;
            if (id === "fmt ") {
                const fmt = read(offset,16);
                assert.equal(fmt.readUInt16LE(0), 1);
                assert.equal(fmt.readUInt16LE(2), 1);
                assert.equal(fmt.readUInt32LE(4), 48000);
                assert.equal(fmt.readUInt16LE(14), 16);
            }
            offset += size + (size & 1);
        }
        const spec = {sampleRate:48000, bits:16, channels:1, totalFrames:size/2, encoding:"pcm", blockAlign:2};
        const all = file.endsWith("savea.wav");
        for (const id of ["PB-100","PB-110"]) {
            const begin = performance.now();
            const result = await decodeCasio(engine,spec,(i,n) => read(offset+2*i,2*n),
                {model:id, maxFrames:id === "PB-100" ? 65536 : 7919});
            console.log(id, result.format, result.meta.byteCount, result.meta.segments.length,
                Math.round(performance.now()-begin), result.diagnostics.slice(0,2));
            assert.equal(result.format, all ? "SAVE A" : "SAVE");
            // JVM PbWav.analyze on the C1 reference recordings (end exclusive).
            const reference = all ? "405231,426800,11 708424,2257768,787" :
                "399996,421565,11 705157,801540,49 1085132,1175608,46 1461169,1591021,66 " +
                "1874614,1959184,43 2242776,2358846,59 2644408,2742759,50 3026351,3122734,49 " +
                "3406326,3467271,31 3750863,3835433,43 4119026,4246909,65 4530501,4648540,60 " +
                "4932133,5046234,58 5329827,5438022,55 5721614,5768777,24 6052369,6156627,53 " +
                "6440220,6550384,56";
            assert.equal(result.meta.segments.map(s => [s.firstFrame,s.endFrame,s.byteCount].join(",")).join(" "), reference);
            assert.equal(result.meta.name, "");
            assert.equal(result.diagnostics.length, 0);
            assert.equal(createHash("sha256").update(result.text).digest("hex"), all
                ? "f46afef79f00dd296a2c40680a771e8c24631bc0638394dd511da19e17f91be6"
                : "03de60852d21159bf89e69691e1e057f57507e2c2732f4c4cf0453557cd124c0");
        }
    } finally {
        closeSync(fd);
    }
}
