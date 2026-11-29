import Foundation

/// iOS twin of `data/website/WebsiteSource.kt` (Android).
///
/// The website used to publish its data as plain JavaScript files (`translations/files/all/<lang>.js`,
/// `articles/index.js`, `articles/<id>.js`). Since the site was rewritten in HackerScript those files
/// no longer exist (HTTP 404), so every fetch failed and the app showed only its offline cache.
/// The data now lives in `cmd/data/<name>.hcs`. `read(_:)` takes a path in the OLD layout, reads the
/// matching HackerScript source and rebuilds the old file's text, so `ReleaseParser` and
/// `ArticleParser` keep working unchanged. If there is no HackerScript source the old file is requested.
enum WebsiteSource {

    /// Text of the old-layout file `path`; nil when it doesn't exist (HTTP 404); throws on network errors.
    static func read(_ path: String) async throws -> String? {
        if let text = try await synthesize(path) { return text }
        return try await get(path)
    }

    /// Raw repository file; nil on HTTP 404.
    static func get(_ path: String) async throws -> String? {
        guard let url = URL(string: Constants.raw + path + "?t=\(Int(Date().timeIntervalSince1970))") else {
            throw URLError(.badURL)
        }
        let (data, resp) = try await URLSession.shared.data(from: url)
        if let http = resp as? HTTPURLResponse {
            if http.statusCode == 404 { return nil }
            if !(200..<300).contains(http.statusCode) { throw URLError(.badServerResponse) }
        }
        return String(data: data, encoding: .utf8)
    }

    // MARK: - old path -> rebuilt text

    private static func synthesize(_ path: String) async throws -> String? {
        let releasesPrefix = "translations/files/all/"
        if path.hasPrefix(releasesPrefix) && path.hasSuffix(".js") {
            return try await releasesFile(String(path.dropFirst(releasesPrefix.count).dropLast(3)))
        }
        if path == "articles/index.js" { return try await articlesIndexFile() }
        if path.hasPrefix("articles/") && path.hasSuffix(".js") {
            return try await articleFile(String(path.dropFirst("articles/".count)))
        }
        return nil
    }

    /// `window.HACKEROS_RELEASES_ALL.<lang> = [ { version: "..", desc: "..", dates: [..], changelog: [..] }, ... ];`
    private static func releasesFile(_ lang: String) async throws -> String? {
        guard let r = try await SourceCache.shared.reader("data/releases_t"),
              let root = r.evaluate("trans_releases") as? [String: Any],
              let block = root[lang] as? [String: Any],
              let releases = block["releases"] as? [Any] else { return nil }
        var out = "window.HACKEROS_RELEASES_ALL = window.HACKEROS_RELEASES_ALL || {};\n"
        out += "window.HACKEROS_RELEASES_ALL.\(lang) = [\n"
        for item in releases {
            guard let o = item as? [String: Any], let version = o["version"] as? String else { continue }
            let desc = (o["desc"] as? String) ?? ""
            out += "  { version: \(jsString(version)), desc: \(jsString(desc)), "
            out += "dates: \(jsArray(o["dates"])), changelog: \(jsArray(o["changelog"])) },\n"
        }
        out += "];\n"
        return out
    }

    private static func articlesIndexFile() async throws -> String? {
        guard let r = try await SourceCache.shared.reader("data/articles_data"),
              let index = r.evaluate("articles_index"),
              let json = jsonText(index) else { return nil }
        return "window.HACKEROS_ARTICLES_INDEX = \(json);\n"
    }

    /// `articles/<id>.js` -> `window.HACKEROS_ARTICLES["<id>"] = { ...article... };`
    private static func articleFile(_ file: String) async throws -> String? {
        guard let r = try await SourceCache.shared.reader("data/articles_data"),
              let index = r.evaluate("articles_index") as? [String: Any],
              let entries = index["articles"] as? [Any],
              let all = r.evaluate("articles_all") as? [String: Any] else { return nil }
        var id = file.hasSuffix(".js") ? String(file.dropLast(3)) : file
        for e in entries {
            guard let o = e as? [String: Any], let eid = o["id"] as? String else { continue }
            let f = (o["file"] as? String) ?? "\(eid).js"
            if f == file { id = eid; break }
        }
        guard let article = all[id], let json = jsonText(article) else { return nil }
        return "window.HACKEROS_ARTICLES = window.HACKEROS_ARTICLES || {};\n"
            + "window.HACKEROS_ARTICLES[\(jsString(id))] = \(json);\n"
    }

    // MARK: - serialisation helpers

    private static func jsonText(_ value: Any) -> String? {
        guard JSONSerialization.isValidJSONObject(value),
              let data = try? JSONSerialization.data(withJSONObject: value) else { return nil }
        return String(data: data, encoding: .utf8)
    }

    private static func jsArray(_ value: Any?) -> String {
        let items = (value as? [Any]) ?? []
        let strings = items.compactMap { $0 as? String }.map { jsString($0) }
        return "[" + strings.joined(separator: ", ") + "]"
    }

