package pb.evaluation

import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.ionspin.kotlin.bignum.decimal.DecimalMode
import com.ionspin.kotlin.bignum.decimal.RoundingMode

/** Bounded feasibility experiment, NOT a correctly-rounded/PB-compatible math library.
 * All numerical operations are decimal/BigInteger; Double is never used for values.
 * Work precision 36..60, final rounding 12 significant HALF_UP is an evaluation policy.
 */
class DecimalMathProbe(val precision: Int = 36) {
    init { require(precision in 36..60) }
    enum class Angle { RAD, DEG, GRAD }
    private val mode = DecimalMode(precision.toLong(), RoundingMode.ROUND_HALF_AWAY_FROM_ZERO)
    private fun n(s: String) = DecimalProbe.parse(s)
    private val zero = n("0"); private val one = n("1"); private val two = n("2")
    private val pi = n("3.141592653589793238462643383279502884197169399375105820974944592307816406286")
    private val ln10 = n("2.302585092994045684017991454684364207601101488628772976033327900967572609677")
    private val eps = n("1E-${precision - 6}")
    private fun add(a: BigDecimal,b: BigDecimal)=a.add(b,mode)
    private fun sub(a: BigDecimal,b: BigDecimal)=a.subtract(b,mode)
    private fun mul(a: BigDecimal,b: BigDecimal)=a.multiply(b,mode)
    private fun div(a: BigDecimal,b: BigDecimal)=ExactDivisionProbe.divide(a.toString(),b.toString(),precision)
    private fun close(a: BigDecimal,b: BigDecimal): Boolean = sub(a,b).abs() <= mul(eps, if (b.abs()>one) b.abs() else one)
    private fun sqrt(x: BigDecimal): BigDecimal {
        require(x>=zero) { "Square root domain" }; if(x==zero) return zero
        val e=x.exponent; val half=if(e<0 && e%2L!=0L) (e-1)/2 else e/2
        var a=n("3E$half")
        repeat(100) { val b=div(add(a,div(x,a)),two); if(sub(a,b).abs() <= mul(eps,b.abs())) return b; a=b }
        error("Square root iteration limit")
    }
    private fun ln(x: BigDecimal): BigDecimal {
        require(x>zero) { "Logarithm domain" }
        val e=x.exponent
        var a=div(x,n("1E$e"))
        repeat(8) { a=sqrt(a) }
        val z=div(sub(a,one),add(a,one)); val zz=mul(z,z)
        var term=z; var sum=z
        for(k in 1..200) {
            term=mul(term,zz); val next=add(sum,div(term,n((2*k+1).toString())))
            if(close(sum,next)) return add(mul(next,n("512")),mul(n(e.toString()),ln10))
            sum=next
        }
        error("Logarithm iteration limit")
    }
    private fun exp(x: BigDecimal): BigDecimal {
        require(x.abs()<=n("230")) { "Probe exponential argument bound 230" }
        if(x<zero) return div(one,exp(x.negate()))
        val r=div(x,n("256")); var term=one; var sum=one
        for(k in 1..250) {
            term=div(mul(term,r),n(k.toString())); val next=add(sum,term)
            if(close(sum,next)) { var result=next; repeat(8) {result=mul(result,result)}; return result }
            sum=next
        }
        error("Exponential iteration limit")
    }
    private fun radians(x: BigDecimal,angle: Angle): BigDecimal = when(angle) {
        Angle.RAD -> x
        Angle.DEG -> mul(div(x,n("180")),pi)
        Angle.GRAD -> mul(div(x,n("200")),pi)
    }
    private fun fromRadians(x: BigDecimal,angle: Angle): BigDecimal = when(angle) {
        Angle.RAD -> x
        Angle.DEG -> mul(div(x,pi),n("180"))
        Angle.GRAD -> mul(div(x,pi),n("200"))
    }
    private fun reduced(x: BigDecimal): BigDecimal {
        require(x.abs()<=n("1E12")) { "Probe trigonometric argument bound 1E12 radians" }
        val period=mul(two,pi)
        val q=div(x,period).toBigInteger()
        var r=sub(x,mul(n(q.toString()),period))
        if(r>pi) r=sub(r,period)
        if(r<pi.negate()) r=add(r,period)
        return r
    }
    private fun sincos(x: BigDecimal,cosine: Boolean): BigDecimal {
        var r=reduced(x); var sign=one
        val halfPi=div(pi,two)
        if(r>halfPi) {r=sub(pi,r); if(cosine) sign=one.negate()}
        if(r<halfPi.negate()) {r=sub(pi.negate(),r); if(cosine) sign=one.negate()}
        var term=if(cosine) one else r; var sum=term
        val rr=mul(r,r).negate()
        for(k in 1..120) {
            val a=if(cosine) 2*k-1 else 2*k
            term=div(mul(term,rr),n((a*(a+1)).toString()))
            val next=add(sum,term)
            if(close(sum,next)) return mul(next,sign)
            sum=next
        }
        error("Trigonometric iteration limit")
    }
    private fun trig(x: BigDecimal, angle: Angle, name: String): BigDecimal {
        val r=radians(x,angle)
        require(r.abs()<=n("1E12")) { "Probe trigonometric argument bound 1E12 radians" }
        if(angle!=Angle.RAD) {
            val unit=if(angle==Angle.DEG) n("90") else n("100")
            val q=div(x,unit).toBigInteger()
            if(n(q.toString()).multiply(unit)==x) {
                val quadrant=((q.toString().toLong()%4+4)%4).toInt()
                if(name=="SIN") return n(listOf("0","1","0","-1")[quadrant])
                if(name=="COS") return n(listOf("1","0","-1","0")[quadrant])
                require(quadrant%2==0) { "Tangent pole" }; return zero
            }
        }
        val c=if(name!="SIN") sincos(r,true) else zero
        if(name=="COS") return c
        if(name=="SIN") return sincos(r,false)
        require(c.abs()>n("1E-24")) { "Probe tangent pole guard" }
        return div(sincos(r,false),c)
    }
    private fun atan(x: BigDecimal): BigDecimal {
        if(x<zero) return atan(x.negate()).negate()
        if(x>one) return sub(div(pi,two),atan(div(one,x)))
        if(x>n("0.5")) return add(div(pi,n("4")),atan(div(sub(x,one),add(x,one))))
        val xx=mul(x,x).negate(); var term=x; var sum=x
        for(k in 1..250) {
            term=mul(term,xx); val next=add(sum,div(term,n((2*k+1).toString())))
            if(close(sum,next)) return next
            sum=next
        }
        error("Arctangent iteration limit")
    }
    private fun asin(x: BigDecimal): BigDecimal {
        require(x.abs()<=one) { "Arcsine domain" }
        if(x==one) return div(pi,two)
        if(x==one.negate()) return div(pi,two).negate()
        return atan(div(x,sqrt(mul(sub(one,x),add(one,x)))))
    }
    fun evaluate(function: String,input: String,right: String? = null,angle: Angle = Angle.RAD): String {
        require(input.length<=100 && (right==null || right.length<=100))
        val x=n(input); require(x.exponent in -99L..99L) { "Probe input exponent bound" }
        val value=when(function) {
            "SQR" -> sqrt(x)
            "LN" -> ln(x)
            "LOG" -> div(ln(x),ln10)
            "EXP" -> exp(x)
            "SIN", "COS", "TAN" -> trig(x,angle,function)
            "ATN" -> fromRadians(atan(x),angle)
            "ASN" -> fromRadians(asin(x),angle)
            "ACS" -> fromRadians(sub(div(pi,two),asin(x)),angle)
            "POW" -> {
                val y=n(requireNotNull(right)); require(y.abs()<=n("1000")) { "Probe power exponent bound" }
                val integer=y.toBigInteger(); val isInteger=n(integer.toString())==y
                if(x==zero) {require(y>zero) { "Probe zero power domain" }; zero}
                else if(isInteger) {
                    var power=integer.abs().toString().toInt(); var base=x; var result=one
                    while(power>0) {if(power%2==1) result=mul(result,base); power/=2; if(power>0) base=mul(base,base)}
                    if(y<zero) div(one,result) else result
                } else {require(x>zero) { "Noninteger power requires positive base in probe" }; exp(mul(y,ln(x)))}
            }
            else -> error("Unknown math function")
        }
        return value.roundSignificand(DecimalProbe.mode).toString()
    }
}
