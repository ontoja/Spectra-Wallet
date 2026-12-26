package pl.adixlink.spectra.core

import org.bouncycastle.crypto.digests.KeccakDigest
import java.math.BigInteger

object Hex {
    private const val DIGITS = "0123456789abcdef"

    fun of(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun read(text: String?): ByteArray? {
        val body = text?.removePrefix("0x")?.lowercase() ?: return null
        if (body.length % 2 != 0 || body.any { it !in DIGITS }) return null
        return ByteArray(body.length / 2) { body.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun number(text: String?): BigInteger? = text?.takeIf { it.startsWith("0x") && it.length in 3..66 && it.drop(2).lowercase().all { char -> char in DIGITS } }?.let { BigInteger(it.drop(2), 16) }

    fun quantity(value: BigInteger): String = "0x" + value.toString(16)
}

object Keccak {
    fun hash(data: ByteArray): ByteArray = ByteArray(32).also { out ->
        KeccakDigest(256).run {
            update(data, 0, data.size)
            doFinal(out, 0)
        }
    }

    fun hash(text: String): ByteArray = hash(text.toByteArray())
}

object EthereumKeys {
    private const val HARDENED = 0x80000000.toInt()

    fun privateKey(seed: ByteArray): ByteArray = LitecoinKeys.derive(seed, intArrayOf(44 or HARDENED, 60 or HARDENED, HARDENED, 0, 0))

    fun address(seed: ByteArray): String {
        val key = privateKey(seed)
        return EthereumAddress.of(Secp256k1.wholeKey(key)).also { key.fill(0) }
    }
}

sealed interface EthereumTarget {
    class Valid(val address: String) : EthereumTarget
    data object Mistyped : EthereumTarget
    data object Request : EthereumTarget
    data object Invalid : EthereumTarget
}

object EthereumAddress {
    const val ZERO = "0x0000000000000000000000000000000000000000"
    private val DEAD = setOf(ZERO, "0x000000000000000000000000000000000000dead")

    fun of(wholeKey: ByteArray): String {
        require(wholeKey.size == 64)
        return checksum(Hex.of(Keccak.hash(wholeKey).copyOfRange(12, 32)))
    }

    fun checksum(address: String): String {
        val body = address.removePrefix("0x").lowercase()
        require(body.length == 40)
        val hash = Hex.of(Keccak.hash(body))
        return "0x" + body.mapIndexed { index, char -> if (hash[index] >= '8') char.uppercaseChar() else char }.joinToString("")
    }

    fun read(input: String, chainId: Long): EthereumTarget {
        val text = input.trim()
        val link = text.startsWith("ethereum:", ignoreCase = true)
        val whole = if (link) text.substring(9).removePrefix("pay-") else text
        val place = whole.substringBefore('?')
        if (link && '/' in place) return EthereumTarget.Request
        if (link && '@' in place && place.substringAfter('@') != chainId.toString()) return EthereumTarget.Request
        val address = if (link) place.substringBefore('@') else whole
        if (address.length != 42 || !address.startsWith("0x")) return EthereumTarget.Invalid
        val body = address.drop(2)
        if (Hex.read(body) == null) return EthereumTarget.Invalid
        val right = checksum(body)
        val plain = body == body.lowercase() || body == body.uppercase()
        return if (plain || right == address) EthereumTarget.Valid(right) else EthereumTarget.Mistyped
    }

    fun lost(address: String): Boolean = address.lowercase() in DEAD

    fun bytes(address: String): ByteArray = Hex.read(address)?.takeIf { it.size == 20 } ?: throw IllegalArgumentException("Not an address")
}

enum class EthereumAsset(val symbol: String, val title: String, val decimals: Int, val gecko: String, private val main: String?, private val hoodi: String?) {
    Eth("ETH", "Ethereum", 18, "ethereum", null, null),
    Steth("stETH", "Lido Staked ETH", 18, "staked-ether", "0xae7ab96520de3a18e5e111b5eaab095312d7fe84", "0x3508a952176b3c15387c97be809eaffb1982176a"),
    Usdc("USDC", "USDC on Ethereum", 6, "usd-coin", "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", null),
    Usdt("USDT", "USDT on Ethereum", 6, "tether", "0xdac17f958d2ee523a2206206994597c13d831ec7", null);

    fun contract(test: Boolean): String? = if (test) hoodi else main

    companion object {
        fun all(test: Boolean): List<EthereumAsset> = entries.filter { it == Eth || it.contract(test) != null }

        fun find(contract: String?): EthereumAsset? = if (contract == null) Eth else entries.firstOrNull { contract.lowercase() == it.main || contract.lowercase() == it.hoodi }

        fun of(contract: String?): EthereumAsset = requireNotNull(find(contract))
    }
}

sealed interface RlpItem {
    class Bytes(val value: ByteArray) : RlpItem
    class Items(val list: List<RlpItem>) : RlpItem
}

object Rlp {
    fun bytes(value: ByteArray): ByteArray = if (value.size == 1 && value[0] >= 0) value else head(value.size, 0x80) + value

    fun number(value: BigInteger): ByteArray {
        require(value.signum() >= 0)
        return bytes(if (value.signum() == 0) ByteArray(0) else value.toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it })
    }

    fun list(items: List<ByteArray>): ByteArray {
        val body = items.fold(ByteArray(0)) { all, item -> all + item }
        return head(body.size, 0xc0) + body
    }

    fun read(data: ByteArray): RlpItem? = try {
        val (item, end) = item(data, 0)
        item.takeIf { end == data.size }
    } catch (_: IndexOutOfBoundsException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun head(size: Int, base: Int): ByteArray {
        if (size < 56) return byteArrayOf((base + size).toByte())
        val length = BigInteger.valueOf(size.toLong()).toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        return byteArrayOf((base + 55 + length.size).toByte()) + length
    }

    private fun item(data: ByteArray, at: Int): Pair<RlpItem, Int> {
        val first = data[at].toInt() and 0xff
        if (first < 0x80) return RlpItem.Bytes(byteArrayOf(data[at])) to at + 1
        val base = if (first < 0xc0) 0x80 else 0xc0
        val short = first - base
        val extra = if (short < 56) 0 else short - 55
        require(extra <= 3)
        val size = if (extra == 0) short else BigInteger(1, data.copyOfRange(at + 1, at + 1 + extra)).toInt()
        val start = at + 1 + extra
        val end = start + size
        require(end <= data.size)
        if (base == 0x80) return RlpItem.Bytes(data.copyOfRange(start, end)) to end
        val list = mutableListOf<RlpItem>()
        var next = start
        while (next < end) {
            val (item, after) = item(data, next)
            list += item
            next = after
        }
        require(next == end)
        return RlpItem.Items(list) to end
    }
}

object Abi {
    fun call(signature: String, vararg words: ByteArray): ByteArray = words.fold(Keccak.hash(signature).copyOf(4)) { all, word -> all + word }

    fun word(value: BigInteger): ByteArray {
        require(value.signum() >= 0 && value.bitLength() <= 256)
        val raw = value.toByteArray()
        return ByteArray(32).also { raw.copyInto(it, maxOf(0, 32 - raw.size), maxOf(0, raw.size - 32)) }
    }

    fun word(value: Long): ByteArray = word(BigInteger.valueOf(value))

    fun address(value: String): ByteArray = ByteArray(12) + EthereumAddress.bytes(value)

    fun numbers(answer: ByteArray): List<BigInteger> = List(answer.size / 32) { BigInteger(1, answer.copyOfRange(it * 32, it * 32 + 32)) }

    fun words(answer: ByteArray): String? {
        if (answer.size == 32) return answer.takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8)
        val size = numbers(answer).getOrNull(1)?.takeIf { it.bitLength() < 12 }?.toInt() ?: return null
        return if (answer.size < 64 + size) null else answer.copyOfRange(64, 64 + size).toString(Charsets.UTF_8)
    }

    fun list(answer: ByteArray): List<BigInteger> {
        val words = numbers(answer)
        val size = words.getOrNull(1)?.takeIf { it.bitLength() < 16 }?.toInt() ?: return emptyList()
        return words.drop(2).take(size)
    }
}

class EthereumTx(val chainId: Long, val nonce: Long, val tip: BigInteger, val most: BigInteger, val gas: Long, val to: String, val value: BigInteger, val data: ByteArray) {
    private val fields: List<ByteArray>
        get() = listOf(
            Rlp.number(BigInteger.valueOf(chainId)), Rlp.number(BigInteger.valueOf(nonce)), Rlp.number(tip), Rlp.number(most), Rlp.number(BigInteger.valueOf(gas)),
            Rlp.bytes(EthereumAddress.bytes(to)), Rlp.number(value), Rlp.bytes(data), Rlp.list(emptyList()),
        )

    val limit: BigInteger get() = most * BigInteger.valueOf(gas)

    fun digest(): ByteArray = Keccak.hash(byteArrayOf(TYPE) + Rlp.list(fields))

    fun within(base: BigInteger) = EthereumBlock(base, tip, most, gas)

    fun with(data: ByteArray) = EthereumTx(chainId, nonce, tip, most, gas, to, value, data)

    fun sign(privateKey: ByteArray): EthereumSigned {
        val signature = Secp256k1.signRecoverable(digest(), privateKey)
        return EthereumSigned(byteArrayOf(TYPE) + Rlp.list(fields + listOf(Rlp.number(if (signature.odd) BigInteger.ONE else BigInteger.ZERO), Rlp.number(signature.r), Rlp.number(signature.s))))
    }

    fun matches(signed: EthereumSigned, from: String): Boolean {
        if (signed.bytes.firstOrNull() != TYPE) return false
        val items = (Rlp.read(signed.bytes.copyOfRange(1, signed.bytes.size)) as? RlpItem.Items)?.list ?: return false
        if (items.size != 12 || (items[8] as? RlpItem.Items)?.list?.isEmpty() != true) return false
        fun raw(index: Int): ByteArray? = (items[index] as? RlpItem.Bytes)?.value
        fun number(index: Int): BigInteger? = raw(index)?.let { BigInteger(1, it) }
        val same = number(0) == BigInteger.valueOf(chainId) && number(1) == BigInteger.valueOf(nonce) && number(2) == tip && number(3) == most && number(4) == BigInteger.valueOf(gas) &&
            raw(5)?.contentEquals(EthereumAddress.bytes(to)) == true && number(6) == value && raw(7)?.contentEquals(data) == true
        val odd = number(9)?.takeIf { it <= BigInteger.ONE } ?: return false
        val key = Secp256k1.recover(digest(), Recoverable(number(10) ?: return false, number(11) ?: return false, odd == BigInteger.ONE)) ?: return false
        return same && EthereumAddress.of(key) == from
    }

    private companion object {
        const val TYPE: Byte = 2
    }
}

class EthereumSigned(val bytes: ByteArray) {
    val hex: String get() = "0x" + Hex.of(bytes)
    val hash: String get() = "0x" + Hex.of(Keccak.hash(bytes))
}

object Permit {
    private val DOMAIN = Keccak.hash("EIP712Domain(string name,string version,uint256 chainId,address verifyingContract)")
    private val TYPE = Keccak.hash("Permit(address owner,address spender,uint256 value,uint256 nonce,uint256 deadline)")

    fun domain(name: String, version: String, chainId: Long, contract: String): ByteArray =
        Keccak.hash(DOMAIN + Keccak.hash(name) + Keccak.hash(version) + Abi.word(chainId) + Abi.address(contract))

    fun digest(domain: ByteArray, owner: String, spender: String, value: BigInteger, nonce: BigInteger, deadline: Long): ByteArray =
        Keccak.hash(byteArrayOf(0x19, 0x01) + domain + Keccak.hash(TYPE + Abi.address(owner) + Abi.address(spender) + Abi.word(value) + Abi.word(nonce) + Abi.word(deadline)))
}
