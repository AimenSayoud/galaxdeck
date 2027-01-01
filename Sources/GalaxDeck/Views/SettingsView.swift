import SwiftUI

struct SettingsView: View {
    @Bindable var viewModel: BridgeViewModel
    var isWide: Bool = false
    @State private var showPermanentTunnel = false

    var body: some View {
        if isWide {
            HStack(alignment: .top, spacing: 10) {
                qrPairingCard
                    .frame(maxWidth: .infinity)
                VStack(alignment: .leading, spacing: 10) {
                    automationCard
                    networkAndBinariesCard
                }
                .frame(maxWidth: .infinity)
            }
        } else {
            VStack(alignment: .leading, spacing: 10) {
                qrPairingCard
                automationCard
                networkAndBinariesCard
            }
        }
    }

    private var qrPairingCard: some View {
        DexCard(isHighlighted: viewModel.companionDeviceName == nil) {
                VStack(alignment: .leading, spacing: 9) {
                    HStack {
                        DexSectionHeader(title: "Android QR Pairing", icon: "qrcode")
                        if let name = viewModel.companionDeviceName {
                            let via = viewModel.companionTransport?.rawValue ?? "Wi-Fi"
                            Label("\(name) · \(via)", systemImage: "checkmark.circle.fill")
                                .font(.caption2)
                                .foregroundStyle(viewModel.companionTransport == .tunnel ? DexTheme.cyan : DexTheme.emerald)
                                .lineLimit(1)
                        } else {
                            Text("Port 47892")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.white.opacity(0.45))
                        }
                    }

                    if let qr = viewModel.pairingQRImage {
                        HStack(spacing: 12) {
                            Button {
                                viewModel.openLargePairingQR()
                            } label: {
                                ZStack(alignment: .bottomTrailing) {
                                    Image(nsImage: qr)
                                        .interpolation(.none)
                                        .resizable()
                                        .frame(width: 124, height: 124)
                                        .padding(6)
                                        .background(.white, in: RoundedRectangle(cornerRadius: 12, style: .continuous))

                                    Image(systemName: "arrow.up.left.and.arrow.down.right")
                                        .font(.system(size: 10, weight: .bold))
                                        .foregroundStyle(.white)
                                        .padding(5)
                                        .background(DexTheme.sapphire, in: Circle())
                                        .offset(x: -5, y: -5)
                                }
                            }
                            .buttonStyle(.plain)
                            .help("Click to enlarge QR code")

                            VStack(alignment: .leading, spacing: 6) {
                                Text(viewModel.companionDeviceName != nil ? "Paired & Persistent" : "Scan to Pair")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(.white)
                                Text("Remembers last scan & auto-reconnects when available.")
                                    .font(.system(size: 10))
                                    .foregroundStyle(.white.opacity(0.6))
                                    .fixedSize(horizontal: false, vertical: true)

                                Button {
                                    viewModel.openLargePairingQR()
                                } label: {
                                    Label("Enlarge QR Code", systemImage: "arrow.up.left.and.arrow.down.right")
                                        .font(.caption2.weight(.semibold))
                                        .frame(maxWidth: .infinity)
                                }
                                .buttonStyle(.borderedProminent)
                                .tint(DexTheme.sapphire)
                                .controlSize(.small)

                                HStack(spacing: 5) {
                                    Button("Copy URI") { viewModel.copyPairingURIToClipboard() }
                                        .buttonStyle(.bordered)
                                        .controlSize(.mini)
                                    Button("Refresh") { viewModel.refreshPairingQR() }
                                        .buttonStyle(.bordered)
                                        .controlSize(.mini)
                                    Button("New") { viewModel.regeneratePairingQR() }
                                        .buttonStyle(.bordered)
                                        .tint(DexTheme.amber)
                                        .controlSize(.mini)
                                        .help("Rotate token (requires re-scanning on phone)")
                                }
                            }
                        }

                        if let wss = viewModel.remoteTunnelURL {
                            HStack(spacing: 6) {
                                Image(systemName: "globe")
                                    .font(.caption2)
                                    .foregroundStyle(DexTheme.cyan)
                                Text("Cloudflare WSS included in QR")
                                    .font(.system(size: 10, weight: .medium))
                                    .foregroundStyle(DexTheme.cyan)
                                Spacer()
                                Button("Copy WSS") { viewModel.copyRemoteTunnelURL() }
                                    .buttonStyle(.bordered)
                                    .controlSize(.mini)
                                    .help(wss)
                            }
                            .padding(.horizontal, 8)
                            .padding(.vertical, 5)
                            .background(DexTheme.cyan.opacity(0.10), in: RoundedRectangle(cornerRadius: 8))
                        }
                    } else {
                        Text("Connect to Wi-Fi or enable Cloudflare Remote Link to generate QR.")
                            .font(.caption2)
                            .foregroundStyle(.white.opacity(0.55))
                    }

                    DisclosureGroup("Permanent Cloudflare Tunnel (Optional)", isExpanded: $showPermanentTunnel) {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("Leave blank for zero-setup quick tunnel (auto-restarts & updates phone). Add a named tunnel token for a permanent URL that never changes.")
                                .font(.system(size: 9.5))
                                .foregroundStyle(.white.opacity(0.55))
                            TextField("Hostname (e.g. wss://dex.yourdomain.com)", text: $viewModel.config.cloudflareNamedURL)
                                .textFieldStyle(.roundedBorder)
                                .controlSize(.small)
                                .font(.caption2)
                            SecureField("Cloudflare Tunnel Token", text: $viewModel.config.cloudflareToken)
                                .textFieldStyle(.roundedBorder)
                                .controlSize(.small)
                                .font(.caption2)
                        }
                        .padding(.top, 4)
                    }
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.white.opacity(0.75))
                }
            }
        }

    private var automationCard: some View {
        DexCard {
                VStack(alignment: .leading, spacing: 8) {
                    DexSectionHeader(title: "Automation", icon: "gearshape.2")

                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 7) {
                        DexToggleChip(title: "Auto-Reconnect", icon: "arrow.triangle.2.circlepath", isOn: $viewModel.config.autoReconnect)
                        DexToggleChip(
                            title: "Hotspot Auto",
                            icon: "wifi.circle",
                            isOn: Binding(
                                get: { viewModel.config.autoConnectOnHotspot },
                                set: { viewModel.setAutoConnectOnHotspot($0) }
                            )
                        )
                        DexToggleChip(
                            title: "At Login",
                            icon: "power.circle",
                            isOn: Binding(
                                get: { viewModel.config.launchAtLogin },
                                set: { viewModel.setLaunchAtLogin($0) }
                            )
                        )
                        DexToggleChip(title: "Notifications", icon: "bell.badge", isOn: $viewModel.config.mirrorNotifications)
                        DexToggleChip(title: "Auto 2FA", icon: "key.viewfinder", isOn: $viewModel.config.autoCopyOTP)
                        DexToggleChip(title: "Thermal Guard", icon: "thermometer.medium", isOn: $viewModel.config.autoThermalGuard)
                        DexToggleChip(title: "Bitrate Guard", icon: "speedometer", isOn: $viewModel.config.autoBitrateGuard)
                        DexToggleChip(title: "Pause Media", icon: "pause.circle", isOn: $viewModel.config.autoPauseMacMedia)
                        DexToggleChip(title: "DeX Sidebar", icon: "sidebar.left", isOn: $viewModel.config.showDockedSidebar)
                        DexToggleChip(title: "MCP Server", icon: "cpu", isOn: $viewModel.config.enableMCPServer)
                        DexToggleChip(title: "Finder WebDAV", icon: "externaldrive", isOn: $viewModel.config.enableWebDAVMount)
                        DexToggleChip(title: "Auto Profile", icon: "wand.and.stars", isOn: $viewModel.config.autoTransportProfile)
                        DexToggleChip(title: "Auto-Fit DeX", icon: "viewfinder", isOn: $viewModel.config.autoFitDexWindows)
                        DexToggleChip(title: "Auto Clip", icon: "doc.on.clipboard", isOn: $viewModel.config.autoClipboardSync)
                        DexToggleChip(title: "Image Clip", icon: "photo.on.rectangle", isOn: $viewModel.config.imageClipboardSync)
                        DexToggleChip(
                            title: "Drop Folder",
                            icon: "tray.and.arrow.up",
                            isOn: Binding(
                                get: { viewModel.config.dropFolderSync },
                                set: { viewModel.setDropFolderSync($0) }
                            )
                        )
                        DexToggleChip(
                            title: "Remote Link",
                            icon: "globe",
                            isOn: Binding(
                                get: { viewModel.isRemoteTunnelActive },
                                set: { _ in viewModel.toggleRemoteTunnel() }
                            )
                        )
                    }

                    HStack(spacing: 6) {
                        hotkeyChip("⌘⇧D", "DeX")
                        hotkeyChip("⌘⇧S", "Snap")
                        hotkeyChip("⌘⇧P", "Shield")
                        hotkeyChip("⌘⇧L", "Lock")
                    }
                    .padding(.top, 2)
                }
            }
        }

    private var networkAndBinariesCard: some View {
        DexCard {
                VStack(alignment: .leading, spacing: 8) {
                    DexSectionHeader(title: "Network & Binaries", icon: "network")

                    HStack(spacing: 8) {
                        TextField("Hotspot IP (auto: \(viewModel.detectedGatewayIP ?? "192.168.43.1"))", text: $viewModel.config.manualIP)
                            .textFieldStyle(.roundedBorder)
                            .controlSize(.small)
                        TextField(
                            "Port",
                            value: Binding(
                                get: { viewModel.config.port },
                                set: { viewModel.config.port = ConnectionRoutePlanner.clampPort($0) }
                            ),
                            format: .number.grouping(.never)
                        )
                        .textFieldStyle(.roundedBorder)
                        .controlSize(.small)
                        .frame(width: 64)
                    }

                    TextField("Tailscale / Mesh IP (optional: 100.x.x.x)", text: $viewModel.config.tailscaleIP)
                        .textFieldStyle(.roundedBorder)
                        .controlSize(.small)

                    binaryStatusRow(
                        name: "adb",
                        resolved: viewModel.resolvedAdbPath,
                        customPath: $viewModel.config.customAdbPath
                    )
                    binaryStatusRow(
                        name: "scrcpy",
                        resolved: viewModel.resolvedScrcpyPath,
                        customPath: $viewModel.config.customScrcpyPath
                    )

                    if viewModel.config.enableMCPServer {
                        HStack {
                            Label("MCP Auth Token (:47894)", systemImage: "key.fill")
                                .font(.caption)
                                .foregroundStyle(.white.opacity(0.8))
                            Spacer()
                            Button("Copy Token") {
                                viewModel.copyMCPToken()
                            }
                            .buttonStyle(.bordered)
                            .controlSize(.mini)
                        }
                        .padding(.top, 2)
                    }

                    if viewModel.config.enableWebDAVMount {
                        HStack {
                            Label("Finder WebDAV Pass (user: galaxdeck)", systemImage: "externaldrive.badge.checkmark")
                                .font(.caption)
                                .foregroundStyle(.white.opacity(0.8))
                            Spacer()
                            Button("Copy Pass") {
                                viewModel.copyWebDAVPassword()
                            }
                            .buttonStyle(.bordered)
                            .controlSize(.mini)
                        }
                        .padding(.top, 2)
                    }

                    HStack {
                        Label("Reset Stream & DeX Defaults", systemImage: "arrow.counterclockwise")
                            .font(.caption)
                            .foregroundStyle(.white.opacity(0.8))
                        Spacer()
                        Button("Reset to Optimal") {
                            viewModel.applyOneUI8OptimalPreset()
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                    }
                    .padding(.top, 2)

                    HStack {
                        Label(
                            viewModel.finderQuickActionInstalled ? "Finder Quick Action Ready" : "Finder Quick Action",
                            systemImage: viewModel.finderQuickActionInstalled ? "checkmark.circle.fill" : "bolt.square"
                        )
                        .font(.caption)
                        .foregroundStyle(viewModel.finderQuickActionInstalled ? DexTheme.emerald : .white.opacity(0.8))
                        Spacer()
                        Button(viewModel.finderQuickActionInstalled ? "Reinstall" : "Install") {
                            viewModel.installFinderQuickAction()
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                    }
                    .padding(.top, 2)
                }
            }
        }

    private func binaryStatusRow(name: String, resolved: String?, customPath: Binding<String>) -> some View {
        HStack(spacing: 6) {
            Image(systemName: resolved != nil ? "checkmark.circle.fill" : "xmark.circle.fill")
                .foregroundStyle(resolved != nil ? DexTheme.emerald : DexTheme.amber)
                .font(.caption)
            Text(name)
                .font(.caption.weight(.medium))
                .frame(width: 44, alignment: .leading)
            TextField(resolved ?? "Custom path to \(name)", text: customPath)
                .textFieldStyle(.roundedBorder)
                .controlSize(.small)
                .font(.caption2)
        }
    }

    private func hotkeyChip(_ keys: String, _ label: String) -> some View {
        HStack(spacing: 4) {
            Text(keys)
                .font(.system(size: 9, weight: .bold, design: .monospaced))
                .foregroundStyle(DexTheme.cyan)
            Text(label)
                .font(.system(size: 10, weight: .medium))
                .foregroundStyle(.white.opacity(0.75))
        }
        .padding(.horizontal, 7)
        .padding(.vertical, 3)
        .background(DexTheme.surfaceElevated, in: Capsule())
        .overlay(Capsule().stroke(DexTheme.borderSubtle, lineWidth: 1))
    }
}
