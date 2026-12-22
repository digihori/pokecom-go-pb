import {readFileSync, writeFileSync, mkdirSync, mkdtempSync, utimesSync, chmodSync, renameSync} from "node:fs";
import {execFileSync} from "node:child_process";
import {createHash} from "node:crypto";
import {fileURLToPath} from "node:url";
import {resolve} from "node:path";
process.chdir(fileURLToPath(new URL("../",import.meta.url)));
const hash = data => createHash("sha256").update(data).digest("hex");
const git = (...args) => execFileSync("git",args,{encoding:"utf8"}).trim();
const sourceCommit = git("rev-parse","HEAD");
const dirty = !!git("status","--porcelain","--","../pb-core","../pb-session",".",
    "../build.gradle.kts","../settings.gradle.kts","../gradle","../gradle.properties","../gradlew");
const version = {api:"0.1",vendor:"casio",version:"0.1.0-c3",sourceCommit,dirty};
const capabilities = {
    models:["PB-100","PB-110"].map(id => ({id,formats:["SAVE","SAVE A"],kind:"basic",directions:["encode","decode"]})),
    pcm:{channels:[1,2],minHz:8000,maxHz:192000,integerBits:[8,16,24,32],floatBits:[32],byteOrder:"LE"},
    output:{sampleRate:22050,bits:8,channels:1},
    metadata:["name","segments","byteCount","channel","pcm"],
    operations:["getVersion","capabilities","validate","encode","analyze","decode","cancel"]
};
mkdirSync("build/c3",{recursive:true});
const temp = mkdtempSync("build/c3/stage-");
const dest = temp + "/engine/casio";
mkdirSync(dest,{recursive:true});
const files = [];
function add(path,data) {
    writeFileSync(dest+"/"+path,data);
    files.push({path,sha256:hash(data)});
}
for (const name of ["kotlin-kotlin-stdlib","pokecom-go-pb-pb-core","pokecom-go-pb-pb-session","pokecom-go-pb-web-converter"]) {
    const js = readFileSync("build/stream/"+name+".js","utf8");
    add(name+".mjs", js.replace(/^\/\/# sourceMappingURL=.*$/gm,""));
}
add("stream.mjs", readFileSync("build/stream/stream.mjs"));
add("version.mjs","export const version = "+JSON.stringify(version)+";\nexport const capabilities = "+JSON.stringify(capabilities)+";\n");
for (const path of ["adapter.mjs","worker.mjs"]) add(path,readFileSync("src/c3Main/"+path));
const manifest = {...version,changes:dirty ? "Uncommitted CASIO streaming receiver, module Worker and C3 verification tools. Local integration only." : "",
    entry:"worker.mjs",type:"module",files,capabilities};
const json = JSON.stringify(manifest,null,2)+"\n";
writeFileSync(dest+"/manifest.json",json);
const zip = resolve("build/c3/casio-c3-"+hash(json).slice(0,12)+".zip");
// Stable timestamps, permissions and order. Never update an existing archive in place.
const timestamp = Number(git("show","-s","--format=%ct",sourceCommit));
const paths = [...files.map(f=>f.path),"manifest.json"].map(f=>"engine/casio/"+f);
for (const path of paths) {
    chmodSync(temp+"/"+path,0o644);
    utimesSync(temp+"/"+path,timestamp,timestamp);
}
execFileSync("zip",["-q","-X","bundle.zip",...paths],{cwd:temp,env:{...process.env,TZ:"UTC"}});
renameSync(temp+"/bundle.zip",zip);
console.log(dest,hash(json),zip,hash(readFileSync(zip)));
writeFileSync("build/c3/current.json",JSON.stringify({dest,zip,manifestSha256:hash(json),zipSha256:hash(readFileSync(zip))})+"\n");
