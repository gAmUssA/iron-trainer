import SwiftUI
import XCTest
@testable import IronTrainer

final class SportStyleTests: XCTestCase {

    private func luminance(_ color: UIColor) -> Double {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        color.getRed(&r, green: &g, blue: &b, alpha: &a)
        let c = [r, g, b].map { Double($0 <= 0.03928 ? $0 / 12.92 : pow(($0 + 0.055) / 1.055, 2.4)) }
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
    }

    func testSportColoursStandOutOnEveryPlanBackgroundInBothModes() {
        let backgrounds: [UIColor] = [.systemBackground, .secondarySystemBackground,
                                      .secondarySystemGroupedBackground]
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            for sport in ["Swim", "Bike", "Brick", "Run", "Strength", nil] {
                let fg = luminance(UIColor(SportStyle.color(for: sport)).resolvedColor(with: traits))
                for background in backgrounds {
                    let bg = luminance(background.resolvedColor(with: traits))
                    let ratio = (max(fg, bg) + 0.05) / (min(fg, bg) + 0.05)
                    XCTAssertGreaterThanOrEqual(ratio, 3, "\(sport ?? "other") in style \(style.rawValue)")
                }
            }
        }
    }

    private func ratio(_ a: Double, _ b: Double) -> Double { (max(a, b) + 0.05) / (min(a, b) + 0.05) }

    func testTextColoursAreReadableInBothModes() {
        let text = ["accent": SportStyle.accent, "muted": SportStyle.muted, "danger": SportStyle.danger,
                    "amber": SportStyle.color(forLevel: "amber"), "green": SportStyle.color(forLevel: "green")]
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            for (name, color) in text {
                for background in [UIColor.systemBackground, .secondarySystemBackground, .secondarySystemGroupedBackground] {
                    let r = ratio(luminance(UIColor(color).resolvedColor(with: traits)),
                                  luminance(background.resolvedColor(with: traits)))
                    XCTAssertGreaterThanOrEqual(r, 4.5, "\(name) in style \(style.rawValue)")
                }
            }
            let fill = luminance(UIColor(SportStyle.accentFill).resolvedColor(with: traits))
            XCTAssertGreaterThanOrEqual(ratio(fill, 1), 4.5, "white on accentFill")
        }
    }
}
