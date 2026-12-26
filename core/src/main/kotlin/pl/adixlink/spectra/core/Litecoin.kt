package pl.adixlink.spectra.core

import org.bouncycastle.asn1.x9.X9ECParameters
import org.bouncycastle.crypto.digests.RIPEMD160Digest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.crypto.signers.ECDSASigner
import org.bouncycastle.crypto.signers.HMacDSAKCalculator
import org.bouncycastle.math.ec.ECAlgorithms
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class Recoverable(val r: BigInteger, val s: BigInteger, val odd: Boolean)

object Secp256k1 {
    private val params: X9ECParameters = CustomNamedCurves.getByName("secp256k1")
    private val domain = ECDomainParameters(params.curve, params.g, params.n, params.h)
    val order: BigInteger = params.n
    private val half: BigInteger = order.shiftRight(1)

    fun publicKey(privateKey: ByteArray): ByteArray = params.g.multiply(BigInteger(1, privateKey)).normalize().getEncoded(true)

    fun shifted(publicKey: ByteArray, tweak: ByteArray): ByteArray {
        val number = BigInteger(1, tweak)
        require(number < order)
        val moved = params.g.multiply(number).add(params.curve.decodePoint(publicKey)).normalize()
        require(!moved.isInfinity)
        return moved.getEncoded(true)
    }

    fun wholeKey(privateKey: ByteArray): ByteArray = params.g.multiply(BigInteger(1, privateKey)).normalize().getEncoded(false).copyOfRange(1, 65)

    fun signRecoverable(hash: ByteArray, privateKey: ByteArray): Recoverable {
        val signer = ECDSASigner(HMacDSAKCalculator(SHA256Digest()))
        signer.init(true, ECPrivateKeyParameters(BigInteger(1, privateKey), domain))
        val (r, raw) = signer.generateSignature(hash)
        val s = if (raw > half) order - raw else raw
        val mine = wholeKey(privateKey)
        return listOf(false, true).map { Recoverable(r, s, it) }.firstOrNull { recover(hash, it)?.contentEquals(mine) == true } ?: throw IllegalStateException("The signature can’t be recovered")
    }

    fun recover(hash: ByteArray, signature: Recoverable): ByteArray? {
        val (r, s) = signature.r to signature.s
        if (r.signum() <= 0 || s.signum() <= 0 || r >= order || s > half) return null
        val x = r.toByteArray().let { raw -> ByteArray(32).also { raw.copyInto(it, maxOf(0, 32 - raw.size), maxOf(0, raw.size - 32)) } }
        val point = try {
            params.curve.decodePoint(byteArrayOf(if (signature.odd) 3 else 2) + x)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val inverse = r.modInverse(order)
        val first = BigInteger(1, hash).negate().multiply(inverse).mod(order)
        val found = ECAlgorithms.sumOfTwoMultiplies(params.g, first, point, s.multiply(inverse).mod(order)).normalize()
        return if (found.isInfinity) null else found.getEncoded(false).copyOfRange(1, 65)
    }

    fun sign(hash: ByteArray, privateKey: ByteArray): ByteArray {
        val signer = ECDSASigner(HMacDSAKCalculator(SHA256Digest()))
        signer.init(true, ECPrivateKeyParameters(BigInteger(1, privateKey), domain))
        val (r, raw) = signer.generateSignature(hash)
        val s = if (raw > half) order - raw else raw
        return der(r, s)
    }

    fun verify(hash: ByteArray, signature: ByteArray, publicKey: ByteArray): Boolean {
        val (r, s) = undo(signature) ?: return false
        if (s > half) return false
        val signer = ECDSASigner()
        signer.init(false, ECPublicKeyParameters(params.curve.decodePoint(publicKey), domain))
        return signer.verifySignature(hash, r, s)
    }

    private fun der(r: BigInteger, s: BigInteger): ByteArray {
        val left = r.toByteArray()
        val right = s.toByteArray()
        return byteArrayOf(0x30, (left.size + right.size + 4).toByte(), 0x02, left.size.toByte()) + left + byteArrayOf(0x02, right.size.toByte()) + right
    }

    private fun undo(signature: ByteArray): Pair<BigInteger, BigInteger>? {
        if (signature.size < 8 || signature[0] != 0x30.toByte() || signature[1].toInt() != signature.size - 2 || signature[2] != 0x02.toByte()) return null
        val left = signature[3].toInt()
        if (5 + left >= signature.size || signature[4 + left] != 0x02.toByte()) return null
        val right = signature[5 + left].toInt()
        if (6 + left + right != signature.size) return null
        return BigInteger(1, signature.copyOfRange(4, 4 + left)) to BigInteger(1, signature.copyOfRange(6 + left, 6 + left + right))
    }
}

object Hashes {
    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun double(data: ByteArray): ByteArray = sha256(sha256(data))

