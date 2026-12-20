const prefix = "pokecom-go-converter-";
const version = prefix + "__VERSION__";
const assets = [__ASSETS__].map(path => new URL(path, self.registration.scope).href);

self.addEventListener("install", event => {
    // A failed download must never replace the last working offline version.
    event.waitUntil(caches.open(version).then(cache =>
        cache.addAll(assets.map(url => new Request(url, {cache: "reload"})))));
});
self.addEventListener("activate", event => {
    event.waitUntil((async () => {
        for (const key of await caches.keys()) {
            if (key.startsWith(prefix) && key !== version) await caches.delete(key);
        }
        await self.clients.claim();
    })());
});
self.addEventListener("message", event => {
    if (event.data === "apply-update") event.waitUntil(self.skipWaiting());
});
self.addEventListener("fetch", event => {
    const url = new URL(event.request.url);
    if (event.request.method !== "GET" || url.origin !== location.origin) return;
    url.search = "";
    if (url.href === self.registration.scope + "index.html") url.href = self.registration.scope;
    if (!assets.includes(url.href)) return;
    event.respondWith(caches.open(version).then(async cache =>
        (await cache.match(url.href)) || fetch(event.request)));
});
