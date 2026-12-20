// Run against an isolated local copy with Playwright and Chrome.
const {chromium} = require("playwright");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const http = require("node:http");
const root = path.join(__dirname, "build/local");
const types = {js:"text/javascript", html:"text/html", css:"text/css", png:"image/png", webmanifest:"application/manifest+json",svg:"image/svg+xml"};
let version = 1;
const server = http.createServer((req, res) => {
    const file = path.resolve(root, "." + (req.url === "/" ? "/index.html" : req.url));
    if (!file.startsWith(root + path.sep) || !fs.existsSync(file) || !fs.statSync(file).isFile()) {
        res.writeHead(404).end();
        return;
    }
    res.setHeader("Content-Type", types[file.split(".").pop()] || "text/plain");
    const bytes = fs.readFileSync(file);
    res.end(req.url === "/sw.js" ? bytes.toString().replace("pokecom-go-converter-", "pokecom-go-converter-v"+version+"-") : bytes);
});
async function run() {
    const browser = await chromium.launch({channel:"chrome",args:["--mute-audio"]});
    try {
        const context = await browser.newContext({viewport:{width:390,height:844}});
        const url = "http://127.0.0.1:" + server.address().port;
        let page = await context.newPage();
        const open = async () => {
            page.setDefaultTimeout(6500);
            page.on("pageerror", console.error);
            page.on("console", m => {if(m.type()==="error")console.error(m.text())});
            await page.goto(url);
            await page.getByText("✓ オフライン利用可").waitFor();
            await page.getByText("✓ チェック完了").waitFor();
            assert(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
        };
        await open();
        await page.locator("#source").fill("10 END");
        await page.locator("#saveLocal").click();
        await page.getByText("一覧に保存しました").waitFor();
        await page.locator("#source").fill("10 X=1");
        await page.getByText("下書き保存済み").waitFor();
        await page.close();
        await context.setOffline(true);
        page = await context.newPage();
        await open();
        assert.equal(await page.locator("#source").inputValue(),"10 X=1");
        await page.locator("#browse").click();
        page.once("dialog", d=>d.accept());
        await page.locator("#entries button").first().click();
        assert.equal(await page.locator("#source").inputValue(),"10 END");
        await page.getByText("✓ チェック完了").waitFor();
        for (const id of ["export","download"]) {
            const [file] = await Promise.all([page.waitForEvent("download"),page.locator("#"+id).click()]);
            const bytes = fs.readFileSync(await file.path());
            assert.equal(id==="export"?bytes.toString():bytes.toString("ascii",0,4),id==="export"?"10 END":"RIFF");
        }
        await page.locator("#play").click();
        await page.getByLabel("一時停止").click();
        console.log("Offline restart, restore, library, BAS/WAV downloads and playback OK");
        version++;
        await context.setOffline(false);
        await page.evaluate(async()=> (await navigator.serviceWorker.ready).update());
        await page.locator("#apply").waitFor();
        await Promise.all([page.waitForEvent("load"),page.locator("#apply").click()]);
        await page.getByText("下書きを復元").waitFor();
        assert.equal(await page.locator("#source").inputValue(),"10 END");
        console.log("Update and recovery OK");
    } finally { await browser.close(); }
}
server.listen(0,"127.0.0.1",()=>run().catch(e=>{console.error(e);process.exitCode=1}).finally(()=>server.close()));