    fun hash160(data: ByteArray): ByteArray {
        val first = sha256(data)
        return ByteArray(20).also { out ->
            RIPEMD160Digest().run {
                update(first, 0, first.size)
                doFinal(out, 0)
            }
        }
    }
}

object LitecoinKeys {
    internal const val HARDENED = 0x80000000.toInt()

    fun privateKey(seed: ByteArray, test: Boolean): ByteArray = derive(seed, intArrayOf(84 or HARDENED, (if (test) 1 else 2) or HARDENED, HARDENED, 0, 0))

    fun address(seed: ByteArray, test: Boolean): String {
        val key = privateKey(seed, test)
        return LitecoinAddress.of(Secp256k1.publicKey(key), test).also { key.fill(0) }
    }

    internal fun derive(seed: ByteArray, path: IntArray): ByteArray {
        val node = node(seed, path)
        return node.copyOf(32).also { node.fill(0) }
    }

    internal fun node(seed: ByteArray, path: IntArray): ByteArray {
        val root = hmac("Bitcoin seed".toByteArray(), seed)
        return below(root, path).also { root.fill(0) }
    }

    internal fun below(node: ByteArray, path: IntArray): ByteArray {
        var key = node.copyOf(32)
        var chain = node.copyOfRange(32, 64)
        for (step in path) {
            val data = if (step and HARDENED != 0) ByteBuffer.allocate(37).put(0).put(key).putInt(step).array()
            else ByteBuffer.allocate(37).put(Secp256k1.publicKey(key)).putInt(step).array()
            val out = hmac(chain, data)
            val tweak = BigInteger(1, out.copyOf(32))
            val child = tweak.add(BigInteger(1, key)).mod(Secp256k1.order)
            require(tweak < Secp256k1.order && child.signum() != 0)
            key.fill(0)
            chain.fill(0)
            data.fill(0)
            key = fixed(child)
            chain = out.copyOfRange(32, 64)
            out.fill(0)
        }
        return (key + chain).also {
            key.fill(0)
            chain.fill(0)
        }
    }

    internal fun publicBelow(publicKey: ByteArray, chain: ByteArray, step: Int): Pair<ByteArray, ByteArray> {
        require(step >= 0)
        val out = hmac(chain, ByteBuffer.allocate(37).put(publicKey).putInt(step).array())
        return Secp256k1.shifted(publicKey, out.copyOf(32)) to out.copyOfRange(32, 64)
    }

    private fun fixed(number: BigInteger): ByteArray {
        val raw = number.toByteArray()
        return ByteArray(32).also { raw.copyInto(it, maxOf(0, 32 - raw.size), maxOf(0, raw.size - 32)) }
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA512").apply { init(SecretKeySpec(key, "HmacSHA512")) }.doFinal(data)
}

object Bech32 {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private val GENERATOR = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
    private const val PLAIN = 1
    private const val MODIFIED = 0x2bc830a3

