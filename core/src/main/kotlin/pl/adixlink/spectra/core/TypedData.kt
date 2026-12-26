package pl.adixlink.spectra.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.math.BigInteger

class TypedFact(val name: String, val value: String, val depth: Int)

sealed interface TypedRisk {
    class Spending(val tokens: List<String>, val spender: String?, val unlimited: Boolean, val amount: BigInteger? = null) : TypedRisk
    class Payment(val token: String, val to: String, val amount: BigInteger) : TypedRisk
    data object Selling : TypedRisk
    data object WalletControl : TypedRisk
}

class TypedData private constructor(private val types: Map<String, List<Field>>, val primary: String, private val domain: JsonObject, private val message: JsonObject) {
    private class Field(val name: String, val type: String)
    private class Unreadable : Exception()

    val app: String? = clean((domain["name"] as? JsonPrimitive)?.contentOrNull, 60)
    val contract: String? = (domain["verifyingContract"] as? JsonPrimitive)?.contentOrNull?.let { given -> Hex.read(given)?.takeIf { it.size == 20 && given.startsWith("0x") }?.let { EthereumAddress.checksum(given) } }

    val chainId: BigInteger? = domain["chainId"]?.let { number(it) }

    val digest: ByteArray = Keccak.hash(byteArrayOf(0x19, 0x01) + hash(DOMAIN, domain, 0) + if (primary == DOMAIN) ByteArray(0) else hash(primary, message, 0))

    val facts: List<TypedFact> = buildList { describe(if (primary == DOMAIN) DOMAIN else primary, if (primary == DOMAIN) domain else message, 0) }

    val cut: Boolean = facts.size >= MOST_FACTS

    val risk: TypedRisk? = risk()

    private fun hash(type: String, value: JsonObject, depth: Int): ByteArray {
        if (depth > DEEPEST) throw Unreadable()
        val fields = types[type] ?: throw Unreadable()
        return Keccak.hash(fields.fold(Keccak.hash(signature(type))) { all, field -> all + word(field.type, value[field.name] ?: throw Unreadable(), depth) })
    }

    private fun word(type: String, value: JsonElement, depth: Int): ByteArray {
        if (depth > DEEPEST || value is JsonNull) throw Unreadable()
        ARRAY.matchEntire(type)?.let { found ->
            val list = value as? JsonArray ?: throw Unreadable()
            val size = found.groupValues[2]
            if (size.isNotEmpty() && size != list.size.toString()) throw Unreadable()
            return Keccak.hash(list.fold(ByteArray(0)) { all, item -> all + word(found.groupValues[1], item, depth + 1) })
        }
        if (type in types) return hash(type, value as? JsonObject ?: throw Unreadable(), depth + 1)
        val plain = value as? JsonPrimitive ?: throw Unreadable()
        return when {
            type == "string" -> Keccak.hash(plain.takeIf { it.isString }?.content ?: throw Unreadable())
            type == "bytes" -> Keccak.hash(raw(plain))
            type == "bool" -> Abi.word(if (truth(plain)) 1 else 0)
            type == "address" -> ByteArray(12) + (raw(plain).takeIf { it.size == 20 } ?: throw Unreadable())
            FIXED.matches(type) -> {
                val size = type.removePrefix("bytes").toInt()
                (raw(plain).takeIf { it.size == size } ?: throw Unreadable()).copyOf(32)
            }
            NUMBER.matches(type) -> {
                val signed = type.startsWith("int")
                val bits = type.filter { it.isDigit() }.toInt()
                val given = number(plain) ?: throw Unreadable()
                if (if (signed) given.bitLength() >= bits else given.signum() < 0 || given.bitLength() > bits) throw Unreadable()
                Abi.word(if (given.signum() < 0) given + BigInteger.ONE.shiftLeft(256) else given)
            }
            else -> throw Unreadable()
        }
    }

    private fun signature(type: String): String {
        val found = sortedSetOf<String>()
        fun collect(name: String) {
            if (!found.add(name)) return
            types.getValue(name).map { base(it.type) }.filter { it in types }.forEach(::collect)
        }
        collect(type)
        return (listOf(type) + (found - type)).joinToString("") { name -> name + types.getValue(name).joinToString(",", "(", ")") { "${it.type} ${it.name}" } }
    }

    private fun MutableList<TypedFact>.describe(type: String, value: JsonObject, depth: Int) {
        types.getValue(type).forEach { field -> show(field.name, field.type, value.getValue(field.name), depth) }
    }

