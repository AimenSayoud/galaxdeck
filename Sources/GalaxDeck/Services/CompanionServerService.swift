import Darwin
import Foundation
import Network
import Security

enum CompanionTransport: String, Sendable {
    case wifi = "Wi-Fi"
    case tunnel = "Cloudflare"
    case usb = "USB"
}

enum CompanionIncomingEvent: Sendable {
    case connected(deviceName: String, model: String, transport: CompanionTransport, peerIP: String?)
    case disconnected
    case rejected(reason: String)
    case telemetry(battery: Int, charging: Bool, tempC: Double)
    case notification(appName: String, title: String, text: String, otpCode: String?, key: String)
    case sharePayload(kind: String, content: String, title: String?)
    case macCommand(command: String, argument: String?)
    case nowPlaying(title: String, artist: String, source: String, isPlaying: Bool)
    case transferProgress(id: String, fileName: String, direction: String, bytesDone: Int64, totalBytes: Int64, speedBps: Int64, state: String, error: String?)
    case fileOfferAck(offerId: String, status: String, savedPath: String?, error: String?)
    case networkIPChanged(localIP: String?)
}

final class CompanionServerService: @unchecked Sendable {
    static let port: UInt16 = 47892
    private static let tokenDefaultsKey = "GalaxDeck.CompanionPairingToken.v1"

    private let queue = DispatchQueue(label: "com.aymen.galaxdeck.companion-server")
    private var listener: NWListener?
    private var pathMonitor: NWPathMonitor?
    private var lastAdvertisedLocalIP: String?
    private var activeConnection: NWConnection?
    private var activeTransport: CompanionTransport?
    private var pendingDisconnectWorkItem: DispatchWorkItem?
    private var heartbeatTimer: DispatchSourceTimer?
    private var lastSeenAt: Date = .distantPast
    private var isAuthenticated = false
    private var shouldRunListener = false
    private(set) var pairingToken: String
    var currentTunnelURLProvider: (@Sendable () -> String?)?
    var onEvent: (@Sendable (CompanionIncomingEvent) -> Void)?

    init() {
        if let saved = UserDefaults.standard.string(forKey: Self.tokenDefaultsKey), !saved.isEmpty {
            self.pairingToken = saved
        } else {
            let fresh = Self.generateRandomToken()
            UserDefaults.standard.set(fresh, forKey: Self.tokenDefaultsKey)
            self.pairingToken = fresh
        }
    }

    func regenerateToken() -> String {
        let fresh = Self.generateRandomToken()
        UserDefaults.standard.set(fresh, forKey: Self.tokenDefaultsKey)
        pairingToken = fresh
        queue.async { [weak self] in
            guard let self else { return }
            self.stopHeartbeat()
            self.pendingDisconnectWorkItem?.cancel()
            self.pendingDisconnectWorkItem = nil
            self.activeConnection?.cancel()
            self.activeConnection = nil
            self.activeTransport = nil
            self.isAuthenticated = false
        }
        return fresh
    }

    func start() {
        queue.async { [weak self] in
            guard let self else { return }
            self.shouldRunListener = true
            self.startListenerIfNeeded()
            self.startPathMonitorIfNeeded()
        }
    }

    func stop() {
        queue.async { [weak self] in
            guard let self else { return }
            self.shouldRunListener = false
            self.stopHeartbeat()
            self.pendingDisconnectWorkItem?.cancel()
            self.pendingDisconnectWorkItem = nil
            self.activeConnection?.cancel()
            self.activeConnection = nil
            self.activeTransport = nil
            self.pathMonitor?.cancel()
            self.pathMonitor = nil
            self.listener?.cancel()
            self.listener = nil
            self.isAuthenticated = false
        }
    }

    private func startListenerIfNeeded() {
        guard shouldRunListener, listener == nil else { return }

        let wsOptions = NWProtocolWebSocket.Options()
        wsOptions.autoReplyPing = true

        let parameters = NWParameters.tcp
        parameters.allowLocalEndpointReuse = true
        if let tcp = parameters.defaultProtocolStack.transportProtocol as? NWProtocolTCP.Options {
            tcp.noDelay = true
        }
        parameters.defaultProtocolStack.applicationProtocols.insert(wsOptions, at: 0)

        guard let nwPort = NWEndpoint.Port(rawValue: Self.port),
              let newListener = try? NWListener(using: parameters, on: nwPort) else {
            return
        }

        let hostName = Host.current().localizedName ?? "MacBook"
        newListener.service = NWListener.Service(name: hostName, type: "_galaxdeck._tcp")

        newListener.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            if case .failed = state {
                self.listener?.cancel()
                self.listener = nil
                guard self.shouldRunListener else { return }
                self.queue.asyncAfter(deadline: .now() + 2.0) { [weak self] in
                    self?.startListenerIfNeeded()
                }
            }
        }

