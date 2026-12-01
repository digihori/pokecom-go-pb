"""Generate/check normal KEY metadata, separate from wire codes and editable keyboard faces."""
from pathlib import Path
import json,hashlib,re,sys
r=Path(__file__).resolve().parents[1];data=json.loads((r/'docs/references/pb-key-normal-profile.json').read_text())
p=r/'prototypes/foundation/src/commonMain/kotlin/pb/evaluation/ProbeKeyboardRegistry.kt';assert hashlib.sha256(p.read_bytes()).hexdigest()==data['prototypeSha256']
reference=[]
for name,codes,labels,rank in re.findall(r'PbKeyDefinition\("(\w+)", listOf\(([^)]*)\), listOf\((.*?)\), (\d+)\)',p.read_text()):reference.append({'id':name,'legacyNormalCode':int(codes.split(',')[0]),'normalLabel':json.loads('['+labels+']')[0],'priority':int(rank)})
assert data['keys']==reference and len(reference)==53
symbols={json.loads(escape):name for name,escape in re.findall(r'(\w+)\(("(?:\\.|[^"\\])*"),',(r/'pb-core/src/commonMain/kotlin/org/digihori/pb/core/PbSymbol.kt').read_text())}
rows=[]
for item in reference:
 label=item['normalLabel'];cell=f'PbCharacter.Text({ord(label)}.toChar())' if label is not None and len(label)==1 else ('PbCharacter.Special(PbSymbol.'+symbols[label]+')' if label in symbols else 'null')
 rows.append(f'        PbKeyDefinition(PbKeyId("{item["id"]}"), {item["legacyNormalCode"]}, {cell}, {item["priority"]})')
out='''package org.digihori.pb.core

// Generated normal KEY policy from the pinned legacy profile; these are not PB cassette codes.
object PbKeyDefinitions {
    const val PROFILE = "pokecom2-normal-key-v1"
    val all: List<PbKeyDefinition> = listOf(
'''+',\n'.join(rows)+'''
    )
    private val byId = all.associateBy { it.id }
    fun find(id: PbKeyId): PbKeyDefinition? = byId[id]
}
'''
target=r/'pb-core/src/commonMain/kotlin/org/digihori/pb/core/PbKeyDefinitions.kt'
if '--check' in sys.argv:assert target.read_text()==out,'Generated key definitions are stale'
else:target.write_text(out)
print('53 normal KEY definitions match the pinned legacy profile')
