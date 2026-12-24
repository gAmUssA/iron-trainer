import SwiftUI

/// Single source of truth for sport colors + icons, shared by the app and the
/// widget extension. Colors match the web app's chart palette; plain literals
/// (no asset catalog) so both targets compile them without duplication.
enum SportStyle {
    /// Brand accent (web --accent #ff5d3b) — the one tint for primary actions.
    static let accent = Color(red: 1.0, green: 0.365, blue: 0.231)

    static func color(for sport: String?) -> Color {
        switch sport {
        case "Swim": return adaptive(light: 0x0369A1, dark: 0x38BDF8)
        case "Bike", "Brick": return adaptive(light: 0xA34A07, dark: 0xFFB454)
        case "Run": return adaptive(light: 0x15803D, dark: 0x4ADE80)
        case "Strength": return adaptive(light: 0x7E22CE, dark: 0xC084FC)
        default: return adaptive(light: 0x5B6270, dark: 0x9BA3AF)
        }
    }

    private static func adaptive(light: Int, dark: Int) -> Color {
        Color(uiColor: UIColor { traits in
            let hex = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: CGFloat(hex >> 16 & 0xFF) / 255, green: CGFloat(hex >> 8 & 0xFF) / 255,
                           blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
        })
    }

    static func icon(for sport: String?) -> String {
        switch sport {
        case "Swim": return "figure.pool.swim"
        case "Bike", "Brick": return "figure.outdoor.cycle"
        case "Run": return "figure.run"
        case "Strength": return "figure.strengthtraining.traditional"
        default: return "figure.mixed.cardio"
        }
    }
}
