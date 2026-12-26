# HackerOS App - iOS (SwiftUI)

Jetpack Compose (used by the Android app in `../source-code`) is not supported on iOS, so this
folder contains an alternative UI written in Swift + SwiftUI. It reads the same website data as
the Android app.

| Section | Source |
|---|---|
| Releases | `translations/files/all/<lang>.js` (rebuilt from `cmd/data/releases_t.hcs`) |
| Wallpapers / Gallery | GitHub contents API of `phone-wallpapers/` and `gallery/` |
| Team, Settings | local |

Notes
- iOS 16+, no third-party dependencies. The Xcode project is generated from `project.yml` (XcodeGen).
- UI language: Polish and English are translated, other languages fall back to English.
- Not ported yet: Games Store (Android APKs), native Documentation renderer, release notifications,
  themes. Setting the system wallpaper is not possible on iOS, so wallpapers are saved to Photos.
- This code was written without access to Xcode; the first `ios` workflow run is its first compile.
