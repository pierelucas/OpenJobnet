package de.pierelucas.openjobnet.api

/**
 * Hosts that may receive the Jobnet access token in the ad WebView.
 * Mirrors qb3.a in the original app: only https URLs on these domains get the header.
 */
private val TOKEN_HOSTS = listOf("jobnews.info", "job-server.net", "meinjob-kreis-kleve.de")

/** The app is https-only: an absolute http:// address is upgraded, everything else stays unchanged. */
fun upgradeToHttps(url: String): String =
    if (url.startsWith("http://", ignoreCase = true)) "https://" + url.substring(7) else url

fun isJobnetUrl(url: String): Boolean = runCatching {
    val uri = java.net.URI(url)
    val host = uri.host?.lowercase() ?: return false
    uri.scheme.equals("https", ignoreCase = true) &&
        TOKEN_HOSTS.any { host == it || host.endsWith(".$it") }
}.getOrDefault(false)
