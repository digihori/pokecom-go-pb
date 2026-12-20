"use strict";

// Keep local programs separate from the replaceable service worker cache.
const database = new Promise((resolve, reject) => {
    const request = indexedDB.open("pokecom-converter", 1);
    request.onupgradeneeded = () => request.result.createObjectStore("programs");
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
});
async function storage(write, operation) {
    const db = await database;
    return new Promise((resolve, reject) => {
        const tx = db.transaction("programs", write ? "readwrite" : "readonly");
        const request = operation(tx.objectStore("programs"));
        tx.oncomplete = () => resolve(request.result);
        tx.onabort = () => reject(tx.error);
    });
}
function snapshot() {
    return {source: $("source").value, name: $("name").value, filename: $("filename").textContent,
        model: $("model").value, memory: $("memory").value, all: $("all").checked, bank, date: Date.now()};
}
function restore(item, fromDraft = false) {
    $("filename").textContent = item.filename;
    $("source").value = item.source;
    $("source").scrollTop = $("source").scrollLeft = 0;
    for (const key of ["name", "model", "memory"]) $(key).value = item[key];
    $(item.all ? "all" : "single").checked = true;
    bank = item.bank;
    update(fromDraft);
}
function storageError() {
    $("saved").textContent = "端末保存ができません。.bas で保存してください。";
}
function saveDraft() {
    const item = snapshot();
    if (item.source.length > limit) return Promise.reject(new Error("入力上限超過"));
    return storage(true, store => store.put(item, "draft"));
}
const initialRevision = revision;
storage(false, store => store.get("draft")).then(draft => {
    if (draft && revision === initialRevision) {
        restore(draft, true);
        $("saved").textContent = "下書きを復元";
    }
}).catch(storageError);
window.addEventListener("draftchange", () => {
    const current = revision;
    saveDraft().then(() => {
        if (revision === current) $("saved").textContent = "下書き保存済み";
    }).catch(storageError);
});
$("saveLocal").onclick = async () => {
    const item = snapshot();
    if (!item.source.trim() || item.source.length > limit) {
        $("saved").textContent = "保存するソースを確認してください。";
        return;
    }
    try {
        // Store a new revision even if another program uses the same tape name.
        await storage(true, store => store.add({...item, saved:true}, item.date));
        $("saved").textContent = "一覧に保存しました";
    } catch { storageError(); }
};
async function listPrograms() {
    try {
        const items = (await storage(false, store => store.getAll())).filter(item => item.saved);
        const entries = $("entries");
        entries.replaceChildren();
        for (const item of items.reverse()) {
            const row = document.createElement("div");
            row.className = "row";
            const open = document.createElement("button");
            open.textContent = (item.name || item.filename) + " · " + item.model + " · " +
                new Date(item.date).toLocaleString("ja-JP");
            open.onclick = () => {
                if ($("source").value !== item.source && !confirm("現在の下書きを置き換えますか？")) return;
                restore(item);
                $("library").close();
            };
            const remove = document.createElement("button");
            remove.textContent = "削除";
            remove.onclick = async () => {
                if (!confirm(open.textContent + " を削除しますか？")) return;
                try {
                    await storage(true, store => store.delete(item.date));
                    await listPrograms();
                } catch { storageError(); }
            };
            row.append(open, remove);
            entries.append(row);
        }
        if (!entries.childElementCount) entries.textContent = "保存したプログラムはありません。";
        if (!$("library").open) $("library").showModal();
    } catch { storageError(); }
}
$("browse").onclick = listPrograms;
$("export").onclick = () => {
    const link = document.createElement("a");
    link.href = URL.createObjectURL(new Blob([$("source").value], {type:"text/plain;charset=utf-8"}));
    link.download = ($("name").value || "PROGRAM") + ".bas";
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(link.href), 60000);
};

window.addEventListener("beforeinstallprompt", event => {
    event.preventDefault();
    $("install").hidden = false;
    $("install").onclick = async () => {
        $("install").hidden = true;
        await event.prompt();
    };
});
async function enableOffline() {
    const status = $("offline");
    if (!window.isSecureContext || !("serviceWorker" in navigator)) {
        status.textContent = "オンライン版 · オフライン利用にはHTTPSが必要です";
        return;
    }
    status.textContent = "オフライン準備中…";
    let applying = false;
    navigator.serviceWorker.addEventListener("controllerchange", () => {
        if (applying) location.reload();
    });
    const registration = await navigator.serviceWorker.register("./sw.js", {updateViaCache:"none"});
    function offerUpdate() {
        $("updateNotice").hidden = false;
        $("apply").onclick = async () => {
            try {
                await saveDraft();
                audio.pause();
                if (!registration.waiting) return location.reload();
                applying = true;
                registration.waiting.postMessage("apply-update");
            } catch { storageError(); }
        };
    }
    function watch(worker) {
        worker.addEventListener("statechange", () => {
            if (worker.state === "installed" && navigator.serviceWorker.controller) offerUpdate();
            if (worker.state === "redundant" && !registration.active) status.textContent = "オフライン準備に失敗しました";
        });
    }
    if (registration.waiting) offerUpdate();
    if (registration.installing) watch(registration.installing);
    registration.onupdatefound = () => watch(registration.installing);
    window.addEventListener("online", () => registration.update().catch(() => {}));
    await navigator.serviceWorker.ready;
    status.textContent = "✓ オフライン利用可";
}
enableOffline().catch(() => { $("offline").textContent = "オフライン準備に失敗しました"; });
