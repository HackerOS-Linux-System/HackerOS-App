package com.hackeros.app

object Constants {
    const val APP_VERSION = "0.7"

    // --- Releases -----------------------------------------------------------------------
    //
    // IMPORTANT: https://hackeros-linux-system.github.io/HackerOS-Website/releases.html renders
    // its release list from `translations/releases.js`, but that file ONLY contains empty
    // `releases: []` placeholders + UI label strings - the actual release data is merged in at
    // runtime (in the browser) from the per-language files under `translations/files/all/`
    // (e.g. `translations/files/all/pl.js` sets `window.HACKEROS_RELEASES_ALL.pl = [ ... ]`).
    //
    // Earlier versions of this app fetched `translations/releases.js` directly and tried to
    // parse a `releases:` array out of it - which is always empty in the raw file, so the app
    // never actually showed any releases even with a working connection. Fetching the
    // per-language data file directly is the real, always-populated source of truth and is
    // exactly what the website itself merges in via JS, so the app now mirrors the website 1:1.
    const val WEBSITE_RELEASES_PAGE_URL = "https://hackeros-linux-system.github.io/HackerOS-Website/releases.html"
    const val WEBSITE_RELEASES_LANG_URL_TEMPLATE =
        "https://raw.githubusercontent.com/HackerOS-Linux-System/HackerOS-Website/main/translations/files/all/%s.js"

    fun releasesUrlFor(langCode: String) =
        WEBSITE_RELEASES_LANG_URL_TEMPLATE.format(langCode)

    // --- Website data (HackerScript rewrite) ------------------------------------------------
    //
    // The website is written in HackerScript now (cmd/data/*.hcs, cmd/pages/*.hcs), so the old
    // `translations/*.js` / `articles/*.js` data files are no longer published: requesting them
    // returns HTTP 404, which is why every section used to end up on its offline cache ("No
    // connection - showing last saved data") even with a working connection.
    //
    // The paths below are still the OLD file layout on purpose: data.website.WebsiteSource takes
    // such a path, reads the matching HackerScript source from the repository and rebuilds the
    // old file's text from it, so every existing parser keeps working untouched.
    fun releasesPathFor(langCode: String) = "translations/files/all/$langCode.js"
    const val DOCUMENTATION_PATH = "translations/hackeros-documentation.js"
    const val ARTICLES_INDEX_PATH = "articles/index.js"
    fun articleFilePath(file: String) = "articles/$file"

    // Legacy/offline fallback source, used only if the website data cannot be reached at all.
    const val LEGACY_RELEASE_INFO_URL = "https://raw.githubusercontent.com/HackerOS-Linux-System/HackerOS-App/main/release-info.hacker"

    const val VERSION_CHECK_URL = "https://raw.githubusercontent.com/HackerOS-Linux-System/HackerOS-App/main/version.hacker"
    // --- Gallery ------------------------------------------------------------------------
    //
    // As of v0.5, gallery images are sourced from the official HackerOS Website repo's own
    // `gallery` folder (the same folder shown at
    // https://github.com/HackerOS-Linux-System/HackerOS-Website/tree/main/gallery), rather than
    // the App repo's separate copy - so the app's Gallery tab always mirrors the website 1:1.
    const val GALLERY_API_URL = "https://api.github.com/repos/HackerOS-Linux-System/HackerOS-Website/contents/gallery"

    // --- Documentation --------------------------------------------------------------------
    //
    // As of v0.5.2, documentation is parsed natively - no WebView. The website assembles its
    // documentation page client-side from two files: `translations/hackeros-documentation.js`
    // (per-language page metadata + structured content fields, PL/EN/DE fully translated, other
    // languages fall back to EN exactly like the website does) and `translations/doc-engine.js`
    // (the renderer, whose per-tab field layout this app's DocContentParser mirrors exactly).
    // See data/docs/JsLenientJson.kt + data/docs/DocContentParser.kt.
    const val DOCUMENTATION_JS_URL =
        "https://raw.githubusercontent.com/HackerOS-Linux-System/HackerOS-Website/main/translations/hackeros-documentation.js"

