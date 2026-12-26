import Foundation

/// UI strings. Polish and English are translated; every other language falls back to English.
enum L {
    private static let table: [String: [String: String]] = [
        "pl": [
            "releases": "Wydania", "wallpapers": "Tapety", "gallery": "Galeria",
            "team": "Zespół", "settings": "Opcje",
            "offline": "Brak połączenia - pokazuję ostatnio zapisane dane",
            "error": "Nie udało się pobrać danych.", "retry": "Spróbuj ponownie",
            "language": "Język", "sections": "Sekcje", "sections_desc": "Wybierz, które sekcje mają być widoczne",
            "docs": "Dokumentacja (strona www)", "source": "Kod źródłowy", "version": "Wersja",
            "save": "Zapisz w Zdjęciach", "saved": "Zapisano w Zdjęciach", "contact": "Kontakt",
            "contact_desc": "Pytania, pomysły albo znalazłeś błąd? Napisz do nas.",
            "role_founder": "Założyciel HackerOS", "role_wallpapers": "Główny twórca tapet", "empty": "Brak elementów",
        ],
        "en": [
            "releases": "Releases", "wallpapers": "Wallpapers", "gallery": "Gallery",
            "team": "Team", "settings": "Settings",
            "offline": "No connection - showing last saved data",
            "error": "Couldn't load data.", "retry": "Retry",
            "language": "Language", "sections": "Sections", "sections_desc": "Choose which sections are shown",
            "docs": "Documentation (website)", "source": "Source code", "version": "Version",
            "save": "Save to Photos", "saved": "Saved to Photos", "contact": "Contact",
            "contact_desc": "Questions, ideas, or found a bug? Reach out.",
            "role_founder": "Founder of HackerOS", "role_wallpapers": "Lead wallpaper artist", "empty": "Nothing here yet",
        ],
    ]
    static func t(_ key: String, _ lang: Language) -> String {
        table[lang.rawValue]?[key] ?? table["en"]?[key] ?? key
    }
}
