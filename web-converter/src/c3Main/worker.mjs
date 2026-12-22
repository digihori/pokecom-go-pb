import {execute} from "./adapter.mjs";
import {version} from "./version.mjs";

let current;
self.onmessage = async ({data}) => {
    const {jobId,op} = data ?? {};
    const send = result => self.postMessage({
        api:version.api, vendor:version.vendor, jobId, ...result
    },result.bytes ? [result.bytes] : []);
    if (op === "cancel") {
        if (current && jobId === current.jobId && data.api === version.api && data.vendor === version.vendor)
            current.controller.abort();
        return;
    }
    if (current) {
        if (current.jobId !== jobId)
            send({event:"error",diagnostics:[{code:"BUSY",severity:"error",params:{}}]});
        return;
    }
    const controller = new AbortController();
    current = {jobId,controller};
    try {
        let last = -Infinity;
        const result = await execute(data,controller.signal,p => {
            if (performance.now()-last >= 100 || p.processedFrames === p.totalFrames) {
                send({event:"progress",...p});
                last = performance.now();
            }
        });
        send(controller.signal.aborted ? {event:"cancelled"} : result);
    } catch {
        send({event:"error",diagnostics:[{code:"INTERNAL_ERROR",severity:"error",params:{}}]});
    } finally {
        current = undefined;
    }
};
