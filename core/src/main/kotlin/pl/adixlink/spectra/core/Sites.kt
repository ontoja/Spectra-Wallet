package pl.adixlink.spectra.core

import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder

object Sites {
    private val domain = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+(:\\d{1,5})?([/?#].*)?$", RegexOption.IGNORE_CASE)
    private const val SEARCH = "https://duckduckgo.com/?q="
    private const val LONGEST = 2_000

    fun target(input: String): String? {
        val typed = input.trim()
        if (typed.isEmpty() || typed.length > LONGEST) return null
        if (typed.startsWith("https://", true) || typed.startsWith("http://", true)) return web(typed) ?: search(typed)
        val host = typed.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
        if (domain.matches(typed) && host.substringAfterLast('.').any { it.isLetter() }) return web("https://$typed") ?: search(typed)
        return search(typed)
    }

    fun web(url: String): String? = try {
        URI(url).takeIf { (it.scheme.equals("https", true) || it.scheme.equals("http", true)) && !it.host.isNullOrEmpty() && it.rawUserInfo == null }?.toString()
    } catch (_: URISyntaxException) {
        null
    }

    fun origin(url: String?): String? {
        val uri = try {
            URI(url ?: return null)
        } catch (_: URISyntaxException) {
            return null
        }
        if (!uri.scheme.equals("https", true) || uri.host.isNullOrEmpty() || uri.rawUserInfo != null) return null
        val port = if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
        return "https://${uri.host.lowercase()}$port"
    }

    fun host(origin: String): String = origin.substringAfter("://").substringBefore('/').substringBefore(':').removePrefix("www.")

    fun shown(url: String): String = origin(url)?.let(::host) ?: url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringBefore('\\').substringAfterLast('@').substringBefore(':')

    private fun search(typed: String) = SEARCH + URLEncoder.encode(typed, Charsets.UTF_8)
}