        newListener.newConnectionHandler = { [weak self] connection in
            self?.handleNewConnection(connection)
        }

        newListener.start(queue: queue)
        listener = newListener
        lastAdvertisedLocalIP = Self.localWiFiIPv4()
    }

    private func startPathMonitorIfNeeded() {
        guard pathMonitor == nil else { return }
        let monitor = NWPathMonitor()
        monitor.pathUpdateHandler = { [weak self] _ in
            guard let self else { return }
            let ip = Self.localWiFiIPv4()
            if ip != self.lastAdvertisedLocalIP {
                self.lastAdvertisedLocalIP = ip
                self.onEvent?(.networkIPChanged(localIP: ip))
                if self.isAuthenticated {
                    self.sendTunnelUpdate(tunnelURL: self.currentTunnelURLProvider?(), localIP: ip)
                }
            }
        }
        monitor.start(queue: queue)
        pathMonitor = monitor
    }

    private func startHeartbeat() {
        stopHeartbeat()
        lastSeenAt = Date()
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now() + 5.0, repeating: 5.0)
        timer.setEventHandler { [weak self] in
            guard let self, self.isAuthenticated, let connection = self.activeConnection else { return }
            let timeout: TimeInterval = (self.activeTransport == .tunnel) ? 24.0 : 14.0
            if Date().timeIntervalSince(self.lastSeenAt) > timeout {
                self.stopHeartbeat()
                self.activeConnection = nil
                self.activeTransport = nil
                self.isAuthenticated = false
                connection.cancel()
                self.onEvent?(.disconnected)
                return
            }
            let metadata = NWProtocolWebSocket.Metadata(opcode: .ping)
            let context = NWConnection.ContentContext(identifier: "ws-ping", metadata: [metadata])
            connection.send(content: Data(), contentContext: context, isComplete: true, completion: .contentProcessed { _ in })
        }
        timer.resume()
        heartbeatTimer = timer
    }

    private func stopHeartbeat() {
        heartbeatTimer?.cancel()
        heartbeatTimer = nil
    }

    func sendNotificationAction(key: String, action: String, replyText: String? = nil) {
        var payload: [String: Any] = [
            "type": "notification_action",
            "key": key,
            "action": action
        ]
        if let replyText {
            payload["replyText"] = replyText
        }
        sendJSONObject(payload)
    }

    func sendSharePayload(kind: String, content: String) {
        sendJSONObject([
            "type": "share_payload",
            "kind": kind,
            "content": content
        ])
    }

    func sendNowPlaying(title: String, artist: String, source: String, isPlaying: Bool) {
        sendJSONObject([
            "type": "now_playing",
            "title": title,
            "artist": artist,
            "source": source,
            "isPlaying": isPlaying
        ])
    }

    func sendMacTelemetry(_ snapshot: MacTelemetrySnapshot) {
        sendJSONObject([
            "type": "mac_telemetry",
            "cpuPercent": snapshot.cpuPercent,
            "ramPercent": snapshot.ramPercent,
            "ramUsedGb": snapshot.ramUsedGb,
            "ramTotalGb": snapshot.ramTotalGb,
            "batteryPercent": snapshot.batteryPercent,
            "isCharging": snapshot.isCharging,
            "activeDisplay": snapshot.activeDisplay
        ])
    }

    func sendTunnelUpdate(tunnelURL: String?, localIP: String? = nil) {
        var payload: [String: Any] = ["type": "tunnel_update"]
        if let tunnelURL, !tunnelURL.isEmpty {
            payload["tunnelUrl"] = tunnelURL
        }
        let resolvedIP = localIP ?? Self.localWiFiIPv4()
        if let resolvedIP, !resolvedIP.isEmpty {
            payload["localIP"] = resolvedIP
        }
        guard payload.count > 1 else { return }
        sendJSONObject(payload)
    }

    func sendFileReceived(name: String, remotePath: String, isDirectory: Bool) {
        sendJSONObject([
            "type": "file_received",
            "name": name,
            "remotePath": remotePath,
            "isDirectory": isDirectory,
            "timestampMs": Int64(Date().timeIntervalSince1970 * 1000)
        ])
    }

    /// Tells the phone a file is ready; the phone pulls it from BinaryDropServer (no ADB).
    func sendFileOffer(
        offerId: String,
        name: String,
        size: Int64,
        mimeType: String,
        batchId: String? = nil,
        batchIndex: Int = 1,
        batchCount: Int = 1
    ) {
        var payload: [String: Any] = [
            "type": "file_offer",
            "offerId": offerId,
            "name": name,
            "size": size,
            "mimeType": mimeType,
            "batchIndex": batchIndex,
            "batchCount": batchCount
        ]
        if let batchId { payload["batchId"] = batchId }
        sendJSONObject(payload)
    }

    /// Tells the phone to start/stop pulling Mac system audio from AudioBridgeServer (no ADB).
    func sendMacAudioStream(enabled: Bool, port: UInt16 = AudioProto.port) {
        sendJSONObject([
            "type": "mac_audio_stream",
            "enabled": enabled,
            "port": Int(port)
        ])
    }

    private func sendJSONObject(_ object: [String: Any], on targetConnection: NWConnection? = nil) {
        guard let data = try? JSONSerialization.data(withJSONObject: object) else { return }
        queue.async { [weak self] in
            guard let self else { return }
            let conn = targetConnection ?? (self.isAuthenticated ? self.activeConnection : nil)
            guard let conn else { return }
            let metadata = NWProtocolWebSocket.Metadata(opcode: .text)
            let context = NWConnection.ContentContext(identifier: "ws-text", metadata: [metadata])
            conn.send(content: data, contentContext: context, isComplete: true, completion: .contentProcessed { _ in })
        }
    }

    func buildPairingURI(tunnelURL: String? = nil) -> String? {
        let localIP = Self.localWiFiIPv4()
        let hasTunnel = tunnelURL.map { !$0.isEmpty } ?? false
        guard localIP != nil || hasTunnel else { return nil }
        let ip = localIP ?? ""
        let name = (Host.current().localizedName ?? "MacBook")
            .addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "MacBook"
        var uri = "galaxdeck://pair?h=\(ip)&p=\(Self.port)&t=\(pairingToken)&n=\(name)"
        if let tunnelURL, !tunnelURL.isEmpty,
           let encoded = tunnelURL.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) {
            uri += "&w=\(encoded)"
        }
        return uri
    }

    /// Discovers the best active non-loopback IPv4 address across Wi-Fi/Ethernet/Hotspot interfaces.
    static func localWiFiIPv4() -> String? {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let firstAddr = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }

        var preferred: [String: String] = [:]
        var fallback: String?

        var ptr: UnsafeMutablePointer<ifaddrs>? = firstAddr
        while let current = ptr {
            let name = String(cString: current.pointee.ifa_name)
            let flags = Int32(current.pointee.ifa_flags)
            let isUp = (flags & IFF_UP) != 0 && (flags & IFF_RUNNING) != 0
            let isLoopback = (flags & IFF_LOOPBACK) != 0
            if isUp && !isLoopback,
               let addr = current.pointee.ifa_addr,
               addr.pointee.sa_family == UInt8(AF_INET) {
                var hostname = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                if getnameinfo(
                    addr,
                    socklen_t(addr.pointee.sa_len),
                    &hostname,
                    socklen_t(hostname.count),
                    nil,
                    0,
                    NI_NUMERICHOST
                ) == 0 {
                    let end = hostname.firstIndex(of: 0) ?? hostname.endIndex
                    let ip = String(decoding: hostname[..<end].map { UInt8(bitPattern: $0) }, as: UTF8.self)
                    if !ip.isEmpty && !ip.hasPrefix("127.") && !ip.hasPrefix("169.254.") {
                        if ["en0", "en1", "en2", "en3", "bridge100"].contains(name) {
                            preferred[name] = ip
                        } else if fallback == nil {
                            fallback = ip
                        }
                    }
                }
            }
            ptr = current.pointee.ifa_next
        }

        for candidate in ["en0", "en1", "en2", "en3", "bridge100"] {
            if let ip = preferred[candidate] { return ip }
        }
        return fallback
    }

    private func handleNewConnection(_ connection: NWConnection) {
        // Close unauthenticated scanners/stale sockets after 8s.
        queue.asyncAfter(deadline: .now() + 8.0) { [weak self, weak connection] in
            guard let self, let connection else { return }
            if self.activeConnection !== connection {
                connection.cancel()
            }
        }

        connection.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            switch state {
            case .ready:
                self.receiveNextMessage(on: connection)
            case .failed, .cancelled:
                guard self.activeConnection === connection else { return }
                self.stopHeartbeat()
                self.activeConnection = nil
                self.activeTransport = nil
                self.isAuthenticated = false
                self.scheduleDisconnectNotification()
            default:
                break
            }
        }
        connection.start(queue: queue)
    }

    private func scheduleDisconnectNotification() {
        pendingDisconnectWorkItem?.cancel()
        let work = DispatchWorkItem { [weak self] in
            guard let self, self.activeConnection == nil, !self.isAuthenticated else { return }
            self.pendingDisconnectWorkItem = nil
            self.onEvent?(.disconnected)
        }
        pendingDisconnectWorkItem = work
        queue.asyncAfter(deadline: .now() + 1.5, execute: work)
    }

    private static func extractPeerIPv4(endpoint: NWEndpoint) -> String? {
        guard case .hostPort(let host, _) = endpoint else { return nil }
        var text = "\(host)"
        if let pct = text.firstIndex(of: "%") {
            text = String(text[..<pct])
        }
        if text.hasPrefix("::ffff:") {
            text = String(text.dropFirst("::ffff:".count))
        }
        let lower = text.lowercased()
        if lower.hasPrefix("127.") || lower == "::1" || lower == "localhost" {
            return nil
        }
        let octets = text.split(separator: ".")
        guard octets.count == 4, octets.allSatisfy({ Int($0).map { (0...255).contains($0) } == true }) else {
            return nil
        }
        return text
    }

    private static func isLoopback(endpoint: NWEndpoint) -> Bool {
        if case .hostPort(let host, _) = endpoint {
            let text = "\(host)".lowercased()
            return text.hasPrefix("127.") || text == "::1" || text == "::ffff:127.0.0.1" || text == "localhost"
        }
        return false
    }

    private func receiveNextMessage(on connection: NWConnection) {
        connection.receiveMessage { [weak self] data, context, _, error in
            guard let self else { return }
            if self.activeConnection === connection {
                self.lastSeenAt = Date()
            }
            if let data, !data.isEmpty {
                let opcode = (context?.protocolMetadata(definition: NWProtocolWebSocket.definition) as? NWProtocolWebSocket.Metadata)?.opcode
                if opcode == .text || (opcode == nil && String(data: data, encoding: .utf8) != nil) {
                    self.processIncomingJSON(data, on: connection)
                }
            }
            if let error {
                _ = error
                connection.cancel()
                return
            }
            self.receiveNextMessage(on: connection)
        }
    }

    private func processIncomingJSON(_ data: Data, on connection: NWConnection) {
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = obj["type"] as? String else {
            return
        }

        if type == "hello" {
            let token = obj["pairingToken"] as? String ?? ""
            guard constantTimeEquals(token, pairingToken) else {
                let reject: [String: Any] = [
                    "type": "hello_rejected",
                    "reason": "Pairing token changed — re-scan Mac QR"
                ]
                if let rejData = try? JSONSerialization.data(withJSONObject: reject) {
                    let meta = NWProtocolWebSocket.Metadata(opcode: .text)
                    let ctx = NWConnection.ContentContext(identifier: "ws-reject", metadata: [meta])
                    connection.send(content: rejData, contentContext: ctx, isComplete: true, completion: .contentProcessed { _ in
                        connection.cancel()
                    })
                } else {
                    connection.cancel()
                }
                onEvent?(.rejected(reason: "Invalid QR pairing token"))
                return
            }

            let deviceName = obj["deviceName"] as? String ?? "Android"
            let model = obj["model"] as? String ?? "Samsung"
            let declaredTransport = (obj["transport"] as? String)?.lowercased()
            let newTransport: CompanionTransport = switch declaredTransport {
            case "tunnel": .tunnel
            case "usb": .usb
            case "wifi": .wifi
            default: Self.isLoopback(endpoint: connection.endpoint) ? .tunnel : .wifi
            }
            let peerIP = (newTransport == .wifi) ? Self.extractPeerIPv4(endpoint: connection.endpoint) : nil

            // Strict priority: never let a lower-priority Cloudflare socket replace a live Wi-Fi/USB session.
            if activeConnection != nil, activeConnection !== connection, isAuthenticated,
               (activeTransport == .wifi || activeTransport == .usb), newTransport == .tunnel {
                connection.cancel()
                return
            }

            let wasSameLink = isAuthenticated && activeTransport == newTransport && activeConnection !== nil
            pendingDisconnectWorkItem?.cancel()
            pendingDisconnectWorkItem = nil

            let previous = activeConnection
            activeConnection = connection
            activeTransport = newTransport
            isAuthenticated = true
            startHeartbeat()
            if previous !== connection {
                previous?.cancel()
            }

            // Send immediate HelloAck with refreshed Mac IP + Cloudflare URL so phone stays synced automatically.
            var ack: [String: Any] = [
                "type": "hello_ack",
                "macName": Host.current().localizedName ?? "Mac",
                "protocolVersion": 1,
                "serverTimeMs": Int64(Date().timeIntervalSince1970 * 1000)
            ]
            if let localIP = Self.localWiFiIPv4() { ack["localIP"] = localIP }
            if let tunnel = currentTunnelURLProvider?(), !tunnel.isEmpty { ack["tunnelUrl"] = tunnel }
            sendJSONObject(ack, on: connection)

            if !wasSameLink {
                onEvent?(.connected(deviceName: deviceName, model: model, transport: newTransport, peerIP: peerIP))
            }
            return
        }

        guard isAuthenticated, activeConnection === connection else {
            connection.cancel()
            return
        }

        switch type {
        case "heartbeat":
            let isReply = (obj["isReply"] as? Bool) ?? false
            if !isReply, let ts = obj["timestampMs"] {
                sendJSONObject(["type": "heartbeat", "timestampMs": ts, "isReply": true], on: connection)
            }
        case "telemetry":
            if let bat = obj["batteryPercent"] as? Int,
               let charging = obj["isCharging"] as? Bool,
               let temp = obj["temperatureCelsius"] as? Double {
                onEvent?(.telemetry(battery: bat, charging: charging, tempC: temp))
            }
        case "notification":
            let appName = obj["appName"] as? String ?? "Phone"
            let title = obj["title"] as? String ?? ""
            let text = obj["text"] as? String ?? ""
            let otp = obj["otpCode"] as? String
            let key = obj["key"] as? String ?? UUID().uuidString
            onEvent?(.notification(appName: appName, title: title, text: text, otpCode: otp, key: key))
        case "share_payload":
            let kind = obj["kind"] as? String ?? "TEXT"
            let content = obj["content"] as? String ?? ""
            let title = obj["title"] as? String
            onEvent?(.sharePayload(kind: kind, content: content, title: title))
        case "mac_command":
            if let cmd = obj["command"] as? String {
                let arg = obj["argument"] as? String
                onEvent?(.macCommand(command: cmd, argument: arg))
            }
        case "now_playing":
            let title = obj["title"] as? String ?? ""
            let artist = obj["artist"] as? String ?? ""
            let source = obj["source"] as? String ?? "Phone"
            let playing = obj["isPlaying"] as? Bool ?? false
            onEvent?(.nowPlaying(title: title, artist: artist, source: source, isPlaying: playing))
        case "transfer_progress":
            if let id = obj["transferId"] as? String,
               let name = obj["fileName"] as? String {
                let dir = obj["direction"] as? String ?? "upload"
                let done = (obj["bytesDone"] as? NSNumber)?.int64Value ?? 0
                let total = (obj["totalBytes"] as? NSNumber)?.int64Value ?? -1
                let speed = (obj["speedBps"] as? NSNumber)?.int64Value ?? 0
                let state = obj["state"] as? String ?? "active"
                let err = obj["error"] as? String
                onEvent?(.transferProgress(id: id, fileName: name, direction: dir, bytesDone: done, totalBytes: total, speedBps: speed, state: state, error: err))
            }
        case "file_offer_ack":
            if let offerId = obj["offerId"] as? String,
               let status = obj["status"] as? String {
                onEvent?(.fileOfferAck(offerId: offerId, status: status, savedPath: obj["savedPath"] as? String, error: obj["error"] as? String))
            }
        case "trackpad":
            let action = obj["action"] as? String ?? "MOVE"
            let dx = (obj["dx"] as? NSNumber)?.doubleValue ?? 0
            let dy = (obj["dy"] as? NSNumber)?.doubleValue ?? 0
            let scrollY = (obj["scrollY"] as? NSNumber)?.doubleValue ?? 0
            let scrollX = (obj["scrollX"] as? NSNumber)?.doubleValue ?? 0
            TrackpadInjectorService.handle(action: action, dx: dx, dy: dy, scrollY: scrollY, scrollX: scrollX)
        case "keyboard_input":
            let text = obj["text"] as? String
            let key = obj["key"] as? String
            TrackpadInjectorService.handleKeyboard(text: text, key: key)
        default:
            break
        }
    }

    private func constantTimeEquals(_ a: String, _ b: String) -> Bool {
        let aBytes = Array(a.utf8)
        let bBytes = Array(b.utf8)
        guard aBytes.count == bBytes.count else { return false }
        var diff: UInt8 = 0
        for i in aBytes.indices {
            diff |= aBytes[i] ^ bBytes[i]
        }
        return diff == 0
    }

    private static func generateRandomToken() -> String {
        var bytes = [UInt8](repeating: 0, count: 24)
        _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
        return Data(bytes)
            .base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }
}