    private fun MutableList<TypedFact>.show(name: String, type: String, value: JsonElement, depth: Int) {
        if (size >= MOST_FACTS) return
        val list = ARRAY.matchEntire(type)
        when {
            list != null -> (value as JsonArray).forEachIndexed { index, item -> show("$name ${index + 1}", list.groupValues[1], item, depth) }
            type in types -> {
                add(TypedFact(label(name), "", depth))
                describe(type, value as JsonObject, depth + 1)
            }
            else -> add(TypedFact(label(name), shown(type, value as JsonPrimitive), depth))
        }
    }

    private fun label(name: String): String = clean(name, 40) ?: "?"

    private fun shown(type: String, value: JsonPrimitive): String = when {
        type == "address" -> EthereumAddress.checksum("0x" + Hex.of(raw(value)))
        type == "bool" -> if (truth(value)) "Yes" else "No"
        NUMBER.matches(type) -> number(value).toString()
        else -> value.content.map { if (it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()) '�' else it }.joinToString("").take(400)
    }

    private fun risk(): TypedRisk? {
        val names = types.keys.map { it.lowercase() }
        return when {
            primary == "Permit" || primary.startsWith("Permit") -> TypedRisk.Spending(tokens(), address(message["spender"]), amounts().any { it.bitLength() >= UNLIMITED_BITS } || flag("allowed"), amounts().singleOrNull())
            "Order" in primary || primary.startsWith("Maker") || names.any { it == "offeritem" || it == "ordercomponents" } -> TypedRisk.Selling
            primary == "SafeTx" || primary == "UserOperation" || primary == "PackedUserOperation" || primary == "Delegation" || primary == "ForwardRequest" || primary == "MetaTransaction" -> TypedRisk.WalletControl
            types.getValue(primary).any { it.name.lowercase() in SPENDERS && it.type == "address" } -> TypedRisk.Spending(tokens(), SPENDERS.firstNotNullOfOrNull { name -> message.entries.firstOrNull { it.key.lowercase() == name }?.let { address(it.value) } }, amounts().any { it.bitLength() >= UNLIMITED_BITS }, amounts().singleOrNull())
            else -> payment()
        }
    }

    private fun payment(): TypedRisk.Payment? {
        val fields = types.getValue(primary)
        fun field(names: List<String>, kind: (String) -> Boolean) = fields.firstOrNull { it.name.lowercase() in names && kind(it.type) }?.name
        val to = field(PAID) { it == "address" }?.let { address(message[it]) } ?: return null
        val amount = field(AMOUNTS, NUMBER::matches)?.let { name -> message[name]?.let { number(it) } } ?: return null
        return TypedRisk.Payment(contract ?: return null, to, amount)
    }

    private fun flag(name: String) = (message[name] as? JsonPrimitive)?.let { runCatching { truth(it) }.getOrDefault(false) } == true

    private fun address(value: JsonElement?): String? = (value as? JsonPrimitive)?.contentOrNull?.let { given -> Hex.read(given)?.takeIf { it.size == 20 && given.startsWith("0x") }?.let { EthereumAddress.checksum(given) } }

    private fun tokens(): List<String> = (gather(message, "token") + if (primary == "Permit") listOfNotNull(contract) else emptyList()).distinct()

    private fun gather(value: JsonElement, name: String): List<String> = when (value) {
        is JsonObject -> value.flatMap { (key, item) -> if (key == name) listOfNotNull(address(item)) else gather(item, name) }
        is JsonArray -> value.flatMap { gather(it, name) }
        else -> emptyList()
    }

    private fun amounts(): List<BigInteger> = amounts(message)

    private fun amounts(value: JsonElement): List<BigInteger> = when (value) {
        is JsonObject -> value.flatMap { (key, item) -> if (key == "value" || key == "amount") listOfNotNull((item as? JsonPrimitive)?.let { number(it) }) else amounts(item) }
        is JsonArray -> value.flatMap { amounts(it) }
        else -> emptyList()
    }