    /// JSON string literal (also valid JavaScript).
    static func jsString(_ s: String) -> String {
        var out = "\""
        for u in s.unicodeScalars {
            switch u.value {
            case 0x22: out += "\\\""
            case 0x5C: out += "\\\\"
            case 0x0A: out += "\\n"
            case 0x0D: out += "\\r"
            case 0x09: out += "\\t"
            case 0x2028: out += "\\u2028"
            case 0x2029: out += "\\u2029"
            case 0..<0x20: out += String(format: "\\u%04x", u.value)
            default: out.unicodeScalars.append(u)
            }
        }
        return out + "\""
    }
}

/// Keeps parsed `.hcs` sources for a minute: the articles alone touch one 130 kB data file once for the
/// index and once per article.
private actor SourceCache {
    static let shared = SourceCache()
    private var entries: [String: (at: Date, reader: HcsReader?)] = [:]

    func reader(_ hcsPath: String) async throws -> HcsReader? {
        if let e = entries[hcsPath], Date().timeIntervalSince(e.at) < 60 { return e.reader }
        let text = try await WebsiteSource.get("cmd/" + hcsPath + ".hcs")
        let r = text.map { HcsReader($0) }
        entries[hcsPath] = (at: Date(), reader: r)
        return r
    }
}

/// Reader for the data-only subset of HackerScript used by `cmd/data/<name>.hcs`:
/// `fun name() -> Any [ end <expr> ]` with strings, numbers, true/false/null, lists, `mkobj([k, v, ...])`,
/// calls of other zero-argument functions of the same file, `+` and `!!` comments.
/// Values: `[String: Any]`, `[Any]`, `String`, `Int`, `Double`, `Bool`, `NSNull`. Unsupported input -> nil.
final class HcsReader: @unchecked Sendable {

    private struct Unsupported: Error {}

    private let b: [UInt8]
    private var functions: [String: Range<Int>] = [:]
    private var cache: [String: Any] = [:]
    private var failed = Set<String>()
    private var evaluating = Set<String>()
    private let lock = NSRecursiveLock()

    init(_ text: String) {
        b = Array(text.utf8)
        index()
    }

    /// Evaluates the zero-argument function `name`; nil when it can't be read. Thread-safe.
    func evaluate(_ name: String) -> Any? {
        lock.lock()
        defer { lock.unlock() }
        if let v = cache[name] { return v }
        if failed.contains(name) || evaluating.contains(name) { return nil }
        guard let r = functions[name] else { return nil }
        evaluating.insert(name)
        defer { evaluating.remove(name) }
        var p = Parser(reader: self, pos: r.lowerBound, limit: r.upperBound)
        do {
            p.skipBlank()
            guard p.word("end") else { throw Unsupported() }
            let v = try p.expr()
            cache[name] = v
            return v
        } catch {
            failed.insert(name)
            return nil
        }
    }

    // MARK: indexing of top-level `fun name(...) -> T [ ... ]`

    private func isIdentPart(_ c: UInt8) -> Bool {
        (c >= 48 && c <= 57) || (c >= 65 && c <= 90) || (c >= 97 && c <= 122) || c == 95
    }

    private func isIdentStart(_ c: UInt8) -> Bool {
        (c >= 65 && c <= 90) || (c >= 97 && c <= 122) || c == 95
    }

    private func skipString(_ from: Int) -> Int {
        var i = from + 1
        while i < b.count {
            if b[i] == 92 { i += 2 } else if b[i] == 34 { return i + 1 } else { i += 1 }
        }
        return b.count
    }

    private func matchBracket(_ open: Int) -> Int {
        var depth = 0
        var i = open
        while i < b.count {
            let c = b[i]
            if c == 34 { i = skipString(i); continue }
            if c == 33 && i + 1 < b.count && b[i + 1] == 33 {
                while i < b.count && b[i] != 10 { i += 1 }
                continue
            }
            if c == 91 {
                depth += 1
            } else if c == 93 {
                depth -= 1
                if depth == 0 { return i }
            }
            i += 1
        }
        return -1
    }

    private func hasWord(_ i: Int, _ w: String) -> Bool {
        let u = Array(w.utf8)
        if i + u.count > b.count { return false }
        for k in 0..<u.count where b[i + k] != u[k] { return false }
        if i + u.count < b.count && isIdentPart(b[i + u.count]) { return false }
        return i == 0 || !isIdentPart(b[i - 1])
    }

    private func index() {
        var i = 0
        let n = b.count
        while i < n {
            let c = b[i]
            if c == 34 { i = skipString(i); continue }
            if c == 33 && i + 1 < n && b[i + 1] == 33 {
                while i < n && b[i] != 10 { i += 1 }
                continue
            }
            if (i == 0 || b[i - 1] == 10) && hasWord(i, "fun") {
                var j = i + 3
                while j < n && b[j] == 32 { j += 1 }
                let nameStart = j
                while j < n && isIdentPart(b[j]) { j += 1 }
                let name = String(decoding: b[nameStart..<j], as: UTF8.self)
                var open = j
                while open < n && b[open] != 91 { open += 1 }
                if name.isEmpty || open >= n { i = j; continue }
                let close = matchBracket(open)
                if close < 0 { break }
                functions[name] = (open + 1)..<close
                i = close + 1
                continue
            }
            i += 1
        }
    }

