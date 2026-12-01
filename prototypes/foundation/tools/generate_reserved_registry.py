"""Generate reserved-word boundary metadata from the reviewed published table."""
from pathlib import Path
import json,sys
root=Path(__file__).resolve().parents[1]
data=json.loads((root.parents[1]/'docs/references/pb-reserved-codes.json').read_text())['keywords']
assert len(data)==46
assert len({r['spelling'] for r in data})==46
assert len({r['pbWireCodeHex'] for r in data})==46
out='package pb.evaluation\n\n// Generated from docs/references/pb-reserved-codes.json by tools/generate_reserved_registry.py.\nobject ProbeReservedRegistry { val wireBySpelling = mapOf(\n'+',\n'.join('    '+json.dumps(r['spelling'])+' to 0x'+r['pbWireCodeHex'] for r in data)+'\n) }\n'
p=root/'src/commonMain/kotlin/pb/evaluation/ProbeReservedRegistry.kt'
if '--check' in sys.argv:assert p.read_text()==out,'Generated registry is stale'
else:p.write_text(out)
print('46 published reserved codes checked')
