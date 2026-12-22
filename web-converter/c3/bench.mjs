import {openAsBlob,readFileSync} from "node:fs";
import {createHash} from "node:crypto";
import assert from "node:assert/strict";
import {fileURLToPath} from "node:url";
import {resolve} from "node:path";
const file = await openAsBlob(resolve(process.argv[2]));
process.chdir(fileURLToPath(new URL("../",import.meta.url)));
const {dest} = JSON.parse(readFileSync("build/c3/current.json"));
const {execute} = await import(resolve(dest,"adapter.mjs"));
const rss = () => +(process.memoryUsage.rss()/1048576).toFixed(2);
const initial = rss(), samples = [];
const start = performance.now();
let next = 0, pass = 0;
const result = await execute({api:"0.1",vendor:"casio",op:"decode",model:"PB-100",channel:"auto",file},
    new AbortController().signal, p => {
        if (pass !== p.pass) {pass=p.pass; next=1;}
        if (p.processedFrames*10 >= p.totalFrames*next) {
            samples.push(rss());
            next++;
        }
    });
const elapsed = performance.now()-start;
assert.equal(result.event,"result",JSON.stringify(result.diagnostics));
const {pcm,segments,byteCount} = result.meta;
const offset = pcm.totalFrames-6698912;
assert.equal(segments.length,17);
assert.equal(segments[0].firstFrame,offset+399996);
assert.equal(segments.at(-1).endFrame,offset+6550384);
assert.equal(byteCount,818);
assert.equal(createHash("sha256").update(result.text).digest("hex"),"03de60852d21159bf89e69691e1e057f57507e2c2732f4c4cf0453557cd124c0");
console.log(JSON.stringify({node:process.version,frames:pcm.totalFrames,pass,ms:Math.round(elapsed),
    initialMiB:initial,maxRssMiB:process.resourceUsage().maxRSS/1024,finalMiB:rss(),samples}));
