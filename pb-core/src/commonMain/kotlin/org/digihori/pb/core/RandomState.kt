package org.digihori.pb.core

/** Development generator state, NOT a PB random-number algorithm or saved-file format. */
data class RandomState(val seed: Int, val state: Int = seed, val draws: Long = 0) {
    init { require(validSeed(seed) && validSeed(state) && draws >= 0) }
    companion object {
        const val MAX_SEED = 2_147_483_646
        const val ALGORITHM = "park-miller-48271-decimal12-v1"
        fun validSeed(seed: Int) = seed in 1..MAX_SEED
    }
}
internal class RandomSequence(initial: RandomState) {
    private var current = initial
    fun snapshot(): RandomState = current
    fun next(): DecimalValue {
        val modulus = 2_147_483_647L
        val next = (current.state.toLong() * 48_271L) % modulus
        // Two six-digit divisions avoid a state*10^12 Long overflow and any Double conversion.
        val first = next * 1_000_000L
        val high = first / modulus
        val low = ((first % modulus) * 1_000_000L) / modulus
        val decimal = high * 1_000_000L + low
        current = current.copy(state = next.toInt(), draws = if (current.draws == Long.MAX_VALUE) Long.MAX_VALUE else current.draws + 1)
        return DecimalValue.parse("0." + decimal.toString().padStart(12, '0'))!!
    }
}
