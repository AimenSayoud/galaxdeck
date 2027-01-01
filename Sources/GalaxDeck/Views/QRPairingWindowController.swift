import AppKit
import SwiftUI

@MainActor
final class QRPairingWindowController {
    private var window: NSWindow?

    func show(viewModel: BridgeViewModel) {
        viewModel.refreshPairingQR()

        if let existing = window {
            existing.makeKeyAndOrderFront(nil)
            NSApp.activate(ignoringOtherApps: true)
            return
        }

        let content = QRPairingWindowView(viewModel: viewModel)
        let hosting = NSHostingView(rootView: content)
        let win = NSWindow(
            contentRect: NSRect(x: 0, y: 0, width: 460, height: 610),
            styleMask: [.titled, .closable, .resizable, .fullSizeContentView],
            backing: .buffered,
            defer: false
        )
        win.title = "GalaxDeck — Pair Android Phone"
        win.titlebarAppearsTransparent = true
        win.isMovableByWindowBackground = true
        win.backgroundColor = NSColor(red: 0.024, green: 0.039, blue: 0.075, alpha: 1.0)
        win.minSize = NSSize(width: 400, height: 520)
        win.isReleasedWhenClosed = false
        win.center()
        win.contentView = hosting
        win.level = .floating
        win.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
        window = win
    }

    func setExpanded(_ expanded: Bool) {
        guard let win = window, let screen = win.screen ?? NSScreen.main else { return }
        let targetSize = expanded ? NSSize(width: 600, height: 730) : NSSize(width: 460, height: 610)
        let visible = screen.visibleFrame
        let clampedW = min(targetSize.width, visible.width - 40)
        let clampedH = min(targetSize.height, visible.height - 40)
        let newOrigin = NSPoint(
            x: visible.midX - clampedW / 2,
            y: visible.midY - clampedH / 2
        )
        NSAnimationContext.runAnimationGroup { ctx in
            ctx.duration = 0.2
            win.animator().setFrame(NSRect(origin: newOrigin, size: NSSize(width: clampedW, height: clampedH)), display: true)
        }
    }

    func close() {
        window?.close()
        window = nil
    }
}

private struct QRPairingWindowView: View {
    @Bindable var viewModel: BridgeViewModel
    @State private var isXL = false

    private var qrSide: CGFloat { isXL ? 420 : 300 }

    var body: some View {
        VStack(spacing: 16) {
            // Header
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Pair Android Companion")
                        .font(.system(size: 18, weight: .bold))
                        .foregroundStyle(.white)
                    Text("Scan once — remembers code & auto-reconnects over Wi-Fi or Cloudflare")
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.65))
                }
                Spacer()
                Button {
                    isXL.toggle()
                    viewModel.setLargeQRSize(expanded: isXL)
                } label: {
                    Label(isXL ? "Compact" : "XL Size", systemImage: isXL ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right")
                        .font(.caption.weight(.semibold))
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
            }

            // Live connection status banner
            HStack(spacing: 8) {
                if let name = viewModel.companionDeviceName {
                    Circle()
                        .fill(viewModel.companionTransport == .tunnel ? DexTheme.cyan : DexTheme.emerald)
                        .frame(width: 9, height: 9)
                    Text("Connected: \(name) via \(viewModel.companionTransport?.rawValue ?? "Wi-Fi")")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(viewModel.companionTransport == .tunnel ? DexTheme.cyan : DexTheme.emerald)
                } else {
                    ProgressView().controlSize(.mini)
                    Text("Waiting for phone to scan…")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.white.opacity(0.8))
                }
                Spacer()
                if let wss = viewModel.remoteTunnelURL {
                    Label("Cloudflare Ready", systemImage: "globe")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(DexTheme.cyan)
                        .help(wss)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(DexTheme.surface, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(DexTheme.border, lineWidth: 1))

            // High-contrast QR stage
            ZStack {
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .fill(.white)
                    .shadow(color: DexTheme.cyan.opacity(0.22), radius: 22, x: 0, y: 6)

                if let qr = viewModel.pairingQRImage {
                    Image(nsImage: qr)
                        .interpolation(.none)
                        .resizable()
                        .aspectRatio(contentMode: .fit)
                        .padding(16)
                } else {
                    VStack(spacing: 8) {
                        Image(systemName: "wifi.slash")
                            .font(.largeTitle)
                            .foregroundStyle(.gray)
                        Text("Connect to Wi-Fi or enable Cloudflare Link")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .padding(24)
                }
            }
            .frame(width: qrSide, height: qrSide)

            // Endpoint pills
            HStack(spacing: 8) {
                if let localIP = CompanionServerService.localWiFiIPv4() {
                    DexMetricPill(icon: "wifi", value: "\(localIP):\(CompanionServerService.port)", color: DexTheme.emerald)
                }
                if let wss = viewModel.remoteTunnelURL {
                    let host = wss.replacingOccurrences(of: "wss://", with: "").split(separator: "/").first.map(String.init) ?? "cloudflare"
                    DexMetricPill(icon: "globe", value: host, color: DexTheme.cyan)
                }
            }

            // Action buttons
            HStack(spacing: 8) {
                Button {
                    viewModel.refreshPairingQR()
                } label: {
                    Label("Refresh", systemImage: "arrow.clockwise")
                }
                .buttonStyle(.bordered)
                .controlSize(.regular)

                Button {
                    viewModel.copyPairingURIToClipboard()
                } label: {
                    Label("Copy URI", systemImage: "doc.on.doc")
                }
                .buttonStyle(.bordered)
                .controlSize(.regular)

                if viewModel.remoteTunnelURL != nil {
                    Button {
                        viewModel.copyRemoteTunnelURL()
                    } label: {
                        Label("Copy WSS", systemImage: "globe")
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.regular)
                }

                Spacer()

                Button {
                    viewModel.regeneratePairingQR()
                } label: {
                    Label("New Token", systemImage: "key.fill")
                }
                .buttonStyle(.bordered)
                .tint(DexTheme.amber)
                .controlSize(.regular)
            }

            Text("Tip: Only click \"New Token\" if you want to unpair existing devices. Keep the same token so your phone automatically reconnects after sleep or switching Wi-Fi/5G.")
                .font(.system(size: 10.5))
                .foregroundStyle(.white.opacity(0.55))
                .multilineTextAlignment(.center)
                .padding(.horizontal, 6)
        }
        .padding(22)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(DexTheme.canvas)
        .preferredColorScheme(.dark)
        .animation(.snappy(duration: 0.2), value: isXL)
    }
}
