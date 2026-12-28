import SwiftUI

extension View {
    /// Primary-action treatment for buttons on the navigation layer (e.g. the
    /// Schedule buttons floating over a scrolling list). On iOS 26+ this is the
    /// prominent Liquid Glass style; before that it falls back to bordered-prominent
    /// (which itself adapts to glass when available). Reserve for *one* primary
    /// action per screen — tinting/emphasising everything destroys hierarchy.
    @ViewBuilder
    func primaryActionButtonStyle() -> some View {
        if #available(iOS 26.0, *) {
            self.buttonStyle(.glassProminent).tint(SportStyle.accentFill).controlSize(.large)
        } else {
            self.buttonStyle(.borderedProminent).tint(SportStyle.accentFill).controlSize(.large)
        }
    }
}

/// A row that stacks at accessibility text sizes, where side by side splits words.
struct AdaptiveRow<Content: View>: View {
    @Environment(\.dynamicTypeSize) private var size
    var alignment: VerticalAlignment = .firstTextBaseline
    @ViewBuilder let content: Content

    var body: some View {
        let layout = size.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
            : AnyLayout(HStackLayout(alignment: alignment, spacing: 12))
        layout { content }
    }
}