    companion object {
        private const val DOMAIN = "EIP712Domain"
        private const val DEEPEST = 12
        private const val MOST_FACTS = 200
        private const val UNLIMITED_BITS = 150
        private val ARRAY = Regex("(.+)\\[([0-9]*)]")
        private val FIXED = Regex("bytes([1-9]|[12][0-9]|3[0-2])")
        private val NUMBER = Regex("u?int(8|16|24|32|40|48|56|64|72|80|88|96|104|112|120|128|136|144|152|160|168|176|184|192|200|208|216|224|232|240|248|256)")
        private val NAME = Regex("[A-Za-z_$][A-Za-z0-9_$]{0,99}")
        private val PAID = listOf("to", "recipient", "receiver", "payee")
        private val AMOUNTS = listOf("value", "amount")
        private val SPENDERS = listOf("spender", "operator", "delegate", "delegatee", "manager", "authorized")

        fun read(text: String): TypedData? = try {
            (Json.parseToJsonElement(text) as? JsonObject)?.let(::read)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

        fun read(json: JsonObject): TypedData? = try {
            val types = (json["types"] as? JsonObject ?: throw Unreadable()).mapValues { (name, list) ->
                if (!NAME.matches(name)) throw Unreadable()
                (list as? JsonArray ?: throw Unreadable()).map { item ->
                    val field = item as? JsonObject ?: throw Unreadable()
                    val label = (field["name"] as? JsonPrimitive)?.contentOrNull?.takeIf(NAME::matches) ?: throw Unreadable()
                    val type = (field["type"] as? JsonPrimitive)?.contentOrNull?.takeIf { NAME.matches(base(it)) } ?: throw Unreadable()
                    Field(label, type)
                }.also { fields -> if (fields.distinctBy { it.name }.size != fields.size) throw Unreadable() }
            }
            if (types.keys.any { NUMBER.matches(it) || FIXED.matches(it) || it in setOf("string", "bytes", "bool", "address") }) throw Unreadable()
            val primary = (json["primaryType"] as? JsonPrimitive)?.contentOrNull?.takeIf { it in types } ?: throw Unreadable()
            val domain = json["domain"] as? JsonObject ?: throw Unreadable()
            val whole = if (DOMAIN in types) types else types + (DOMAIN to standard(domain))
            TypedData(whole, primary, signed(whole, DOMAIN, domain, 0), if (primary == DOMAIN) JsonObject(emptyMap()) else signed(whole, primary, json["message"] as? JsonObject ?: throw Unreadable(), 0))
        } catch (_: Unreadable) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: NoSuchElementException) {
            null
        } catch (_: ClassCastException) {
            null
        }

        private fun signed(types: Map<String, List<Field>>, type: String, value: JsonObject, depth: Int): JsonObject {
            if (depth > DEEPEST) throw Unreadable()
            return JsonObject(types.getValue(type).associate { it.name to signed(types, it.type, value[it.name] ?: throw Unreadable(), depth) })
        }

        private fun signed(types: Map<String, List<Field>>, type: String, value: JsonElement, depth: Int): JsonElement {
            val list = ARRAY.matchEntire(type)
            return when {
                depth > DEEPEST -> throw Unreadable()
                list != null -> JsonArray((value as? JsonArray ?: throw Unreadable()).map { signed(types, list.groupValues[1], it, depth + 1) })
                type in types -> signed(types, type, value as? JsonObject ?: throw Unreadable(), depth + 1)
                else -> value
            }
        }

        private fun standard(domain: JsonObject) = listOf(Field("name", "string"), Field("version", "string"), Field("chainId", "uint256"), Field("verifyingContract", "address"), Field("salt", "bytes32")).filter { it.name in domain }

        private fun base(type: String): String = type.substringBefore('[')

        private fun raw(value: JsonPrimitive): ByteArray = value.takeIf { it.isString && it.content.startsWith("0x") }?.let { Hex.read(it.content) } ?: throw Unreadable()

        private fun truth(value: JsonPrimitive): Boolean = when (value.content) {
            "true" -> true
            "false" -> false
            else -> throw Unreadable()
        }

        private fun number(value: JsonElement): BigInteger? {
            val text = (value as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.length <= 100 } ?: return null
            if (text.startsWith("0x")) return Hex.number(text)
            return try {
                if (value.isString) text.toBigIntegerOrNull() else BigDecimal(text).takeIf { it.scale() in -80..80 }?.toBigIntegerExact()
            } catch (_: ArithmeticException) {
                null
            } catch (_: NumberFormatException) {
                null
            }
        }
    }
}

object EthereumMessage {
    private val SIGN_IN = Regex("^(?:[a-zA-Z][a-zA-Z0-9+.-]*://)?([^\\s/]+) wants you to sign in with your Ethereum account:$")

    fun digest(message: ByteArray): ByteArray = Keccak.hash("\u0019Ethereum Signed Message:\n${message.size}".toByteArray() + message)

    fun sign(digest: ByteArray, privateKey: ByteArray): String {
        val made = Secp256k1.signRecoverable(digest, privateKey)
        return "0x" + Hex.of(Abi.word(made.r) + Abi.word(made.s) + byteArrayOf(if (made.odd) 28 else 27))
    }

    fun signInDomain(text: String): String? = SIGN_IN.find(text.lineSequence().first())?.groupValues?.get(1)?.lowercase()

    fun signInAddress(text: String): String? = text.lines().getOrNull(1)?.trim()?.takeIf { it.length == 42 && it.startsWith("0x") }
}