    fun segwit(hrp: String, version: Int, program: ByteArray): String {
        val data = intArrayOf(version) + convert(program.map { it.toInt() and 0xff }, 8, 5, true)!!
        val values = expand(hrp) + data + IntArray(6)
        val mod = polymod(values) xor (if (version == 0) PLAIN else MODIFIED)
        val check = IntArray(6) { (mod ushr (5 * (5 - it))) and 31 }
        return hrp + "1" + (data + check).joinToString("") { CHARSET[it].toString() }
    }

    fun readSegwit(hrp: String, address: String): Pair<Int, ByteArray>? {
        if (address.length > 90 || address.lowercase() != address && address.uppercase() != address) return null
        val text = address.lowercase()
        val split = text.lastIndexOf('1')
        if (split < 1 || split + 7 > text.length || text.substring(0, split) != hrp) return null
        val values = text.substring(split + 1).map { CHARSET.indexOf(it).takeIf { index -> index >= 0 } ?: return null }.toIntArray()
        val kind = polymod(expand(hrp) + values)
        if (kind != PLAIN && kind != MODIFIED) return null
        val data = values.copyOf(values.size - 6)
        if (data.isEmpty()) return null
        val version = data[0]
        if (version > 16) return null
        val program = convert(data.drop(1), 5, 8, false) ?: return null
        if (program.size !in 2..40) return null
        if (version == 0 && (kind != PLAIN || program.size != 20 && program.size != 32)) return null
        if (version != 0 && kind != MODIFIED) return null
        return version to ByteArray(program.size) { program[it].toByte() }
    }

    private fun polymod(values: IntArray): Int {
        var check = 1
        for (value in values) {
            val top = check ushr 25
            check = (check and 0x1ffffff) shl 5 xor value
            for (i in 0..4) if ((top ushr i) and 1 == 1) check = check xor GENERATOR[i]
        }
        return check
    }

    private fun expand(hrp: String): IntArray = (hrp.map { it.code ushr 5 } + 0 + hrp.map { it.code and 31 }).toIntArray()

    private fun convert(data: List<Int>, from: Int, to: Int, pad: Boolean): IntArray? {
        var acc = 0
        var bits = 0
        val out = mutableListOf<Int>()
        val most = (1 shl to) - 1
        for (value in data) {
            if (value < 0 || value ushr from != 0) return null
            acc = (acc shl from) or value
            bits += from
            while (bits >= to) {
                bits -= to
                out += (acc ushr bits) and most
            }
        }
        if (pad) {
            if (bits > 0) out += (acc shl (to - bits)) and most
        } else if (bits >= from || ((acc shl (to - bits)) and most) != 0) return null
        return out.toIntArray()
    }
}

sealed interface LitecoinTarget {
    class Valid(val address: String, val script: ByteArray) : LitecoinTarget
    data object Bitcoin : LitecoinTarget
    data object Invalid : LitecoinTarget
}

object LitecoinAddress {
    private val SCHEME = Regex("^litecoin:", RegexOption.IGNORE_CASE)

    fun hrp(test: Boolean) = if (test) "tltc" else "ltc"

    fun of(publicKey: ByteArray, test: Boolean): String = Bech32.segwit(hrp(test), 0, Hashes.hash160(publicKey))

    fun script(publicKey: ByteArray): ByteArray = byteArrayOf(0x00, 0x14) + Hashes.hash160(publicKey)

