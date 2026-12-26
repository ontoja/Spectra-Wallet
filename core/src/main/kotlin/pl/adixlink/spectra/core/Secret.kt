package pl.adixlink.spectra.core

class Secret(val entropy: ByteArray, val passphrase: String = "", val duress: Boolean = false) {
    fun words(): List<String> = Mnemonic.toWords(entropy)

    fun address(): String {
        val seed = Mnemonic.seed(words(), passphrase)
        return SolanaKeys.address(seed).also { seed.fill(0) }
    }

    fun privateKey(): ByteArray {
        val seed = Mnemonic.seed(words(), passphrase)
        return SolanaKeys.privateKey(seed).also { seed.fill(0) }
    }

    fun litecoin(test: Boolean): String {
        val seed = Mnemonic.seed(words(), passphrase)
        return LitecoinKeys.address(seed, test).also { seed.fill(0) }
    }

    fun litecoinKey(test: Boolean): ByteArray {
        val seed = Mnemonic.seed(words(), passphrase)
        return LitecoinKeys.privateKey(seed, test).also { seed.fill(0) }
    }

    fun bitcoin(test: Boolean): BitcoinAccount {
        val node = bitcoinKey(test)
        return BitcoinAccount.of(node, test).also { node.fill(0) }
    }

    fun bitcoinKey(test: Boolean): ByteArray {
        val seed = Mnemonic.seed(words(), passphrase)
        return BitcoinAccount.node(seed, test).also { seed.fill(0) }
    }

    fun ethereum(): String {
        val seed = Mnemonic.seed(words(), passphrase)
        return EthereumKeys.address(seed).also { seed.fill(0) }
    }

    fun ethereumKey(): ByteArray {
        val seed = Mnemonic.seed(words(), passphrase)
        return EthereumKeys.privateKey(seed).also { seed.fill(0) }
    }

    fun copy(passphrase: String = this.passphrase, duress: Boolean = this.duress) = Secret(entropy.copyOf(), passphrase, duress)

    fun wipe() = entropy.fill(0)

    fun encode(): ByteArray {
        val extra = passphrase.toByteArray()
        require(extra.size <= MAX_PASSPHRASE_BYTES)
        return ByteArray(SIZE).also { out ->
            out[0] = VERSION
            out[1] = if (duress) 1 else 0
            out[2] = entropy.size.toByte()
            entropy.copyInto(out, 3)
            out[35] = extra.size.toByte()
            extra.copyInto(out, 36)
        }
    }

    companion object {
        const val SIZE = 256
        const val MAX_PASSPHRASE_BYTES = 120
        private const val VERSION: Byte = 1

        fun decode(bytes: ByteArray): Secret {
            require(bytes.size == SIZE && bytes[0] == VERSION)
            val entropySize = bytes[2].toInt()
            require(entropySize == 16 || entropySize == 32)
            val extraSize = bytes[35].toInt()
            require(extraSize in 0..MAX_PASSPHRASE_BYTES)
            return Secret(
                entropy = bytes.copyOfRange(3, 3 + entropySize),
                passphrase = bytes.copyOfRange(36, 36 + extraSize).toString(Charsets.UTF_8),
                duress = bytes[1] == 1.toByte(),
            )
        }
    }
}