    // Kept only as an optional "open on website" escape hatch from Settings/error states.
    const val DOCUMENTATION_WEB_URL = "https://hackeros-linux-system.github.io/HackerOS-Website/hackeros-documentation.html"

    // --- App updates ----------------------------------------------------------------------
    //
    // APK download + checksum verification, mirroring the same "install on device with a live
    // progress bar" UX already used for wallpapers (see WallpapersScreen/ApkUpdater).
    fun apkUrlFor(version: String) =
        "https://github.com/HackerOS-Linux-System/HackerOS-App/releases/download/v$version/HackerOS-App-$version.apk"

    // Convention: a checksum file published alongside the APK on the GitHub Release, containing
    // just the hex SHA-256 digest. If a given release doesn't publish one, update verification
    // is skipped gracefully (see ApkUpdater) rather than blocking the update entirely.
    fun apkChecksumUrlFor(version: String) = "${apkUrlFor(version)}.sha256"

    // --- Games Store ------------------------------------------------------------------------
    //
    // Community game listings for the "Games Store" section - HackerOS-App acts as a manager
    // for community-submitted phone games, reading the shared catalog file maintained in this
    // same repository. See data/games/GamesStoreParser.kt for the expected JSON schema.
    //
    // The catalog now lives at `store/community-store.json` in this repository (it used to be
    // `games-store/community-games.json`); the old location is kept as a fallback.
    const val GAMES_STORE_JSON_URL =
        "https://raw.githubusercontent.com/HackerOS-Linux-System/HackerOS-App/main/store/community-store.json"
    const val GAMES_STORE_JSON_URL_LEGACY =
        "https://raw.githubusercontent.com/HackerOS-Linux-System/HackerOS-App/main/games-store/community-games.json"
    val GAMES_STORE_JSON_URLS = listOf(GAMES_STORE_JSON_URL, GAMES_STORE_JSON_URL_LEGACY)

    // --- Articles (v0.8) --------------------------------------------------------------------
    //
    // The website's Articles section is data-driven: `articles/index.js` lists the published
    // article ids, and each `articles/<id>.js` holds one article (strict JSON assigned to a
    // window global, so the site can load them with plain <script> tags). The app reads those
    // very same files and renders them natively - publishing a new article on the website is
    // enough for it to appear here, no app update needed. See data/articles/ArticleParser.kt.
    const val ARTICLES_BASE_URL =
        "https://raw.githubusercontent.com/HackerOS-Linux-System/HackerOS-Website/main/articles/"
    const val ARTICLES_INDEX_URL = ARTICLES_BASE_URL + "index.js"
    fun articleFileUrl(file: String) = ARTICLES_BASE_URL + file

    // Optional "open on website" escape hatch, same idea as DOCUMENTATION_WEB_URL.
    const val ARTICLES_WEB_URL = "https://hackeros-linux-system.github.io/HackerOS-Website/articles.html"

    // --- Wallpapers -----------------------------------------------------------------------
    //
    // v0.7: previously a small hardcoded list with invented names ("Cyber Grid", "Neon
    // Nights"...) that had nothing to do with the actual files. As of v0.7 this mirrors the
    // Gallery section's own approach: fetched live from the website repo's own
    // `phone-wallpapers` folder via the GitHub contents API, so whatever is actually in that
    // folder is what shows up here - added, removed, or renamed - with a display name derived
    // straight from each real filename (see MainViewModel.fetchWallpapers).
    const val WALLPAPERS_API_URL = "https://api.github.com/repos/HackerOS-Linux-System/HackerOS-Website/contents/phone-wallpapers"
}

data class WallpaperItem(
    val id: String,
    val name: String,
    val url: String
)
