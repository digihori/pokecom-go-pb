// Run the actual browser bundle, including the worker's UMD loading order.
const assert = require("node:assert/strict");
const {createHash} = require("node:crypto");
const {readFileSync} = require("node:fs");
const {join} = require("node:path");
const vm = require("node:vm");
let result;
const context = vm.createContext({
    importScripts: (...files) => files.forEach(load),
    postMessage: message => { result = message; }
});
context.self = context;
function load(file) {
    vm.runInContext(readFileSync(join(__dirname, "build/local", file), "utf8"), context, {filename: file});
}
load("worker.js");
function run(source, options = {}) {
    result = null;
    context.onmessage({data: {source, name: "TEST", bank: 0, all: false, expanded: false, v2: false, ...options}});
    return result;
}
const source = "[P0]\n10 X=1\n[P1]\n10 END";
const all = run(source, {all: true});
assert.equal(all.steps, 10);
assert.equal(all.lines, 2);
// Reference SAVE A successfully loaded on the FA-3.
assert.equal(createHash("sha256").update(all.wav).digest("hex"),
    "bd3d85338c9b9470a4f1277b6a45f723df9e8e4b4c1748c3bf5ed822298746a5");
assert.deepEqual(run(source, {bank: 1}).wav, run("10 END").wav);
assert.deepEqual(run("[P7]\n10 END").wav, run("10 END").wav);
assert.equal(run("10 A(1)=2\n20 END", {v2: true}).error, "");
assert.match(run("10 X=").error, /P0 10/);
assert.match(run("10 END\n10 END").error, /重複/);
assert.match(run("10 END", {name: "A/B"}).error, /テープ名/);
const large = Array.from({length: 140}, (_, i) => (i + 1) + " END").join("\n");
assert.match(run(large).error, /超過/);
assert.equal(run(large, {expanded: true}).steps, 560);
console.log("Web converter tests passed");
