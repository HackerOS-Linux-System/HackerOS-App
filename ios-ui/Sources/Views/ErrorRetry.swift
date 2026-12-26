import SwiftUI

struct ErrorRetry: View {
    let app: AppState
    let action: () -> Void
    var body: some View {
        VStack(spacing: 12) {
            Image(systemName: "wifi.slash").font(.largeTitle).foregroundStyle(.red)
            Text(app.t("error")).foregroundStyle(.secondary)
            Button(app.t("retry"), action: action).buttonStyle(.borderedProminent).tint(.red)
        }.frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}
