import AppKit
import CoreGraphics
import CoreImage
import Foundation

enum QRCodeHelper {
    /// Generates a crisp, high-resolution QR code rendered via CGContext with
    /// zero blur interpolation and a generous white quiet zone for instant scanning.
    static func generateQRImage(from string: String, size: CGFloat = 512) -> NSImage? {
        guard let data = string.data(using: .utf8),
              let filter = CIFilter(name: "CIQRCodeGenerator") else {
            return nil
        }
        filter.setValue(data, forKey: "inputMessage")
        filter.setValue("M", forKey: "inputCorrectionLevel")

        guard let outputImage = filter.outputImage else { return nil }
        let context = CIContext(options: [.useSoftwareRenderer: false])
        guard let rawCG = context.createCGImage(outputImage, from: outputImage.extent) else {
            return nil
        }

        let quietModules: CGFloat = 3.0
        let totalModules = outputImage.extent.width + (quietModules * 2)
        let modulePx = max(2, floor(size / max(1, totalModules)))
        let finalSide = Int(totalModules * modulePx)
        let inset = quietModules * modulePx
        let drawSide = outputImage.extent.width * modulePx

        guard let colorSpace = CGColorSpace(name: CGColorSpace.sRGB),
              let cgCtx = CGContext(
                  data: nil,
                  width: finalSide,
                  height: finalSide,
                  bitsPerComponent: 8,
                  bytesPerRow: 0,
                  space: colorSpace,
                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
              ) else {
            return nil
        }

        cgCtx.interpolationQuality = .none
        cgCtx.setFillColor(CGColor(red: 1, green: 1, blue: 1, alpha: 1))
        cgCtx.fill(CGRect(x: 0, y: 0, width: finalSide, height: finalSide))
        cgCtx.draw(rawCG, in: CGRect(x: inset, y: inset, width: drawSide, height: drawSide))

        guard let finalCG = cgCtx.makeImage() else { return nil }
        return NSImage(cgImage: finalCG, size: NSSize(width: finalSide, height: finalSide))
    }
}
