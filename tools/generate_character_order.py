"""Generate/check the PB-100 comparison boundary against the published table and archived script."""
from pathlib import Path
import hashlib,json,re,sys
root=Path(__file__).resolve().parents[1]
data=json.loads((root/'docs/references/pb100-character-order.json').read_text())
assert hashlib.sha256((root/'docs/references/pb100-character-codes.png').read_bytes()).hexdigest()==data['imageSha256']
legacy=root/'docs/references/pbsavea-v0.5.pl'
assert hashlib.sha256(legacy.read_bytes()).hexdigest()==data['pbsaveaSha256']
table=legacy.read_text().split('my @code = (',1)[1].split(');',1)[0]
entries=[re.sub(r'\\(.)',r'\1',s) for s in re.findall(r'"((?:\\.|[^"\\])*)"',table)]
assert len(entries)==256
expected=[{'pbCodeHex':f'{i:02X}','text':v} for i,v in enumerate(entries[:128]) if v]
assert data['characters']==expected and len(expected)==114
symbols={json.loads(escape):name for name,escape in re.findall(r'(\w+)\(("(?:\\.|[^"\\])*"),', (root/'pb-core/src/commonMain/kotlin/org/digihori/pb/core/PbSymbol.kt').read_text())}
assert len(symbols)==25
ordinary=[];special=[]
for row in expected:
    text=row['text'];code=int(row['pbCodeHex'],16)
    if len(text)==1:ordinary.append((ord(text),code))
    else:special.append((symbols[text],code))
assert len(ordinary)==89 and len(special)==25
# Raw '^' cells from host APIs compare identically to the decoder's logical UP_ARROW alias.
ordinary.append((ord('^'),5))
rows='\n'.join(f'        {cp} to 0x{code:02X},' for cp,code in ordinary)
cases='\n'.join(f'            PbSymbol.{name} -> 0x{code:02X}' for name,code in special)
out='''package org.digihori.pb.core

/** Generated comparison metadata; logical cells and imported glyph IDs remain independent.
 * Source: docs/references/pb100-character-order.json; tools/generate_character_order.py --check.
 */
object Pb100CharacterOrder {
    const val PROFILE = "pb100-published-character-order-v1"
    private val ordinary = mapOf(
'''+rows+'''
    )
    internal fun hasOrdinaryCode(char: Char): Boolean = char.code in ordinary
    internal fun encodedCharacter(char: Char): Int? = ordinary[char.code]
    internal fun encodedCell(cell: PbCharacter): Int? = when (cell) {
        is PbCharacter.Text -> encodedCharacter(cell.value)
        is PbCharacter.Special -> rank(cell)
    }

    private fun rank(cell: PbCharacter): Int = when (cell) {
        is PbCharacter.Text -> ordinary[cell.value.code] ?: throw CharacterOrderFailure("Character has no PB-100 comparison rank")
        is PbCharacter.Special -> when (cell.symbol) {
'''+cases+'''
        }
    }
    /** Lexicographic PB character-code order; shorter equal prefix sorts first. No case folding. */
    fun compare(left: LcdText, right: LcdText): Int {
        // Validate whole values before returning, so an unmapped suffix is never silently ignored.
        val a = List(left.length) { rank(left[it]) }; val b = List(right.length) { rank(right[it]) }
        for (index in 0 until minOf(a.size, b.size)) {
            val comparison = a[index].compareTo(b[index])
            if (comparison != 0) return comparison
        }
        return a.size.compareTo(b.size)
    }
}
class CharacterOrderFailure(message: String) : IllegalArgumentException(message)
'''
target=root/'pb-core/src/commonMain/kotlin/org/digihori/pb/core/Pb100CharacterOrder.kt'
if '--check' in sys.argv:assert target.read_text()==out,'Generated character order is stale'
else:target.write_text(out)
print('PB-100 order verified: 89 ordinary + 25 special cells; existing ^ alias retained')
