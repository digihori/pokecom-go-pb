importScripts("engine/kotlin-kotlin-stdlib.js", "engine/pokecom-go-pb-pb-core.js",
    "engine/pokecom-go-pb-pb-session.js", "engine/pokecom-go-pb-web-converter.js");

self.onmessage = ({data}) => {
    try {
        const {source, name, all, bank, v2, expanded} = data;
        const result = self["org.digihori.pb:web-converter"].convert(source, name, all, bank, v2, expanded);
        self.postMessage(result, result.wav ? [result.wav.buffer] : []);
    } catch (e) {
        self.postMessage({error: e.message || "変換できませんでした。入力内容を確認してください。"});
    }
};
