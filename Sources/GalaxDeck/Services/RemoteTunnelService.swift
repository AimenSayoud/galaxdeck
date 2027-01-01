import Foundation

enum TunnelStatus: Equatable, Sendable {
    case stopped
    case starting
    case live(url: String, isNamed: Bool)
    case reconnecting(attempt: Int, delaySec: Int, lastError: String)
}

/// Persistent outbound TLS tunnel via `cloudflared`.
/// - Zero-config mode: uses `trycloudflare.com` quick tunnel and auto-restarts with exponential backoff.
/// - Permanent mode: if user provides a Cloudflare named tunnel token + hostname, uses `tunnel run --token`.
final class RemoteTunnelService: @unchecked Sendable {
    private let queue = DispatchQueue(label: "com.aymen.galaxdeck.remote-tunnel")
    private let lock = NSLock()
    private var process: SupervisedProcess?
    private var generation: UInt64 = 0
    private var wantsRunning = false
    private var restartWork: DispatchWorkItem?
    private var retryAttempt = 0
    private var lastLocalPort: UInt16 = CompanionServerService.port
    private var lastNamedToken: String?
    private var lastNamedURL: String?
    private(set) var publicWSSURL: String?

    var isRunning: Bool {
        lock.lock()
        defer { lock.unlock() }
        return wantsRunning
    }

    @discardableResult
    func start(
        localPort: UInt16 = CompanionServerService.port,
        namedToken: String? = nil,
        namedURL: String? = nil,
        onURL: @escaping @Sendable (String) -> Void,
        onStatus: (@Sendable (TunnelStatus) -> Void)? = nil,
        onStopped: @escaping @Sendable (String) -> Void
    ) -> Bool {
        guard BinaryResolver.resolve(name: "cloudflared") != nil else {
            onStatus?(.stopped)
            onStopped("Install cloudflared first: brew install cloudflared")
            return false
        }

        let cleanToken = namedToken?.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanURL = namedURL?.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "https://", with: "wss://")
            .replacingOccurrences(of: "http://", with: "ws://")

        stopInternal()

        lock.lock()
        wantsRunning = true
        retryAttempt = 0
        lastLocalPort = localPort
        lastNamedToken = (cleanToken?.isEmpty == false) ? cleanToken : nil
        lastNamedURL = (cleanURL?.isEmpty == false) ? cleanURL : nil
        generation &+= 1
        let myGen = generation
        lock.unlock()

