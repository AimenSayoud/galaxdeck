import Foundation

enum ConnectionRouteKind: String, Sendable {
    case usb = "USB Cable"
    case companionPeer = "Phone Wi-Fi"
    case manualIP = "Manual IP"
    case hotspotGateway = "Hotspot Gateway"
    case lastKnownIP = "Last Known IP"
    case mdnsADB = "Wireless Debug"
    case tailscale = "Tailscale Mesh"

    var icon: String {
        switch self {
        case .usb: return "cable.connector"
        case .companionPeer: return "iphone.radiowaves.left.and.right"
        case .manualIP: return "slider.horizontal.3"
        case .hotspotGateway: return "personalhotspot"
        case .lastKnownIP: return "clock.arrow.circlepath"
        case .mdnsADB: return "dot.radiowaves.left.and.right"
        case .tailscale: return "network"
        }
    }

    var priorityBonus: Int {
        switch self {
        case .usb: return 100
        case .companionPeer: return 75
        case .hotspotGateway: return 65
        case .manualIP: return 60
        case .mdnsADB: return 55
        case .lastKnownIP: return 45
        case .tailscale: return 30
        }
    }
}

enum ConnectionRouteState: Equatable, Sendable {
    case ready
    case active
    case refused
    case unauthorized
    case unreachable
    case probing

    var label: String {
        switch self {
        case .active: return "Active"
        case .ready: return "Ready"
        case .refused: return "ADB Off"
        case .unauthorized: return "Authorize"
        case .unreachable: return "Offline"
        case .probing: return "Probing"
        }
    }
}

struct ConnectionRouteStatus: Identifiable, Equatable, Sendable {
    var id: String { endpoint }
    let kind: ConnectionRouteKind
    let ip: String
    let port: Int
    let state: ConnectionRouteState
    let rttMs: Int?
    let score: Int
    let detail: String?

    var endpoint: String {
        kind == .usb ? ip : "\(ip):\(port)"
    }
}

enum ConnectionRoutePlanner {
    static func discoverAndRank(
        adbService: ADBService,
        adbBinary: String?,
        config: SessionConfig,
        activeSerial: String?,
        companionPeerIP: String?,
        detectedGatewayIP: String?,
        connectedDevices: [ADBDevice]
    ) async -> [ConnectionRouteStatus] {
        var results: [ConnectionRouteStatus] = []

        // 1. USB wired devices (always highest score — zero wireless jitter, max bandwidth)
        for dev in connectedDevices where !dev.isWireless {
            let state: ConnectionRouteState = if dev.serial == activeSerial {
                .active
            } else if dev.isReady {
                .ready
            } else if dev.state == "unauthorized" {
                .unauthorized
            } else {
                .unreachable
            }
            let score = (state == .ready || state == .active) ? 200 : 10
            results.append(
                ConnectionRouteStatus(
                    kind: .usb,
                    ip: dev.serial,
                    port: 0,
                    state: state,
                    rttMs: state == .ready || state == .active ? 1 : nil,
                    score: score,
                    detail: dev.model ?? dev.state
                )
            )
        }

        // 2. Gather deduplicated network candidates preserving highest-priority label
        let port = clampPort(config.port)
        var candidates: [(kind: ConnectionRouteKind, ip: String, port: Int)] = []
        var seenEndpoints: Set<String> = []

        func add(_ kind: ConnectionRouteKind, ip: String?, port: Int) {
            guard let raw = ip?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !raw.isEmpty,
                  isValidHost(raw) else { return }
            let key = "\(raw):\(port)"
            guard seenEndpoints.insert(key).inserted else { return }
            candidates.append((kind, raw, port))
        }

        add(.companionPeer, ip: companionPeerIP, port: port)
        add(.manualIP, ip: config.manualIP, port: port)
        add(.hotspotGateway, ip: detectedGatewayIP, port: port)
        add(.lastKnownIP, ip: config.lastConnectedHotspotIP, port: port)
        add(.tailscale, ip: config.tailscaleIP, port: port)

        if let adbBinary {
            let mdns = await adbService.discoverMDNSWirelessADB(adbBinary: adbBinary)
            for item in mdns {
                add(.mdnsADB, ip: item.ip, port: item.port)
            }
        }

        // 3. Probe all network candidates concurrently with strict 900ms timeout
        let probed: [ConnectionRouteStatus] = await withTaskGroup(of: ConnectionRouteStatus.self) { group in
            for cand in candidates {
                group.addTask {
                    let isCurrentlyActive = (activeSerial == "\(cand.ip):\(cand.port)")
                    let probe = await adbService.probeTCPPort(ip: cand.ip, port: cand.port, timeoutMs: 900)
                    switch probe {
                    case .open(let rtt):
                        let latencyPenalty = min(rtt / 2, 40)
                        let score = cand.kind.priorityBonus + 60 - latencyPenalty
                        return ConnectionRouteStatus(
                            kind: cand.kind,
                            ip: cand.ip,
                            port: cand.port,
                            state: isCurrentlyActive ? .active : .ready,
                            rttMs: rtt,
                            score: score,
                            detail: isCurrentlyActive ? "Currently connected" : "Port open"
                        )
                    case .refused:
                        return ConnectionRouteStatus(
                            kind: cand.kind,
                            ip: cand.ip,
                            port: cand.port,
                            state: .refused,
                            rttMs: nil,
                            score: 20,
                            detail: "Host alive, wireless ADB off"
                        )
                    case .unreachable:
                        return ConnectionRouteStatus(
                            kind: cand.kind,
                            ip: cand.ip,
                            port: cand.port,
                            state: isCurrentlyActive ? .active : .unreachable,
                            rttMs: nil,
                            score: isCurrentlyActive ? 10 : 0,
                            detail: "No response"
                        )
                    }
                }
            }
            var collected: [ConnectionRouteStatus] = []
            for await item in group {
                collected.append(item)
            }
            return collected
        }

        results.append(contentsOf: probed)
        return results.sorted {
            if $0.score != $1.score { return $0.score > $1.score }
            return ($0.rttMs ?? 9999) < ($1.rttMs ?? 9999)
        }
    }

    static func clampPort(_ port: Int) -> Int {
        min(max(port, 1), 65535)
    }

    static func isValidHost(_ value: String) -> Bool {
        guard !value.isEmpty, value.count <= 253 else { return false }
        return value.unicodeScalars.allSatisfy {
            CharacterSet.alphanumerics.contains($0) || $0 == "." || $0 == "-"
        }
    }
}
