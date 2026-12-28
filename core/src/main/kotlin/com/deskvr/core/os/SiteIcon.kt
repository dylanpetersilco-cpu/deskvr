package com.deskvr.core.os

import java.net.URI

/** Where a website keeps its icon. Pure logic, tested in SiteIconTest. */
object SiteIcon {
    /** The address most sites answer with a big square icon. */
    fun usual(url: String): List<String> = origin(url)?.let { listOf("$it/apple-touch-icon.png") } ?: emptyList()

    fun fileName(url: String): String = (url.substringAfter("://").trimEnd('/').replace(Regex("[^A-Za-z0-9.-]"), "_")).take(80) + ".img"

    /** The icons [html] names, the best for a big tile first. Only secure addresses. */
    fun inPage(html: String, url: String): List<String> = LINK.findAll(html).mapNotNull { m ->
        val tag = m.value
        val rel = attr(tag, "rel")?.lowercase()?.split(' ') ?: return@mapNotNull null
        val href = attr(tag, "href")?.replace("&amp;", "&")?.trim().orEmpty()
        val size = attr(tag, "sizes")?.lowercase()?.substringBefore('x')?.trim()?.toIntOrNull() ?: 0
        val score = when {
            rel.any { it.startsWith("apple-touch-icon") } -> 1000 + size
            "icon" in rel && size >= 96 -> size
            else -> return@mapNotNull null
        }
        if (href.isEmpty() || href.startsWith("data:") || href.substringBefore('?').endsWith(".svg")) return@mapNotNull null
        val full = try { URI(url).resolve(href).toString() } catch (_: Exception) { return@mapNotNull null }
        if (full.startsWith("https://")) score to full else null
    }.sortedByDescending { it.first }.map { it.second }.distinct().toList()

    private fun origin(url: String): String? = try { URI(url).let { if (it.scheme == "https" && !it.host.isNullOrEmpty()) "https://${it.host}" else null } } catch (_: Exception) { null }
    private fun attr(tag: String, name: String): String? =
        Regex("\\b$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
    private val LINK = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
}