    fun read(input: String, test: Boolean): LitecoinTarget {
        val text = input.trim().replace(SCHEME, "").substringBefore('?')
        if (text.isEmpty() || text.length > 90) return LitecoinTarget.Invalid
        Bech32.readSegwit(hrp(test), text)?.let { (version, program) ->
            if (version > 1 || version == 1 && program.size != 32) return LitecoinTarget.Invalid
            val op = if (version == 0) 0x00 else 0x50 + version
            return LitecoinTarget.Valid(text.lowercase(), byteArrayOf(op.toByte(), program.size.toByte()) + program)
        }
        val lower = text.lowercase()
        if (lower.startsWith("bc1") || lower.startsWith("tb1")) return LitecoinTarget.Bitcoin
        val raw = Base58.decode(text)?.takeIf { it.size == 25 } ?: return LitecoinTarget.Invalid
        val body = raw.copyOf(21)
        if (!Hashes.double(body).copyOf(4).contentEquals(raw.copyOfRange(21, 25))) return LitecoinTarget.Invalid
        val hash = body.copyOfRange(1, 21)
        val version = body[0].toInt() and 0xff
        val (pay, shared) = if (test) 0x6f to 0x3a else 0x30 to 0x32
        return when (version) {
            pay -> LitecoinTarget.Valid(text, byteArrayOf(0x76, 0xa9.toByte(), 0x14) + hash + byteArrayOf(0x88.toByte(), 0xac.toByte()))
            shared -> LitecoinTarget.Valid(text, byteArrayOf(0xa9.toByte(), 0x14) + hash + byteArrayOf(0x87.toByte()))
            0x00, 0x05, 0xc4 -> LitecoinTarget.Bitcoin
            else -> LitecoinTarget.Invalid
        }
    }
}

class LitecoinCoin(val txid: String, val vout: Int, val value: Long, val confirmed: Boolean, val owner: String? = null)

class LitecoinOutput(val script: ByteArray, val value: Long)

class LitecoinPlan(val inputs: List<LitecoinCoin>, val outputs: List<LitecoinOutput>, val amount: Long, val fee: Long, val change: Long, val rate: Long) {
    val spent: Long get() = inputs.sumOf { it.value }
}

class LitecoinSigned(val bytes: ByteArray, val txid: String, val vsize: Int) {
    val hex: String get() = bytes.joinToString("") { "%02x".format(it) }
}

sealed interface LitecoinRefusal {
    data object NotEnough : LitecoinRefusal
    data object TooSmall : LitecoinRefusal
    data object Pending : LitecoinRefusal
}

class LitecoinRefused(val refusal: LitecoinRefusal) : Exception(refusal.toString())

object LitecoinTx {
    const val DUST = 5_460L
    const val MAX_INPUTS = 200
    private const val VERSION = 2
    private const val SEQUENCE = 0xfffffffdL

    fun weight(inputs: Int, outputs: List<Int>): Long = 42L + 272L * inputs + 4L * outputs.sumOf { 9 + it }

    fun fee(inputs: Int, outputs: List<Int>, rate: Long): Long = (weight(inputs, outputs) + 3) / 4 * rate

    fun plan(coins: List<LitecoinCoin>, to: ByteArray, amount: Long, rate: Long, change: ByteArray, everything: Boolean, dust: Long = DUST): LitecoinPlan {
        require(rate > 0)
        val ready = coins.filter { it.confirmed }.sortedByDescending { it.value }.take(MAX_INPUTS)
        if (ready.isEmpty()) throw LitecoinRefused(if (coins.isEmpty()) LitecoinRefusal.NotEnough else LitecoinRefusal.Pending)
        if (everything) {
            val total = ready.sumOf { it.value }
            val fee = fee(ready.size, listOf(to.size), rate)
            val left = total - fee
            if (left < dust) throw LitecoinRefused(LitecoinRefusal.TooSmall)
            return LitecoinPlan(ready, listOf(LitecoinOutput(to, left)), left, fee, 0, rate)
        }
        if (amount < dust) throw LitecoinRefused(LitecoinRefusal.TooSmall)
        val picked = mutableListOf<LitecoinCoin>()
        var total = 0L
        for (coin in ready) {
            picked += coin
            total += coin.value
            val split = fee(picked.size, listOf(to.size, change.size), rate)
            if (total >= amount + split + dust) {
                return LitecoinPlan(picked.toList(), listOf(LitecoinOutput(to, amount), LitecoinOutput(change, total - amount - split)), amount, split, total - amount - split, rate)
            }
            val whole = fee(picked.size, listOf(to.size), rate)
            if (total >= amount + whole) return LitecoinPlan(picked.toList(), listOf(LitecoinOutput(to, amount)), amount, total - amount, 0, rate)
        }
        throw LitecoinRefused(if (coins.size > ready.size && coins.sumOf { it.value } >= amount) LitecoinRefusal.Pending else LitecoinRefusal.NotEnough)
    }

