package pl.adixlink.spectra.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

class FakeHttp(private val answer: (method: String, params: JsonElement?) -> String) : Http {
    val calls = mutableListOf<String>()

    override suspend fun get(url: String): JsonElement = error(url)

    override suspend fun post(url: String, body: String): JsonElement {
        val request = Json.parseToJsonElement(body)
        val method = checkNotNull(request["method"].text)
        calls += method
        return Json.parseToJsonElement("""{"jsonrpc":"2.0","id":1,${answer(method, request["params"])}}""")
    }
}
