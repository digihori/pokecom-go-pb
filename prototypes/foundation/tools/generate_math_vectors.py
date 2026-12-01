"""Reference fixtures: mpmath 1.3.0 at 80/120 digits + Decimal HALF_UP 12 digits.
Install mpmath into a temporary directory and put it on PYTHONPATH; no app dependency.
"""
from pathlib import Path
from decimal import Decimal, localcontext, ROUND_HALF_UP
import json, mpmath as m
assert m.__version__ == '1.3.0'
root=Path(__file__).resolve().parents[1]
cases=[]
def add(f,inputs,angle='RAD'):
 for x in inputs: cases.append((f,x,None,angle))
add('SQR',['0','1','2','0.01','1E-99','9.999999999E99','0.000000000001','123456789'])
for f in ['LN','LOG']:
 add(f,['1','2','10','0.1','1E-99','9.999999999E99','1.00000000001','0.99999999999'])
add('EXP',['0','1','-1','0.00000000001','-0.00000000001','100','-100','227','-227'])
for f in ['SIN','COS','TAN']:
 add(f,['0','0.1','-0.1','1','-2','1000000000000','1E-99'])
 add(f,['0','30','45','60','90','180','270','360','-90'],'DEG') if f!='TAN' else add(f,['0','30','45','89.99999999','90.00000001','180','360'],'DEG')
 add(f,['50','100','200','-50'],'GRAD') if f!='TAN' else add(f,['50','200','-50'],'GRAD')
for f in ['ASN','ACS']:
 add(f,['-1','-0.99999999999','-0.5','0','0.5','0.99999999999','1'])
 add(f,['0.5'],'DEG');add(f,['0.5'],'GRAD')
add('ATN',['-1E99','-2','-1','-0.5','0','0.5','1','2','1E99'])
add('ATN',['1'],'DEG');add('ATN',['1'],'GRAD')
for x,y in [('2','0.5'),('10','0.1'),('2','-3'),('-2','3'),('-2','4'),('0','2'),('1.00000000001','0.5'),('1E-99','0.5'),('9.999999999E99','0.5')]: cases.append(('POW',x,y,'RAD'))
def oracle(f,x,y,angle,dps):
 with m.workdps(dps):
  a=m.mpf(x); factor={'RAD':m.mpf(1),'DEG':m.pi/180,'GRAD':m.pi/200}[angle]
  if f in ['SIN','COS','TAN']:
   if angle!='RAD' and Decimal(x) % (Decimal(90) if angle=='DEG' else Decimal(100)) == 0:
    q=int(Decimal(x)/(90 if angle=='DEG' else 100))%4
    ans=m.mpf((['0','1','0','-1'] if f=='SIN' else ['1','0','-1','0'])[q]) if f!='TAN' else m.mpf(0)
   else: ans={'SIN':m.sin,'COS':m.cos,'TAN':m.tan}[f](a*factor)
  elif f in ['ASN','ACS','ATN']: ans={'ASN':m.asin,'ACS':m.acos,'ATN':m.atan}[f](a)/factor
  else: ans={'SQR':lambda:m.sqrt(a),'LN':lambda:m.log(a),'LOG':lambda:m.log10(a),'EXP':lambda:m.exp(a),'POW':lambda:m.power(a,m.mpf(y))}[f]()
  with localcontext() as c:
   c.prec=12;c.rounding=ROUND_HALF_UP
   return str(+Decimal(m.nstr(ans,dps)))
rows=[]
for f,x,y,angle in cases:
 a=oracle(f,x,y,angle,80);b=oracle(f,x,y,angle,120)
 assert Decimal(a)==Decimal(b),(f,x,y,angle,a,b)
 rows.append({'function':f,'input':x,'right':y,'angle':angle,'expected':a})
kt='''package pb.evaluation

// Generated independent 80/120-digit mpmath references; see tools/generate_math_vectors.py.
data class MathProbeVector(val function: String,val input: String,val right: String?,val angle: String,val expected: String)
object MathProbeVectors { val cases = listOf(
'''+',\n'.join('    MathProbeVector('+','.join('null' if v is None else json.dumps(v) for v in row.values())+')' for row in rows)+'\n) }\n'
(root/'src/commonTest/kotlin/pb/evaluation/MathProbeVectors.kt').write_text(kt)
(root/'results/math-reference-vectors.json').write_text(json.dumps({'oracle':'mpmath 1.3.0, 80/120 digits agree after Decimal HALF_UP rounding to 12 digits','vectors':rows},indent=2)+'\n')
print(len(rows),'reference vectors')
