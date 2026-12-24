import {readFileSync} from "node:fs";
import {execFileSync} from "node:child_process";
import {createHash} from "node:crypto";
import assert from "node:assert/strict";
import {fileURLToPath} from "node:url";
import {resolve} from "node:path";
const recordings = process.argv.slice(2).map(p=>resolve(p));
process.chdir(fileURLToPath(new URL("../",import.meta.url)));
const info = JSON.parse(readFileSync("build/c3/current.json"));
const hash = b => createHash("sha256").update(b).digest("hex");
assert.equal(hash(readFileSync(info.zip)),info.zipSha256);
const fromZip = path => execFileSync("unzip",["-p",info.zip,"engine/casio/"+path]);
const json = fromZip("manifest.json");
assert.equal(hash(json),info.manifestSha256);
assert.deepEqual(json,readFileSync(info.dest+"/manifest.json"));
const manifest = JSON.parse(json);
assert.equal(manifest.api,"0.1");
assert.equal(manifest.vendor,"casio");
assert.equal(manifest.entry,"worker.mjs");
assert.equal(manifest.type,"module");
if (process.env.CASIO_SOURCE_SHA) {
    assert.equal(manifest.sourceCommit,process.env.CASIO_SOURCE_SHA);
    assert.equal(manifest.dirty,false);
}
assert.deepEqual(execFileSync("unzip",["-Z1",info.zip],{encoding:"utf8"}).trim().split("\n"),
    [...manifest.files.map(f=>f.path),"manifest.json"].map(p=>"engine/casio/"+p));
for (const {path,sha256} of manifest.files) {
    assert.equal(hash(fromZip(path)),sha256);
    assert.equal(hash(readFileSync(info.dest+"/"+path)),sha256);
}
const {execute} = await import(resolve(info.dest,"adapter.mjs"));
const run = (op,extra={}) => execute({api:"0.1",vendor:"casio",model:"PB-100",op,...extra});
const decode = (bytes,extra={}) => run("decode",{file:new Blob([bytes]),...extra});
const code = async bytes => (await decode(bytes)).diagnostics[0].code;
const id = await run("getVersion");
assert.equal(id.sourceCommit,manifest.sourceCommit);
assert.equal(id.dirty,manifest.dirty);
assert.equal(id.version,manifest.version);
assert.deepEqual((await run("capabilities")).capabilities,manifest.capabilities);
assert.equal((await run("validate",{format:"SAVE",text:"10 X=",name:"TEST"})).event,"error");
for (const model of ["PB-100","PB-110"]) {
    for (const format of ["SAVE","SAVE A"]) {
        // END costs four steps. Device capacity is informational for the common Web UI.
        for (const count of [136,137,392,393]) {
            const text=Array.from({length:count},(_,i)=>(i+1)+" END").join("\n");
            const opts={format,model,name:"TEST",text};
            const result=await run("encode",opts);
            assert.equal(result.event,"result");
            assert.equal(result.meta.steps,count*4);
            assert.ok(result.bytes.byteLength>44);
            assert.equal((await run("validate",opts)).event,"result");
        }
        const all = format==="SAVE A";
        const text = all ? "[P0]\n10 X=1\n[P1]\n10 END" : "10 END";
        const opts={format,model,name:"TEST",text};
        const wav=await run("encode",opts);
        assert.equal(hash(Buffer.from(wav.bytes)),all ?
            "bd3d85338c9b9470a4f1277b6a45f723df9e8e4b4c1748c3bf5ed822298746a5" :
            "2f9670ba00a2bf1a67d11898ead8175ab81d39a056851a9d1a59a27697a52603");
        const result=await decode(wav.bytes,{model});
        assert.equal(result.text,all ? text+"\n"+Array.from({length:8},(_,i)=>"[P"+(i+2)+"]\n").join("") : text);
        const next=await run("encode",{...opts,text:result.text});
        assert.deepEqual(next.bytes,wav.bytes);
        assert.deepEqual(await decode(next.bytes,{model}),result);
    }
}
const wave = Buffer.from((await run("encode",{format:"SAVE",name:"TEST",text:"10 END"})).bytes);
function insert(chunk) {
    const copy=Buffer.concat([wave.subarray(0,12),chunk,wave.subarray(12)]);
    copy.writeUInt32LE(copy.length-8,4);
    return copy;
}
assert.deepEqual(await decode(insert(Buffer.from("4a554e4b01000000aa00","hex"))),await decode(wave));
assert.equal(await code(insert(Buffer.from("6461746100000000","hex"))),"UNSUPPORTED_FORMAT");
assert.equal(await code(wave.subarray(0,-1)),"TRUNCATED_INPUT");
const bad=Buffer.from(wave);
bad.writeUInt32LE(0xffffffff,40);
assert.equal(await code(bad),"TRUNCATED_INPUT");
bad.writeUInt32LE(wave.length-44,40);
bad.writeUInt16LE(2,32);
assert.equal(await code(bad),"INVALID_LENGTH");
assert.equal((await decode(wave,{format:"SAVE A"})).diagnostics[0].code,"FORMAT_MISMATCH");
for (const path of recordings) {
    const bytes=readFileSync(path);
    const all=path.endsWith("savea.wav");
    for (const model of ["PB-100","PB-110"]) {
        const d=await decode(bytes,{model});
        assert.equal(d.format,all?"SAVE A":"SAVE");
        assert.equal(hash(d.text),all?"f46afef79f00dd296a2c40680a771e8c24631bc0638394dd511da19e17f91be6":
            "03de60852d21159bf89e69691e1e057f57507e2c2732f4c4cf0453557cd124c0");
    }
}
console.log("Verified ZIP, all hashes, both models, round trips, RIFF errors and",recordings.length,"recordings");