    // MARK: expression parser

    private struct Parser {
        let reader: HcsReader
        var pos: Int
        let limit: Int

        mutating func skipBlank() {
            let b = reader.b
            while pos < limit {
                let c = b[pos]
                if c == 32 || c == 10 || c == 13 || c == 9 {
                    pos += 1
                } else if c == 33 && pos + 1 < limit && b[pos + 1] == 33 {
                    while pos < limit && b[pos] != 10 { pos += 1 }
                } else {
                    return
                }
            }
        }

        mutating func eat(_ ch: UInt8) -> Bool {
            skipBlank()
            if pos < limit && reader.b[pos] == ch { pos += 1; return true }
            return false
        }

        mutating func word(_ w: String) -> Bool {
            skipBlank()
            let u = Array(w.utf8)
            let b = reader.b
            if pos + u.count > limit { return false }
            for k in 0..<u.count where b[pos + k] != u[k] { return false }
            if pos + u.count < limit && reader.isIdentPart(b[pos + u.count]) { return false }
            pos += u.count
            return true
        }

        /// expr := term ('+' term)*
        mutating func expr() throws -> Any {
            var left = try term()
            while true {
                skipBlank()
                if pos < limit && reader.b[pos] == 43 {
                    pos += 1
                    let right = try term()
                    if let l = left as? String, let r = right as? String {
                        left = l + r
                    } else if let l = left as? Int, let r = right as? Int {
                        left = l + r
                    } else {
                        throw Unsupported()
                    }
                } else {
                    break
                }
            }
            return left
        }

        mutating func term() throws -> Any {
            skipBlank()
            guard pos < limit else { throw Unsupported() }
            let c = reader.b[pos]
            if c == 34 { return try string() }
            if c == 91 { return try list() }
            if c == 45 || (c >= 48 && c <= 57) { return try number() }
            if c == 40 {
                pos += 1
                let v = try expr()
                guard eat(41) else { throw Unsupported() }
                return v
            }
            if reader.isIdentStart(c) { return try identifier() }
            throw Unsupported()
        }

        mutating func string() throws -> String {
            let b = reader.b
            var out = [UInt8]()
            pos += 1
            while pos < limit {
                let c = b[pos]
                if c == 34 {
                    pos += 1
                    return String(decoding: out, as: UTF8.self)
                }
                if c == 92 {
                    guard pos + 1 < limit else { throw Unsupported() }
                    let e = b[pos + 1]
                    switch e {
                    case 110: out.append(10)
                    case 116: out.append(9)
                    case 114: out.append(13)
                    case 34: out.append(34)
                    case 92: out.append(92)
                    default:
                        out.append(92)
                        out.append(e)
                    }
                    pos += 2
                } else {
                    out.append(c)
                    pos += 1
                }
            }
            throw Unsupported()
        }

        mutating func number() throws -> Any {
            let b = reader.b
            let start = pos
            if b[pos] == 45 { pos += 1 }
            while pos < limit && ((b[pos] >= 48 && b[pos] <= 57) || b[pos] == 46) { pos += 1 }
            let text = String(decoding: b[start..<pos], as: UTF8.self)
            if let i = Int(text) { return i }
            if let d = Double(text) { return d }
            throw Unsupported()
        }

        mutating func list() throws -> [Any] {
            pos += 1
            var out = [Any]()
            while true {
                skipBlank()
                guard pos < limit else { throw Unsupported() }
                if reader.b[pos] == 93 { pos += 1; return out }
                out.append(try expr())
                skipBlank()
                if pos < limit && reader.b[pos] == 44 { pos += 1 }
            }
        }

        mutating func identifier() throws -> Any {
            let b = reader.b
            let start = pos
            while pos < limit && reader.isIdentPart(b[pos]) { pos += 1 }
            let name = String(decoding: b[start..<pos], as: UTF8.self)
            if name == "null" { return NSNull() }
            if name == "true" { return true }
            if name == "false" { return false }
            skipBlank()
            guard pos < limit && b[pos] == 40 else { throw Unsupported() }
            pos += 1
            if name == "mkobj" {
                var args = [Any]()
                while true {
                    skipBlank()
                    guard pos < limit else { throw Unsupported() }
                    if b[pos] == 41 { pos += 1; break }
                    args.append(try expr())
                    skipBlank()
                    if pos < limit && b[pos] == 44 { pos += 1 }
                }
                var flat: [Any] = args
                if args.count == 1, let inner = args[0] as? [Any] { flat = inner }
                guard flat.count % 2 == 0 else { throw Unsupported() }
                var map = [String: Any]()
                var k = 0
                while k < flat.count {
                    guard let key = flat[k] as? String else { throw Unsupported() }
                    map[key] = flat[k + 1]
                    k += 2
                }
                return map
            }
            guard eat(41) else { throw Unsupported() }
            guard let v = reader.evaluate(name) else { throw Unsupported() }
            return v
        }
    }
}