    fun sign(plan: LitecoinPlan, privateKey: ByteArray): LitecoinSigned = sign(plan) { privateKey.copyOf() }

    fun sign(plan: LitecoinPlan, keyOf: (LitecoinCoin) -> ByteArray): LitecoinSigned {
        val points = plan.inputs.map { outpoint(it.txid, it.vout) }
        val sequences = plan.inputs.map { SEQUENCE }
        val witnesses = plan.inputs.mapIndexed { index, coin ->
            val privateKey = keyOf(coin)
            try {
                val publicKey = Secp256k1.publicKey(privateKey)
                val hash = sighash(VERSION, points, sequences, plan.outputs, index, code(publicKey), coin.value, 0)
                listOf(Secp256k1.sign(hash, privateKey) + 0x01, publicKey)
            } finally {
                privateKey.fill(0)
            }
        }
        return assemble(VERSION, points, sequences, plan.outputs, witnesses, 0)
    }

    fun check(plan: LitecoinPlan, signed: LitecoinSigned, publicKey: ByteArray): Boolean = check(plan, signed, DUST) { publicKey }

    fun check(plan: LitecoinPlan, signed: LitecoinSigned, dust: Long, publicKeyOf: (LitecoinCoin) -> ByteArray): Boolean {
        val points = plan.inputs.map { outpoint(it.txid, it.vout) }
        val sequences = plan.inputs.map { SEQUENCE }
        val keys = plan.inputs.map(publicKeyOf)
        if (assemble(VERSION, points, sequences, plan.outputs, keys.map { listOf(ByteArray(0), it) }, 0).txid != signed.txid) return false
        if (plan.spent - plan.outputs.sumOf { it.value } != plan.fee || plan.fee < 0) return false
        if (plan.outputs.any { it.value < dust }) return false
        return readWitnessSignatures(signed.bytes, plan.inputs.size)?.withIndex()?.all { (index, signature) ->
            signature.last() == 0x01.toByte() && Secp256k1.verify(sighash(VERSION, points, sequences, plan.outputs, index, code(keys[index]), plan.inputs[index].value, 0), signature.copyOf(signature.size - 1), keys[index])
        } == true
    }

    internal fun code(publicKey: ByteArray): ByteArray = byteArrayOf(0x19, 0x76, 0xa9.toByte(), 0x14) + Hashes.hash160(publicKey) + byteArrayOf(0x88.toByte(), 0xac.toByte())

    internal fun outpoint(txid: String, vout: Int): ByteArray {
        require(txid.length == 64 && vout >= 0)
        val hash = ByteArray(32) { txid.substring(62 - it * 2, 64 - it * 2).toInt(16).toByte() }
        return hash + le32(vout.toLong())
    }

    internal fun sighash(version: Int, points: List<ByteArray>, sequences: List<Long>, outputs: List<LitecoinOutput>, index: Int, code: ByteArray, value: Long, lockTime: Long): ByteArray {
        val prevouts = Hashes.double(points.fold(ByteArray(0)) { all, point -> all + point })
        val sequence = Hashes.double(sequences.fold(ByteArray(0)) { all, it -> all + le32(it) })
        val outs = Hashes.double(outputs.fold(ByteArray(0)) { all, it -> all + output(it) })
        val body = le32(version.toLong()) + prevouts + sequence + points[index] + code + le64(value) + le32(sequences[index]) + outs + le32(lockTime) + le32(1)
        return Hashes.double(body)
    }

