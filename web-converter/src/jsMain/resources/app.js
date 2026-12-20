"use strict";
const $ = id => document.getElementById(id);
const sample = '10 PRINT "HELLO PB"\n20 FOR I=1 TO 5\n30 PRINT I\n40 NEXT I\n50 END';
const audio = new Audio();
const limit = 65536;
let worker, timer, url, revision = 0, bank = 0;

function showStatus(title, error = "", state = "idle") {
    $("check").className = state;
    $("status").textContent = title;
    $("error").textContent = error;
}
function fail(message) {
    showStatus("要確認", message, "bad");
}
function reset() {
    revision++;
    clearTimeout(timer);
    worker?.terminate();
    audio.pause();
    if (url) {
        audio.removeAttribute("src");
        audio.load();
        URL.revokeObjectURL(url);
        url = null;
    }
    $("download").removeAttribute("href");
    $("download").setAttribute("aria-disabled", "true");
    $("play").disabled = $("seek").disabled = true;
    $("seek").value = 0;
    $("time").textContent = "0:00";
    $("size").textContent = $("steps").textContent = "";
    $("meter").value = 0;
}
function clock(seconds) {
    return Math.floor(seconds / 60) + ":" + String(Math.floor(seconds % 60)).padStart(2, "0");
}
function ready(wav, name) {
    url = URL.createObjectURL(new Blob([wav], {type: "audio/wav"}));
    audio.src = url;
    $("download").href = url;
    $("download").download = name + ".wav";
    $("download").setAttribute("aria-disabled", "false");
    $("size").textContent = (wav.length / 1000).toFixed(0) + " KB";
    $("seek").max = (wav.length - 44) / 22050;
    $("time").textContent = clock(Number($("seek").max));
    $("play").disabled = $("seek").disabled = false;
    showStatus("✓ チェック完了", "", "ok");
}
function update(fromDraft = false) {
    reset();
    const token = revision;
    if (fromDraft !== true) window.dispatchEvent(new Event("draftchange"));
    const source = $("source").value;
    const all = $("all").checked;
    const name = $("name").value.toUpperCase();
    $("warning").hidden = !all;
    $("bank").disabled = all;
    $("tapeName").textContent = name;
    $("wavname").textContent = name + ".wav";
    const length = Math.min(source.length, limit);
    const rows = source.slice(0, length).split("\n").length;
    $("numbers").textContent = Array.from({length: Math.min(rows, 4096)}, (_, i) => i + 1).join("\n");
    $("numbers").scrollTop = $("source").scrollTop;
    $("count").textContent = "—";
    if (!source.trim()) return showStatus("ソースを入力してください");
    if (source.length > limit || rows > 4096) return fail("入力上限は65,536文字、4,096行です。");
    showStatus("チェック中…");
    timer = setTimeout(() => {
        const job = new Worker("worker.js");
        worker = job;
        function finish() {
            job.terminate();
            if (revision !== token) return false;
            clearTimeout(timer);
            return true;
        }
        timer = setTimeout(() => {
            if (finish()) fail("処理時間が上限を超えました。ソースを確認してください。");
        }, 8000);
        job.onerror = () => {
            if (finish()) fail("変換エンジンを読み込めません。ローカルサーバーから開いてください。");
        };
        job.onmessage = ({data}) => {
            if (!finish()) return;
            if (data.banks) {
                bank = data.bank;
                $("bank").replaceChildren(...(all ? [new Option("全バンク", "")] :
                    data.banks.map(id => new Option("P" + id, id, false, id === bank))));
                const max = Number($("memory").value);
                $("meter").max = max;
                $("meter").value = data.steps;
                $("steps").textContent = data.steps + " / " + max + " steps";
                $("count").textContent = (all ? "全バンク" : "P" + bank) + " · " + data.lines + " 行";
            }
            if (data.error) return fail(data.error);
            ready(data.wav, name);
        };
        job.postMessage({source, name, all, bank, v2: $("model").value === "PB-110",
            expanded: $("memory").value === "1568"});
    }, 220);
}
function loadSource(text, filename, name) {
    $("source").value = text;
    $("source").scrollTop = $("source").scrollLeft = 0;
    $("filename").textContent = filename;
    $("name").value = name;
    bank = 0;
    $("all").checked = /^\s*\[P[0-9]\]\s*$/m.test(text);
    $("single").checked = !$("all").checked;
    update();
}
async function readFile(file) {
    if (!file) return;
    reset();
    const token = revision;
    showStatus("読み込み中…");
    try {
        if (file.size > limit) throw Error("64 KiB以下のファイルを選択してください。");
        const bytes = await file.arrayBuffer();
        if (token !== revision) return;
        let text;
        try {
            text = new TextDecoder("utf-8", {fatal:true}).decode(bytes);
        } catch {
            text = new TextDecoder("shift_jis", {fatal:true}).decode(bytes);
        }
        if (text.includes("\0")) throw Error("テキストファイルを選択してください。");
        const stem = file.name.replace(/\.[^.]+$/, "").toUpperCase().replace(/[^A-Z0-9]/g,"").slice(0,8);
        loadSource(text, file.name, stem || "PROGRAM");
    } catch (e) {
        if (token === revision) fail("ファイルを開けません。 " + e.message);
    }
}
$("help").onclick = () => $("guide").showModal();
$("open").onclick = () => $("file").click();
$("file").onchange = e => {
    readFile(e.target.files[0]);
    e.target.value = "";
};
document.ondragover = e => { e.preventDefault(); document.body.classList.add("drag"); };
document.ondragleave = e => { if (!e.relatedTarget) document.body.classList.remove("drag"); };
document.ondrop = e => {
    e.preventDefault();
    document.body.classList.remove("drag");
    readFile(e.dataTransfer.files[0]);
};
$("source").onscroll = () => { $("numbers").scrollTop = $("source").scrollTop; };
$("source").oninput = update;
$("name").oninput = update;
$("name").onblur = () => { $("name").value = $("name").value.toUpperCase(); };
$("bank").onchange = () => { bank = Number($("bank").value); update(); };
for (const id of ["model","memory","single","all"]) $(id).onchange = update;
$("clear").onclick = () => { loadSource("", "UNTITLED.bas", "PROGRAM"); $("source").focus(); };
$("sample").onclick = () => loadSource(sample, "SAMPLE.bas", "SAMPLE");
$("play").onclick = async () => {
    if (!audio.paused) return audio.pause();
    const token = revision;
    try { await audio.play(); }
    catch { if (token === revision) fail("再生できません。WAVをダウンロードしてお試しください。"); }
};
audio.onplay = audio.onpause = () => {
    $("play").textContent = audio.paused ? "▶" : "Ⅱ";
    $("play").setAttribute("aria-label", audio.paused ? "再生" : "一時停止");
};
audio.ontimeupdate = () => {
    $("seek").value = audio.currentTime;
    $("time").textContent = clock(Math.max(0, Number($("seek").max) - audio.currentTime));
};
$("seek").oninput = () => { audio.currentTime = Number($("seek").value); };
loadSource(sample, "SAMPLE.bas", "SAMPLE");
