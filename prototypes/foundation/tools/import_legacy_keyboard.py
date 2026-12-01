"""Import reviewed legacy key faces as metadata, never as application enum values.
Usage: python3 tools/import_legacy_keyboard.py /path/to/pokecom2 [--check]
"""
from pathlib import Path
import subprocess,re,ast,json,sys
root=Path(__file__).resolve().parents[1];old=Path(sys.argv[1]);commit='9deb46a3c37c6cc2ae860cfc42df4297a4cf3988'
def source(name):return subprocess.check_output(['git','-C',str(old),'show',f'{commit}:app/src/main/java/tk/horiuchi/pokecom2/{name}'],text=True)
s=source('Keyboard.java');common=source('Common.java');main=source('MainActivity.java')
table=common.split('String[] cmdTable = {',1)[1].split('};',1)[0]
labels=[re.sub(r'\\(.)',lambda m:'\0' if m[1]=='0' else m[1],x) for x in re.findall(r'"((?:\\.|[^"\\])*)"',table)]
assert len(labels)==256
priority=re.findall(r'R.id.button(\w+)',main.split('int[] mBtnResIds = {',1)[1].split('};',1)[0])
rows=[]
for match in re.finditer(r'new KeyTable\(R.id.button(\w+),\s*((?:[^\n])+?)\),',s):
 name=match[1]
 values=re.findall(r"'(?:\\.|[^'\\])*'|0x[0-9a-fA-F]+|\b\d+\b",match[2])
 assert len(values)==5,(name,values)
 codes=[ord(ast.literal_eval(v)) if v.startswith("'") else int(v,0) for v in values]
 faces=[None if c==0 else labels[c] for c in codes]
 rows.append((name,codes,faces,priority.index(name)))
assert len(rows)==53,len(rows)
kt='''package pb.evaluation

// Generated from pinned pokecom2 Keyboard.java/Common.java/MainActivity.java.
// Face labels are legacy behavior, not a verified physical-machine legend inventory.
object ProbeKeyboardRegistry {
    const val sourceCommit = "'''+commit+'''"
    val keys = listOf(
'''+',\n'.join('        PbKeyDefinition('+json.dumps(name)+', listOf('+','.join(map(str,codes))+'), listOf('+','.join('null' if x is None else json.dumps(x,ensure_ascii=True) for x in faces)+'), '+str(rank)+')' for name,codes,faces,rank in rows)+'''\n    )
}
'''
p=root/'src/commonMain/kotlin/pb/evaluation/ProbeKeyboardRegistry.kt'
if '--check' in sys.argv:assert p.read_text()==kt,'Stale keyboard metadata'
else:p.write_text(kt)
print(len(rows),'keys, five legacy faces each; priority from mBtnResIds')