    internal fun assemble(version: Int, points: List<ByteArray>, sequences: List<Long>, outputs: List<LitecoinOutput>, witnesses: List<List<ByteArray>>, lockTime: Long): LitecoinSigned {
        val middle = ByteArrayOutputStream().apply {
            write(varint(points.size.toLong()))
            points.forEachIndexed { index, point ->
                write(point)
                write(0)
                write(le32(sequences[index]))
            }
            write(varint(outputs.size.toLong()))
            outputs.forEach { write(output(it)) }
        }.toByteArray()
        val start = le32(version.toLong())
        val end = le32(lockTime)
        val witness = ByteArrayOutputStream().apply {
            witnesses.forEach { stack ->
                write(varint(stack.size.toLong()))
                stack.forEach { item ->
                    write(varint(item.size.toLong()))
                    write(item)
                }
            }
        }.toByteArray()
        val base = start + middle + end
        val full = start + byteArrayOf(0x00, 0x01) + middle + witness + end
        val txid = Hashes.double(base).reversedArray().joinToString("") { "%02x".format(it) }
        return LitecoinSigned(full, txid, ((base.size * 3 + full.size) + 3) / 4)
    }

    private fun readWitnessSignatures(bytes: ByteArray, inputs: Int): List<ByteArray>? {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return try {
            buffer.position(6)
            val count = readVarint(buffer)
            if (count != inputs.toLong()) return null
            repeat(inputs) {
                buffer.position(buffer.position() + 36)
                val script = readVarint(buffer).toInt()
                buffer.position(buffer.position() + script + 4)
            }
            repeat(readVarint(buffer).toInt()) {
                buffer.position(buffer.position() + 8)
                val script = readVarint(buffer).toInt()
                buffer.position(buffer.position() + script)
            }
            List(inputs) {
                if (readVarint(buffer) != 2L) return null
                val signature = ByteArray(readVarint(buffer).toInt()).also { buffer.get(it) }
                val key = readVarint(buffer).toInt()
                buffer.position(buffer.position() + key)
                signature
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun readVarint(buffer: ByteBuffer): Long = when (val first = buffer.get().toInt() and 0xff) {
        0xfd -> buffer.short.toLong() and 0xffff
        0xfe -> buffer.int.toLong() and 0xffffffffL
        0xff -> buffer.long
        else -> first.toLong()
    }

    private fun output(output: LitecoinOutput) = le64(output.value) + varint(output.script.size.toLong()) + output.script

    private fun varint(value: Long): ByteArray = when {
        value < 0xfd -> byteArrayOf(value.toByte())
        value <= 0xffff -> byteArrayOf(0xfd.toByte()) + ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort()).array()
        else -> byteArrayOf(0xfe.toByte()) + le32(value)
    }

    private fun le32(value: Long): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value.toInt()).array()

    private fun le64(value: Long): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()
}

class LitecoinBalance(val confirmed: Long, val pending: Long) {
    val total: Long get() = confirmed + pending
}

class LitecoinFees(val slow: Long, val normal: Long, val fast: Long)

class LitecoinEntry(val txid: String, val change: Long, val fee: Long, val time: Long?, val other: String?) {
    val confirmed: Boolean get() = time != null
}

class LitecoinClient(private val http: Http, private val test: Boolean) {
    private val base = "https://litecoinspace.org/api"
    private val bitcore = if (test) Bitcore(http) else null

    suspend fun balance(address: String): LitecoinBalance {
        if (bitcore != null) return bitcore.balance(safe(address))
        val answer = http.get("$base/address/${safe(address)}")
        fun part(key: String) = (answer[key]["funded_txo_sum"].long ?: 0) - (answer[key]["spent_txo_sum"].long ?: 0)
        if (answer["address"].text != address) throw IOException("Unreadable answer")
        return LitecoinBalance(part("chain_stats"), part("mempool_stats"))
    }

