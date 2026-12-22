const fs = require("node:fs");
const assert = require("node:assert/strict");
const vm = require("node:vm");
const hash = data => require("node:crypto").createHash("sha256").update(data).digest("hex");
const load = file => vm.runInContext(fs.readFileSync("web-converter/build/local/" + file, "utf8"), context);
const context = vm.createContext({importScripts: (...files) => files.forEach(load)});
context.self = context;
load("worker.js");
const engine = context["org.digihori.pb:web-converter"];
const cases = {
    save: ["10 END", false],
    all: ["[P0]\n10 X=1\n[P1]\n10 END", true],
    sparse: ["[P2]\n10 END\n[P9]\n10 X=1", true],
};
cases.v2 = ["10 BEEP 1", false];
const wavHashes = {
    save: "2f9670ba00a2bf1a67d11898ead8175ab81d39a056851a9d1a59a27697a52603",
    all: "bd3d85338c9b9470a4f1277b6a45f723df9e8e4b4c1748c3bf5ed822298746a5",
    sparse: "c7ca495cc095b5d4eed0aefed095251c8126a7af8ff57e934206676f69103140",
    v2: "1e07a8dc41fbcf4724a71156097c24d38b5107d1b621c52157392ac509c8ff5e",
};
if (process.argv[2] === "generate") {
    for (const model of [100, 110]) {
        for (const [id, [source, all]] of Object.entries(cases)) {
            if (model === 100 && id === "v2") continue;
            const out = engine.convert(source, "TEST", all, 0, model === 110, false);
            assert.equal(out.error, "");
            assert.equal(hash(out.wav), wavHashes[id]);
            fs.writeFileSync(`samples/${model}-${id}.wav`, out.wav);
        }
        for (const file of process.argv.slice(3)) {
            fs.copyFileSync(file, `samples/${model}-real-${require("node:path").basename(file)}`);
        }
    }
    process.exit(0);
}
for (const file of fs.readdirSync("samples").filter(f => f.endsWith(".wav")).sort()) {
    const path = "samples/" + file;
    const bytes = fs.readFileSync(path);
    const v2 = file.startsWith("110");
    const start = performance.now();
    const result = engine.c1(new Int8Array(bytes.buffer, bytes.byteOffset, bytes.length), v2);
    const ms = Math.round(performance.now() - start);
    const reference = fs.readFileSync(path + ".jvm", "utf8");
    assert.ok(result === reference, file + " JVM/JS mismatch");
    const [meta, source] = result.split("===BASIC===\n");
    const [format, name] = meta.split("|");
    const all = format === "SAVE A";
    console.log(file, ms, meta.split("\n").filter((_, i) => !i || i % 2).join(" "), source.match(/^\[P\d\]\n(?=\d)/gm), hash(bytes), hash(source));
    const expected = cases[file.slice(4, -4)];
    if (expected) {
        assert.equal(name, "TEST");
        assert.equal(all, expected[1]);
        assert.equal(source.replace(/^\[P\d\]\n(?!\d)/gm, "").trim(), expected[0]);
    }
    if (!expected) {
        assert.equal(all, file.endsWith("savea.wav"));
        assert.equal(engine.recode(source, all, v2), true);
    }
    const out = engine.convert(source, name || "TEST", all, 0, v2, true);
    if (!expected && out.error) {
        assert.match(out.error, /P0 340 .*Unsupported expression character/);
        assert.match(out.error, /FOR requires variable/);
        console.warn("Known Web validation failure", file, out.error);
        continue;
    }
    assert.equal(out.error, "");
    if (expected) assert.equal(hash(out.wav), hash(bytes));
    assert.equal(engine.c1(out.wav, v2).split("===BASIC===\n")[1], source);
}
console.log("C1 decode comparisons passed");