        onStatus?(.starting)
        launchAttempt(generation: myGen, onURL: onURL, onStatus: onStatus, onStopped: onStopped)
        return true
    }

    private func launchAttempt(
        generation myGen: UInt64,
        onURL: @escaping @Sendable (String) -> Void,
        onStatus: (@Sendable (TunnelStatus) -> Void)?,
        onStopped: @escaping @Sendable (String) -> Void
    ) {
        guard let cloudflared = BinaryResolver.resolve(name: "cloudflared") else {
            stopInternal()
            onStatus?(.stopped)
            onStopped("cloudflared binary missing")
            return
        }

        lock.lock()
        guard wantsRunning, generation == myGen else {
            lock.unlock()
            return
        }
        let port = lastLocalPort
        let namedToken = lastNamedToken
        let namedURL = lastNamedURL
        lock.unlock()

        let isNamed = (namedToken != nil)
        // Always use HTTP/2 over TCP 443: QUIC (UDP 7844) fails with MTU errors on mobile
        // hotspots (`sendmsg: message too long`) and is blocked on many campus/carrier NATs.
        // Pass named tunnel tokens via TUNNEL_TOKEN env var so they never appear in `ps` output.
        let args: [String] = if isNamed {
            ["tunnel", "--no-autoupdate", "--protocol", "http2", "run"]
        } else {
            ["tunnel", "--url", "http://127.0.0.1:\(port)", "--no-autoupdate", "--protocol", "http2"]
        }
        let extraEnv: [String: String] = namedToken.map { ["TUNNEL_TOKEN": $0] } ?? [:]

        let pendingBox = TunnelPendingURLBox()
        if isNamed, let namedURL, !namedURL.isEmpty {
            let finalURL = namedURL.hasPrefix("wss://") ? namedURL : "wss://\(namedURL)"
            pendingBox.set(finalURL)
        }

        do {
            let proc = try ProcessRunner.startStreaming(
                executable: cloudflared,
                arguments: args,
                extraEnvironment: extraEnv,
                onLine: { [weak self] line in
                    guard let self else { return }
                    self.lock.lock()
                    let stillValid = self.wantsRunning && self.generation == myGen
                    self.lock.unlock()
                    guard stillValid else { return }

                    // Capture quick-tunnel URL when printed, but DO NOT advertise it as live
                    // until Cloudflare confirms "Registered tunnel connection" (avoids error 1033).
                    if !isNamed,
                       let range = line.range(of: #"https://[a-zA-Z0-9-]+\.trycloudflare\.com"#, options: .regularExpression) {
                        let httpsURL = String(line[range])
                        let wssURL = httpsURL.replacingOccurrences(of: "https://", with: "wss://")
                        pendingBox.set(wssURL)
                        onStatus?(.starting)
                        return
                    }

                    if line.localizedCaseInsensitiveContains("Registered tunnel connection") {
                        guard let verifiedURL = pendingBox.get() else { return }
                        self.lock.lock()
                        let changed = self.publicWSSURL != verifiedURL
                        self.publicWSSURL = verifiedURL
                        self.retryAttempt = 0
                        self.lock.unlock()
                        onStatus?(.live(url: verifiedURL, isNamed: isNamed))
                        if changed {
                            onURL(verifiedURL)
                        }
                        return
                    }

                    if line.localizedCaseInsensitiveContains("Unregistered tunnel connection") ||
                        line.localizedCaseInsensitiveContains("Connection terminated") {
                        onStatus?(.reconnecting(attempt: 1, delaySec: 2, lastError: "Re-registering edge"))
                    }
                },
                onExit: { [weak self] code in
                    guard let self else { return }
                    self.lock.lock()
                    self.process = nil
                    let shouldRestart = self.wantsRunning && self.generation == myGen
                    if !shouldRestart {
                        self.lock.unlock()
                        return
                    }
                    self.retryAttempt += 1
                    let attempt = self.retryAttempt
                    let delaySec = min(30, Int(pow(2.0, Double(min(attempt, 5)))))
                    self.lock.unlock()

                    onStatus?(.reconnecting(attempt: attempt, delaySec: delaySec, lastError: "Exited (\(code))"))
                    let work = DispatchWorkItem { [weak self] in
                        self?.launchAttempt(generation: myGen, onURL: onURL, onStatus: onStatus, onStopped: onStopped)
                    }
                    self.lock.lock()
                    self.restartWork?.cancel()
                    self.restartWork = work
                    self.lock.unlock()
                    self.queue.asyncAfter(deadline: .now() + .seconds(delaySec), execute: work)
                }
            )
            lock.lock()
            if wantsRunning && generation == myGen {
                process = proc
            } else {
                lock.unlock()
                proc.terminate()
                return
            }
            lock.unlock()
        } catch {
            lock.lock()
            let shouldRestart = wantsRunning && generation == myGen
            retryAttempt += 1
            let attempt = retryAttempt
            let delaySec = min(30, Int(pow(2.0, Double(min(attempt, 5)))))
            lock.unlock()

            if shouldRestart {
                onStatus?(.reconnecting(attempt: attempt, delaySec: delaySec, lastError: error.localizedDescription))
                let work = DispatchWorkItem { [weak self] in
                    self?.launchAttempt(generation: myGen, onURL: onURL, onStatus: onStatus, onStopped: onStopped)
                }
                lock.lock()
                restartWork?.cancel()
                restartWork = work
                lock.unlock()
                queue.asyncAfter(deadline: .now() + .seconds(delaySec), execute: work)
            } else {
                onStatus?(.stopped)
                onStopped("Failed to start cloudflared: \(error.localizedDescription)")
            }
        }
    }

    func stop() {
        stopInternal()
    }

    private func stopInternal() {
        lock.lock()
        wantsRunning = false
        generation &+= 1
        restartWork?.cancel()
        restartWork = nil
        let proc = process
        process = nil
        publicWSSURL = nil
        retryAttempt = 0
        lock.unlock()
        proc?.terminate()
    }
}

private final class TunnelPendingURLBox: @unchecked Sendable {
    private let lock = NSLock()
    private var url: String?

    func set(_ value: String) {
        lock.lock()
        url = value
        lock.unlock()
    }

    func get() -> String? {
        lock.lock()
        defer { lock.unlock() }
        return url
    }
}