    suspend fun coins(address: String): List<LitecoinCoin> = bitcore?.coins(safe(address)) ?: http.get("$base/address/${safe(address)}/utxo").list.mapNotNull { coin ->
        val txid = coin["txid"].text?.takeIf { it.length == 64 && it.all { char -> char in HEX } } ?: return@mapNotNull null
        val vout = coin["vout"].long?.toInt()?.takeIf { it >= 0 } ?: return@mapNotNull null
        val value = coin["value"].long?.takeIf { it > 0 } ?: return@mapNotNull null
        LitecoinCoin(txid, vout, value, coin["status"]["confirmed"].bool)
    }

    suspend fun history(address: String): List<LitecoinEntry> = bitcore?.history(safe(address)) ?: http.get("$base/address/${safe(address)}/txs").list.mapNotNull { tx ->
        val txid = tx["txid"].text?.takeIf { it.length == 64 } ?: return@mapNotNull null
        val ins = tx["vin"].list.map { it["prevout"] }
        val outs = tx["vout"].list
        val spent = ins.filter { it["scriptpubkey_address"].text == address }.sumOf { it["value"].long ?: 0 }
        val got = outs.filter { it["scriptpubkey_address"].text == address }.sumOf { it["value"].long ?: 0 }
        val change = got - spent
        val other = if (change < 0) outs.firstNotNullOfOrNull { out -> out["scriptpubkey_address"].text?.takeIf { it != address } }
        else ins.firstNotNullOfOrNull { input -> input["scriptpubkey_address"].text?.takeIf { it != address } }
        val time = tx["status"]["block_time"].long?.takeIf { tx["status"]["confirmed"].bool }
        LitecoinEntry(txid, change, tx["fee"].long ?: 0, time, other)
    }

    suspend fun fees(): LitecoinFees {
        if (bitcore != null) return bitcore.fees()
        val answer = http.get("$base/v1/fees/recommended")
        val floor = maxOf(1, answer["minimumFee"].long ?: 1)
        val slow = maxOf(floor, answer["hourFee"].long ?: floor)
        val normal = maxOf(slow, answer["halfHourFee"].long ?: slow)
        val fast = maxOf(normal, answer["fastestFee"].long ?: normal)
        if (fast > MAX_RATE) throw IOException("Unreadable answer")
        return LitecoinFees(slow, normal, fast)
    }

    suspend fun broadcast(signed: LitecoinSigned): String {
        val trouble = try {
            val txid = bitcore?.broadcast(signed.hex) ?: http.postText("$base/tx", signed.hex).trim()
            if (txid == signed.txid) return txid
            IOException("Unexpected answer")
        } catch (failure: IOException) {
            failure
        }
        if (arrived(signed.txid)) return signed.txid
        throw trouble
    }

    private suspend fun arrived(txid: String): Boolean = try {
        if (bitcore != null) bitcore.arrived(txid) else http.get("$base/tx/$txid")["txid"].text == txid
    } catch (_: IOException) {
        false
    }

    fun explorer(txid: String): String = if (test) "https://sochain.com/tx/LTCTEST/$txid" else "https://litecoinspace.org/tx/$txid"

    private fun safe(address: String): String {
        require(address.isNotEmpty() && address.length <= 90 && address.all { it.isLetterOrDigit() && it.code < 128 })
        return address
    }

    companion object {
        private const val HEX = "0123456789abcdef"
        private const val MAX_RATE = 5_000L

        fun site(test: Boolean): String = if (test) "SoChain" else "Litecoin Space"

        fun page(address: String, test: Boolean): String = if (test) "https://sochain.com/address/LTCTEST/$address" else "https://litecoinspace.org/address/$address"
    }
}
