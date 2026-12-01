from pathlib import Path
import decimal,json
r=Path(__file__).resolve().parents[1]
rows=[]
pairs=[('2','.5'),('9','.5'),('27','.333333333333'),('2','-.5'),('10','.1'),('.1','.5'),('1E-99','.5'),('9.999999999E99','.5'),('1.00000000000000000000000000000000000000000000001','.5'),('0','.5'),('1','999.5'),('1.0001','999.5'),('.9999','-999.5'),('2','1E-99'),('123456789','.123456789')]
for a,b in pairs:
 vals=[]
 for prec in [100,160]:
  with decimal.localcontext() as c:
   c.prec=prec; val=c.power(decimal.Decimal(a),decimal.Decimal(b))
   with decimal.localcontext() as out:
    out.prec=12;out.rounding=decimal.ROUND_HALF_UP;vals.append(str(+val))
 assert vals[0]==vals[1]
 rows.append(dict(base=a,exponent=b,expected=vals[0]))

output=r/"docs/verification/i3c6-real-power-vectors.json"
output.write_text(json.dumps({"oracle":"Python decimal.power at precision 100 and 160; final 12 digits ROUND_HALF_UP","vectors":rows},ensure_ascii=False,indent=2)+"\n")
