package pl.adixlink.spectra.core

import java.math.BigInteger

object Base58 {
    private const val ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private val BASE = BigInteger.valueOf(58)

    fun encode(input: ByteArray): String {
        val out = StringBuilder()
        var rest = BigInteger(1, input)
        while (rest.signum() > 0) {
            val (quotient, digit) = rest.divideAndRemainder(BASE)
            out.append(ALPHABET[digit.toInt()])
            rest = quotient
        }
        repeat(input.takeWhile { it == 0.toByte() }.size) { out.append(ALPHABET[0]) }
        return out.reverse().toString()
    }

    fun decode(text: String): ByteArray? {
        if (text.isEmpty() || text.length > 128) return null
        var number = BigInteger.ZERO
        for (letter in text) {
            val digit = ALPHABET.indexOf(letter)
            if (digit < 0) return null
            number = number.multiply(BASE).add(BigInteger.valueOf(digit.toLong()))
        }
        val zeros = text.takeWhile { it == ALPHABET[0] }.length
        val bytes = if (number.signum() == 0) ByteArray(0) else number.toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        return ByteArray(zeros) + bytes
    }
}
