package app.eco.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/** A version published in the project's GitHub page. [apk] is null when it has nothing for the phone. */
data class Release(val version: String, val notes: String, val apk: String?)

fun latestReleaseUrl(repo: String) = "https://api.github.com/repos/$repo/releases/latest"
fun issuesUrl(repo: String, template: String, version: String) =
    "https://github.com/$repo/issues/new?template=$template&version=${java.net.URLEncoder.encode(version, "UTF-8")}"

/** Null when the answer is not a release of [repo]. */
fun parseRelease(json: String, repo: String): Release? {
    val r = runCatching { Json.parseToJsonElement(json) }.getOrNull()
    val version = r["tag_name"].text()?.removePrefix("v")?.takeIf { Regex("[0-9]{1,4}([.][0-9]{1,4}){0,3}").matches(it) } ?: return null
    val page = "https://github.com/$repo/releases/tag/${r["tag_name"].text()}"
    if (!r["html_url"].text().equals(page, ignoreCase = true)) return null
    val apk = page.replace("/releases/tag/", "/releases/download/") + "/Eco-$version.apk"
    val there = (r["assets"] as? JsonArray).orEmpty().any { it["browser_download_url"].text().equals(apk, ignoreCase = true) }
    return Release(version, r["body"].text().orEmpty().take(2_000).trim(), apk.takeIf { there })
}

fun isNewer(candidate: String, current: String): Boolean {
    fun parts(v: String) = v.split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(candidate); val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) (a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }).let { if (it != 0) return it > 0 }
    return false
}
