// Isolated loopback-only harness for the packaged module Worker. No WAV is served.
const {chromium} = require("playwright");
const assert = require("node:assert/strict");
const {readFileSync} = require("node:fs");
const {createServer} = require("node:http");
const {execFileSync} = require("node:child_process");
const {resolve} = require("node:path");
const {createHash} = require("node:crypto");
const hash = b => createHash("sha256").update(b).digest("hex");
const inputs = process.argv.slice(2).map(p => resolve(p));
process.chdir(resolve(__dirname,".."));
const info = JSON.parse(readFileSync("build/c3/current.json"));
const manifest = JSON.parse(readFileSync(info.dest+"/manifest.json"));
const files = new Map();
for (const {path,sha256} of manifest.files) {
    const bytes = readFileSync(info.dest+"/"+path);
    assert.equal(hash(bytes),sha256);
    files.set("/engine/casio/"+path,bytes);
}
const server = createServer((req,res) => {
    if (req.url === "/") return res.writeHead(200,{"Content-Type":"text/html"}).end('<input type="file">');
    if (!files.has(req.url)) return res.writeHead(404).end();
    res.writeHead(200,{"Content-Type":"text/javascript"}).end(files.get(req.url));
});
async function run() {
    const browser = await chromium.launch({channel:"chrome"});
    try {
        const page = await browser.newPage();
        page.on("pageerror",err => console.error(err.message));
        await page.goto("http://127.0.0.1:"+server.address().port);
        const version = await page.evaluate(async entry => {
            const w = new Worker("/engine/casio/"+entry,{type:"module"});
            let seq = 0;
            window.job = (op,extra={},cancel=false) => new Promise((resolve,reject) => {
                const msg = {api:"0.1",vendor:"casio",jobId:String(++seq),op,model:"PB-100",...extra};
                const timeout = setTimeout(()=>reject(Error("Worker timeout")),300000);
                w.onerror = e => reject(Error(e.message));
                w.onmessage = ({data}) => {
                    if (data.jobId !== msg.jobId) return reject(Error("stale job"));
                    if (data.event === "progress") {
                        if (cancel) {
                            w.postMessage({api:"0.1",vendor:"casio",jobId:msg.jobId,op:"cancel"});
                            cancel=false;
                        }
                        return;
                    }
                    clearTimeout(timeout);
                    resolve(data);
                };
                w.postMessage(msg);
            });
            return job("getVersion");
        },manifest.entry);
        assert.equal(version.sourceCommit,manifest.sourceCommit);
        assert.equal(version.version,manifest.version);
        console.log(browser.version(),version.version);
        const session = await browser.newBrowserCDPSession();
        const processes = async () => (await session.send("SystemInfo.getProcessInfo")).processInfo
            .filter(p=>p.type==="renderer").map(p=>p.id);
        const ids = await processes();
        const rss = () => execFileSync("ps",["-o","rss=","-p",ids.join(",")],{encoding:"utf8"})
            .trim().split(/\s+/).reduce((sum,x)=>sum+Number(x)/1024,0);
        for (const file of inputs) {
            await page.setInputFiles("input",file);
            const initial = rss();
            let peak=initial, observations=0;
            const samples = [];
            const timer = setInterval(()=>{
                const x = rss();
                peak=Math.max(x,peak);
                if (observations++%20===0) samples.push(Math.round(x));
            },100);
            let result;
            try {
                result = await page.evaluate(async () => {
                    const file=document.querySelector("input").files[0];
                    const t=performance.now();
                    const r=await job("decode",{file});
                    return {...r,ms:performance.now()-t};
                });
            } finally { clearInterval(timer); }
            const {text,meta,ms} = result;
            assert.equal(result.event,"result",JSON.stringify(result.diagnostics));
            assert.equal(hash(text),"03de60852d21159bf89e69691e1e057f57507e2c2732f4c4cf0453557cd124c0");
            assert.equal(meta.segments.length,17);
            assert.equal(meta.segments[0].firstFrame,meta.pcm.totalFrames-6698912+399996);
            assert.equal(meta.segments.at(-1).endFrame,meta.pcm.totalFrames-6698912+6550384);
            assert.equal(meta.byteCount,818);
            const final = rss();
            console.log(JSON.stringify({frames:meta.pcm.totalFrames,ms,initial,peak:Math.max(final,peak),
                final,observations,samples,ids,after:await processes()}));
        }
        const smoke = await page.evaluate(async () => {
            const events = [];
            const file = document.querySelector("input").files[0];
            if (file) events.push((await job("decode",{file},true)).event);
            events.push((await job("decode",{api:"0.2"})).diagnostics[0].code);
            events.push((await job("capabilities")).capabilities.models.length);
            for (const model of ["PB-100","PB-110"]) for (const format of ["SAVE","SAVE A"]) {
                const text = format==="SAVE" ? "10 END" : "[P0]\n10 X=1\n[P1]\n10 END";
                const opts={model,format,text,name:"TEST"};
                const valid=await job("validate",opts);
                const wav=await job("encode",opts);
                const params={model,file:new File([wav.bytes],"test.wav")};
                const a=await job("analyze",params);
                const d=await job("decode",params);
                const second=await job("encode",{...opts,text:d.text});
                const d2=await job("decode",{model,file:new File([second.bytes],"again.wav")});
                events.push(valid.event==="result" && !valid.bytes && wav.bytes instanceof ArrayBuffer &&
                    !a.text && a.candidates[0]===format && d.text===d2.text && d.text.startsWith(text) &&
                    d.meta.name==="TEST" && JSON.stringify(d.meta)===JSON.stringify(d2.meta));
            }
            return events;
        });
        assert.deepEqual(smoke,[...(inputs.length?["cancelled"]:[]),"API_MISMATCH",2,true,true,true,true]);
        console.log("Worker smoke passed");
    } finally { await browser.close(); }
}
server.listen(0,"127.0.0.1",()=>run().catch(e=>{console.error(e);process.exitCode=1;}).finally(()=>server.close()));
