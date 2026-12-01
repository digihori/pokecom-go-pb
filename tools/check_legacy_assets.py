"""Check the imported fixed glyphs and symbol references without loading prototype code at runtime."""
from pathlib import Path
import hashlib,json,re
root=Path(__file__).resolve().parents[1]
def patterns(path):
    return {int(code,16):int(bits,16) for code,bits in re.findall(r'(0x[0-9a-fA-F]+) to (0x[0-9a-fA-F]+)L',path.read_text())}
product=patterns(root/'pb-core/src/commonMain/kotlin/org/digihori/pb/core/LegacyGlyphs.kt')
reference=patterns(root/'prototypes/foundation/src/commonMain/kotlin/pb/evaluation/ProbeGlyphs.kt')
assert product==reference and len(product)==115,'Fixed glyph import changed'
defs=json.loads((root/'docs/references/symbol-definitions-draft.json').read_text())['symbols']
source=(root/'pb-core/src/commonMain/kotlin/org/digihori/pb/core/PbSymbol.kt').read_text()
entries={json.loads(escape):int(code,16) for escape,code in re.findall(r'\w+\(("(?:\\.|[^"\\])*"),\s*0x([0-9a-fA-F]+)\)',source)}
assert len(entries)==25
for item in defs:
    glyph=int(item['legacyGlyphIdHex'],16)
    assert entries[item['escape']]==glyph and glyph in product
print('115 packed patterns unchanged; 25 symbol references match the reviewed draft')
