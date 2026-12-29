import SwiftUI
import XCTest
@testable import IronTrainer

final class SportStyleTests: XCTestCase {

    private struct RGB {
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0

        init(_ color: UIColor) {
            XCTAssertTrue(color.getRed(&red, green: &green, blue: &blue, alpha: nil))
        }
    }

    private let backgrounds: [UIColor] = [.systemBackground, .secondarySystemBackground,
                                           .secondarySystemGroupedBackground]

    private func luminance(_ color: UIColor) -> Double {
        let channels = RGB(color)
        func linear(_ channel: CGFloat) -> Double {
            let value = Double(channel)
            if value <= 0.03928 { return value / 12.92 }
            return pow((value + 0.055) / 1.055, 2.4)
        }
        let red = 0.2126 * linear(channels.red)
        let green = 0.7152 * linear(channels.green)
        return red + green + 0.0722 * linear(channels.blue)
    }

    func testSportColoursStandOutOnEveryPlanBackgroundInBothModes() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            for sport in ["Swim", "Bike", "Brick", "Run", "Strength", nil] {
                let foreground = luminance(UIColor(SportStyle.color(for: sport)).resolvedColor(with: traits))
                for background in backgrounds {
                    let backgroundLuminance = luminance(background.resolvedColor(with: traits))
                    let contrast = ratio(foreground, backgroundLuminance)
                    XCTAssertGreaterThanOrEqual(contrast, 3, "\(sport ?? "other") in style \(style.rawValue)")
                }
            }
        }
    }

    private func blend(_ top: UIColor, over base: UIColor, alpha: CGFloat) -> UIColor {
        let foreground = RGB(top), background = RGB(base)
        func mix(_ upper: CGFloat, _ lower: CGFloat) -> CGFloat {
            upper * alpha + lower * (1 - alpha)
        }
        return UIColor(red: mix(foreground.red, background.red),
                       green: mix(foreground.green, background.green),
                       blue: mix(foreground.blue, background.blue), alpha: 1)
    }

    private func ratio(_ first: Double, _ second: Double) -> Double {
        (max(first, second) + 0.05) / (min(first, second) + 0.05)
    }

    func testTextColoursAreReadableInBothModes() {
        let text = ["accent": SportStyle.accent, "muted": SportStyle.muted, "danger": SportStyle.danger,
                    "amber": SportStyle.color(forLevel: "amber"), "green": SportStyle.color(forLevel: "green")]
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            for (name, color) in text {
                for background in backgrounds {
                    let foreground = UIColor(color).resolvedColor(with: traits)
                    let contrast = ratio(luminance(foreground), luminance(background.resolvedColor(with: traits)))
                    XCTAssertGreaterThanOrEqual(contrast, 4.5, "\(name) in style \(style.rawValue)")
                }
            }
            for level in ["red", "amber", "green"] {
                let tint = UIColor(SportStyle.color(forLevel: level)).resolvedColor(with: traits)
                let card = UIColor.secondarySystemBackground.resolvedColor(with: traits)
                let contrast = ratio(luminance(tint), luminance(blend(tint, over: card, alpha: 0.10)))
                XCTAssertGreaterThanOrEqual(contrast, 4.5, "\(level) readiness label in style \(style.rawValue)")
            }
            let fill = luminance(UIColor(SportStyle.accentFill).resolvedColor(with: traits))
            XCTAssertGreaterThanOrEqual(ratio(fill, 1), 4.5, "white on accentFill")
        }
    }
}
