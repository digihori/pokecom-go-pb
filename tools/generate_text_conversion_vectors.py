"""Generate independent Java BigDecimal references for whole-text VAL and retained-value STR$."""
from pathlib import Path
import argparse,base64,json,os,shutil,subprocess
root=Path(__file__).resolve().parents[1]
p=argparse.ArgumentParser();p.add_argument('--java',default=str(Path(os.environ['JAVA_HOME'])/'bin/java') if 'JAVA_HOME' in os.environ else shutil.which('java'));args=p.parse_args()
assert args.java,'Supply --java /path/to/java'
source=root/'tools/reference/TextConversionOracle.java'
run=subprocess.run([args.java,str(source)],text=True,capture_output=True,check=True)
def decode(s):return None if s=='-' else base64.b64decode(s).decode()
rows=[]
for line in run.stdout.splitlines():
    input,whole,legacy=line.split('\t');rows.append({'input':decode(input),'wholeDecimal':decode(whole),'legacyVal':decode(legacy)})
assert len(rows)==66
version=subprocess.run([args.java,'--version'],text=True,capture_output=True,check=True).stdout.splitlines()[0]
report={'oracle':'java.math.BigDecimal(String).toString; old VAL prefix included for comparison only','java':version,'selectedValPolicy':'whole-decimal-text-v1','vectors':rows}
(root/'docs/verification/i3d5-text-vectors.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n')
items=',\n'.join('    TextConversionReference('+','.join('null' if row[k] is None else json.dumps(row[k]) for k in ['input','wholeDecimal'])+')' for row in rows)
(root/'pb-core/src/commonTest/kotlin/org/digihori/pb/core/TextConversionReferences.kt').write_text('package org.digihori.pb.core\n\n// Generated from the independent Java oracle, not the commonMain implementation.\ninternal data class TextConversionReference(val input: String, val whole: String?)\ninternal val textConversionReferences = listOf(\n'+items+'\n)\n')
print(f'Generated {len(rows)} independent decimal text references')
