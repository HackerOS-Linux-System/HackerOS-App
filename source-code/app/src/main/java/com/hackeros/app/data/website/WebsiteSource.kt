package com.hackeros.app.data.website

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Gives the rest of the app one stable view of the HackerOS website's content, regardless of how
 * the website is built.
 *
 * ### Why this exists
 *
 * Until the website was rewritten in HackerScript it was plain HTML/CSS/JavaScript, and the app
 * read its *data files* straight from the repository:
 *
 *     translations/files/all/<lang>.js        releases
 *     translations/hackeros-documentation.js  documentation
 *     translations/tools-docs.js              tools index
 *     translations/download-editions.js       download page
 *     articles/index.js, articles/<id>.js     articles
 *     tools-docs/<tool>.html, hacker-lang/docs.html, h-sharp/..., ...   documentation pages
 *
 * After the rewrite none of those files exist any more: every request returned HTTP 404, so every
 * fetch failed and the app fell back to its offline cache ("No connection - showing last saved
 * data") even with a perfectly working internet connection. The content did not go away - it now
 * lives inside the HackerScript sources:
 *
 *     cmd/data/<name>.hcs     structured data (releases, documentation, tools, articles, ...)
 *     cmd/pages/<path>.hcs     one file per page, with the page markup in `PAGE_BODY`
 *     cmd/logic/hsharp.hcs   the list of H# documentation sections
 *
 * [read] takes a path in the *old* layout (so the existing parsers - [WebsiteReleaseParser],
 * `DocContentParser`, `ArticleParser`, `DocHtmlConverter` ... - keep working unchanged), reads the
 * matching HackerScript source from the repository and rebuilds the old file's text from it. If a
 * path has no HackerScript counterpart (or the source doesn't exist), the old file itself is
 * requested, so a website that still publishes the legacy files keeps working too.
 *
 * Publishing a change on the website is therefore still enough for it to show up in the app - no
 * app update and no extra build step on the website side.
 */
object WebsiteSource {

    const val RAW_BASE = "https://raw.githubusercontent.com/HackerOS-Linux-System/HackerOS-Website/main/"

    /** Returns the text of a repository file, or null when it does not exist (HTTP 404). */
    fun interface RawFetcher {
        @Throws(IOException::class)
        fun get(path: String): String?
    }

    /** Result of a lookup: where the text came from is irrelevant to callers, only whether it exists. */
    private val httpFetcher = RawFetcher { path -> httpGet(RAW_BASE + path) }

    // Short-lived memory cache of raw .hcs sources: loading the articles alone touches the same
    // 130 kB data file once for the index and once per article.
    private class Cached(val at: Long, val reader: HcsReader?)

    private val readers = HashMap<String, Cached>()
    private const val READER_TTL_MS = 60_000L

    /** Drops the in-memory source cache (used by pull-to-refresh style reloads). */
    @Synchronized
    fun clearMemory() = readers.clear()

    /**
     * Reads [path] (old website layout, e.g. `translations/files/all/pl.js`) over the network.
     * Returns null if neither the HackerScript source nor the old file exists; throws
     * [IOException] when the network can't be reached, so callers can fall back to their offline
     * cache.
     */
    @Throws(IOException::class)
    fun read(path: String): String? = read(path, httpFetcher)

    /** Same as [read] with an injectable [fetcher] (used by tests). */
    @Throws(IOException::class)
    fun read(path: String, fetcher: RawFetcher): String? =
        synthesize(path, fetcher) ?: fetcher.get(path)

    // ----------------------------------------------------------------------------------------
    // path -> synthesized legacy text
    // ----------------------------------------------------------------------------------------

    private val RELEASES_RE = Regex("""translations/files/all/([A-Za-z\-]+)\.js""")
    private val HS_SECTION_RE = Regex("""h-sharp/sections-js/([A-Za-z0-9_\-]+)\.js""")
    private val ARTICLE_FILE_RE = Regex("""articles/([A-Za-z0-9_\-]+)\.js""")

    /**
     * Builds the text of the legacy file [path] from the HackerScript sources, or returns null if
     * [path] isn't something we know how to rebuild (or its source is missing / unreadable).
     */
    @Throws(IOException::class)
    fun synthesize(path: String, fetcher: RawFetcher): String? {
        RELEASES_RE.matchEntire(path)?.let { return releasesFile(it.groupValues[1], fetcher) }
        return when (path) {
            "translations/hackeros-documentation.js" -> docsFile(fetcher)
            "translations/tools-docs.js" -> assignFile("HACKEROS_TRANS_TOOLS", "data/tools_t", "trans_tools", fetcher)
            "translations/download-editions.js" ->
                assignFile("HACKEROS_DOWNLOAD_EDITIONS", "data/download_editions", "download_editions", fetcher)
            "articles/index.js" -> articlesIndexFile(fetcher)
            "h-sharp/script.js" -> hsharpScript(fetcher)
            else -> {
                HS_SECTION_RE.matchEntire(path)?.let { return hsharpSection(it.groupValues[1], fetcher) }
                if (path.startsWith("articles/")) {
                    ARTICLE_FILE_RE.matchEntire(path)?.let { return articleFile(it.groupValues[1] + ".js", fetcher) }
                }
                if (path.endsWith(".html")) return pageFile(path, fetcher)
                null
            }
        }
    }

    // ---- source access -------------------------------------------------------------------------

    @Synchronized
    private fun reader(hcsPath: String, fetcher: RawFetcher): HcsReader? {
        val now = System.currentTimeMillis()
        readers[hcsPath]?.let { if (now - it.at < READER_TTL_MS) return it.reader }
        // Network errors propagate (and are NOT cached); a 404 is remembered as "no such source".
        val text = fetcher.get("cmd/$hcsPath.hcs")
        val r = text?.let { HcsReader(it) }
        readers[hcsPath] = Cached(now, r)
        return r
    }

    private fun data(hcsPath: String, function: String, fetcher: RawFetcher): Any? =
        reader(hcsPath, fetcher)?.evaluate(function)

    @Suppress("UNCHECKED_CAST")
    private fun obj(v: Any?): Map<String, Any?>? = v as? Map<String, Any?>

    // ---- releases ------------------------------------------------------------------------------

    /**
     * `window.HACKEROS_RELEASES_ALL.<lang> = [ { version: "...", desc: "...", dates: [...], changelog: [...] }, ... ];`
     * - the exact shape [com.hackeros.app.data.parser.WebsiteReleaseParser] scans for.
     */
    private fun releasesFile(lang: String, fetcher: RawFetcher): String? {
        val root = obj(data("data/releases_t", "trans_releases", fetcher)) ?: return null
        val releases = (obj(root[lang])?.get("releases") as? List<*>) ?: return null
        val sb = StringBuilder()
        sb.append("window.HACKEROS_RELEASES_ALL = window.HACKEROS_RELEASES_ALL || {};\n")
        sb.append("window.HACKEROS_RELEASES_ALL.").append(lang).append(" = [\n")
        for (r in releases) {
            val o = obj(r) ?: continue
            sb.append("  { version: ").append(HcsReader.toJson(o["version"]))
            sb.append(", desc: ").append(HcsReader.toJson(o["desc"] ?: ""))
            sb.append(", dates: ").append(HcsReader.toJson(o["dates"] ?: emptyList<Any?>()))
            sb.append(", changelog: ").append(HcsReader.toJson(o["changelog"] ?: emptyList<Any?>()))
            sb.append(" },\n")
        }
        sb.append("];\n")
        return sb.toString()
    }

    // ---- documentation -------------------------------------------------------------------------

    /** `window.HACKEROS_TRANS_DOCS.<lang> = { pageTitle, searchPlaceholder, tabs, content, ... };` per language. */
    private fun docsFile(fetcher: RawFetcher): String? {
        val root = obj(data("data/docs_t", "trans_docs", fetcher)) ?: return null
        val sb = StringBuilder("window.HACKEROS_TRANS_DOCS = window.HACKEROS_TRANS_DOCS || {};\n")
        for ((lang, block) in root) {
            sb.append("window.HACKEROS_TRANS_DOCS.").append(lang).append(" = ")
                .append(HcsReader.toJson(block)).append(";\n")
        }
        return sb.toString()
    }

    private fun assignFile(global: String, hcsPath: String, function: String, fetcher: RawFetcher): String? {
        val v = data(hcsPath, function, fetcher) ?: return null
        return "window.$global = ${HcsReader.toJson(v)};\n"
    }

    // ---- articles ------------------------------------------------------------------------------

    private fun articlesIndexFile(fetcher: RawFetcher): String? {
        val v = data("data/articles_data", "articles_index", fetcher) ?: return null
        return "window.HACKEROS_ARTICLES_INDEX = ${HcsReader.toJson(v)};\n"
    }

    /** `articles/<id>.js` -> `window.HACKEROS_ARTICLES["<id>"] = { ...article... };` */
    private fun articleFile(file: String, fetcher: RawFetcher): String? {
        val index = obj(data("data/articles_data", "articles_index", fetcher)) ?: return null
        val entries = index["articles"] as? List<*> ?: return null
        // The index maps article id -> file name; resolve the id the same way the website does.
        val id = entries.firstNotNullOfOrNull { e ->
            val o = obj(e) ?: return@firstNotNullOfOrNull null
            val f = (o["file"] as? String) ?: "${o["id"]}.js"
            if (f == file) o["id"] as? String else null
        } ?: file.removeSuffix(".js")
        val all = obj(data("data/articles_data", "articles_all", fetcher)) ?: return null
        val article = all[id] ?: return null
        return "window.HACKEROS_ARTICLES = window.HACKEROS_ARTICLES || {};\n" +
            "window.HACKEROS_ARTICLES[${HcsReader.jsonString(id)}] = ${HcsReader.toJson(article)};\n"
    }

    // ---- H# documentation ----------------------------------------------------------------------

    /** The list of sections, in the `['sec-intro', 'intro']` pair form `DocRemote.buildHSharp` scans for. */
    private fun hsharpScript(fetcher: RawFetcher): String? {
        val r = reader("logic/hsharp", fetcher) ?: return null
        val ids = r.constant("HS_SEC_IDS") as? List<*> ?: return null
        val names = r.constant("HS_SEC_NAMES") as? List<*> ?: return null
        val sb = StringBuilder("const HS_SECTIONS = [\n")
        for (k in 0 until minOf(ids.size, names.size)) {
            sb.append("  ['").append(ids[k]).append("', '").append(names[k]).append("'],\n")
        }
        sb.append("];\n")
        return sb.toString()
    }

    /**
     * One H# section as the JS template literal the website used to ship
     * (`window.HS_SECTIONS.x = \`...\`;`); `DocRemote.buildHSharp` strips the template and
     * unescapes `\\x` sequences, so backslashes and backticks are escaped here.
     */
    private fun hsharpSection(file: String, fetcher: RawFetcher): String? {
        val sections = obj(data("data/hsharp_sections", "hsharp_sections", fetcher)) ?: return null
        val name = if (sections.containsKey(file)) file else file.replace('_', '-')
        val html = sections[name] as? String ?: return null
        val escaped = html.replace("\\", "\\\\").replace("`", "\\`")
        return "window.HS_SECTIONS = window.HS_SECTIONS || {};\nwindow.HS_SECTIONS[\"$name\"] = `$escaped`;\n"
    }

    // ---- pages ---------------------------------------------------------------------------------

    /**
     * `<dir>/<page>.html` -> `cmd/pages/<dir>/<page>.hcs`: the page markup is the `PAGE_BODY`
     * constant. Wrapped back into the minimal HTML document the old site served, with the
     * language and title taken from the page's `boot_begin("lang", "title")`.
     * Pages that are still empty stubs (`boot_begin("", "")`, no body) come back as an empty
     * document, which the app already treats as "not published yet".
     */
    private fun pageFile(htmlPath: String, fetcher: RawFetcher): String? {
        val r = reader("pages/" + htmlPath.removeSuffix(".html"), fetcher) ?: return null
        val body = r.constant("PAGE_BODY") as? String ?: return ""
        val (lang, title) = r.bootBegin() ?: ("" to "")
        return "<!DOCTYPE html>\n<html lang=\"${attr(lang)}\">\n<head>\n<meta charset=\"utf-8\">\n" +
            "<title>${escapeText(title)}</title>\n</head>\n<body>\n$body\n</body>\n</html>\n"
    }

    private fun attr(s: String) = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
    private fun escapeText(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    // ---- HTTP ----------------------------------------------------------------------------------

    @Throws(IOException::class)
    private fun httpGet(url: String): String? {
        val conn = URL("$url?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
        conn.connectTimeout = 12_000
        conn.readTimeout = 25_000
        conn.setRequestProperty("User-Agent", "HackerOS-App")
        try {
            val code = conn.responseCode
            if (code == 404) return null
            if (code !in 200..299) throw IOException("HTTP $code for $url")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
