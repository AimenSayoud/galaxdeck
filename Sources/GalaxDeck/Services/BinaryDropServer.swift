import Foundation
import Network

struct BinaryTransferUpdate: Sendable {
    let transferId: String
    let fileName: String
    let direction: MacTransferDirection
    let bytesDone: Int64
    let totalBytes: Int64
    let isComplete: Bool
    let error: String?
}

final class BinaryDropServer: @unchecked Sendable {
    static let port: UInt16 = 47893

    private let queue = DispatchQueue(label: "com.aymen.galaxdeck.binary-drop")
    private var listener: NWListener?
    private let tokenProvider: @Sendable () -> String
    private var shouldRun = false
    private var sweepTimer: DispatchSourceTimer?

    var onFileReceived: (@Sendable (String, URL, Int64) -> Void)?
    var onError: (@Sendable (String) -> Void)?
    var onOfferCompleted: (@Sendable (String, Bool) -> Void)?
    var onTransferProgress: (@Sendable (BinaryTransferUpdate) -> Void)?

    private struct Offer {
        let url: URL
        let fileName: String
        let size: Int64
        var expires: Date
        let deleteAfter: Bool
        var completed: Bool = false
    }

    private let stateLock = NSLock()
    private var offers: [String: Offer] = [:]
    private var cancelledTransfers: Set<String> = []

    init(tokenProvider: @escaping @Sendable () -> String) {
        self.tokenProvider = tokenProvider
    }

    func registerOffer(url: URL, deleteAfterTransfer: Bool = false, ttl: TimeInterval = 900) -> String {
        let id = UUID().uuidString
        let size = ((try? FileManager.default.attributesOfItem(atPath: url.path))?[.size] as? NSNumber)?.int64Value ?? 0
        stateLock.lock()
        offers[id] = Offer(
            url: url,
            fileName: url.lastPathComponent,
            size: size,
            expires: Date().addingTimeInterval(ttl),
            deleteAfter: deleteAfterTransfer
        )
        stateLock.unlock()
        return id
    }

    func cancelTransfer(id: String) {
        stateLock.lock()
        cancelledTransfers.insert(id)
        if let offer = offers.removeValue(forKey: id), offer.deleteAfter {
            try? FileManager.default.removeItem(at: offer.url)
        }
        stateLock.unlock()
    }

    private func isCancelled(_ id: String) -> Bool {
        stateLock.lock()
        defer { stateLock.unlock() }
        return cancelledTransfers.contains(id)
    }

    private func clearCancelled(_ id: String) {
        stateLock.lock()
        cancelledTransfers.remove(id)
        stateLock.unlock()
    }

    /// Reads offer without immediately deleting it so transient network drops can retry cleanly.
    private func peekOffer(_ id: String) -> Offer? {
        stateLock.lock()
        defer { stateLock.unlock() }
        guard let offer = offers[id], offer.expires > Date() else { return nil }
        return offer
    }

    private func markOfferDone(_ id: String, success: Bool) {
        stateLock.lock()
        if success, var offer = offers[id] {
            offer.completed = true
            // Keep temp zip briefly only if not marked deleteAfter; otherwise delete after completion.
            if offer.deleteAfter {
                offers.removeValue(forKey: id)
                try? FileManager.default.removeItem(at: offer.url)
            } else {
                offer.expires = Date().addingTimeInterval(60)
                offers[id] = offer
            }
        }
        stateLock.unlock()
        onOfferCompleted?(id, success)
    }

    private func sweepExpiredOffers() {
        let now = Date()
        var toDelete: [URL] = []
        stateLock.lock()
        for (id, offer) in offers where offer.expires <= now {
            if offer.deleteAfter { toDelete.append(offer.url) }
            offers.removeValue(forKey: id)
        }
        stateLock.unlock()
        for url in toDelete {
            try? FileManager.default.removeItem(at: url)
        }
    }

    func start() {
        queue.async { [weak self] in
            guard let self else { return }
            self.shouldRun = true
            self.startListenerIfNeeded()
            self.startSweepTimerIfNeeded()
        }
    }

    func stop() {
        queue.async { [weak self] in
            guard let self else { return }
            self.shouldRun = false
            self.sweepTimer?.cancel()
            self.sweepTimer = nil
            self.listener?.cancel()
            self.listener = nil
            self.sweepExpiredOffers()
        }
    }

    private func startListenerIfNeeded() {
        guard shouldRun, listener == nil,
              let nwPort = NWEndpoint.Port(rawValue: Self.port) else {
            return
        }
        let params = NWParameters.tcp
        params.allowLocalEndpointReuse = true
        if let tcp = params.defaultProtocolStack.transportProtocol as? NWProtocolTCP.Options {
            tcp.noDelay = true
        }
        guard let newListener = try? NWListener(using: params, on: nwPort) else {
            return
        }
        newListener.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            if case .failed = state {
                self.listener?.cancel()
                self.listener = nil
                guard self.shouldRun else { return }
                self.queue.asyncAfter(deadline: .now() + 2.0) { [weak self] in
                    self?.startListenerIfNeeded()
                }
            }
        }
        newListener.newConnectionHandler = { [weak self] conn in
            self?.handleConnection(conn)
        }
        newListener.start(queue: queue)
        listener = newListener
    }

    private func startSweepTimerIfNeeded() {
        guard sweepTimer == nil else { return }
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now() + 60, repeating: 60)
        timer.setEventHandler { [weak self] in
            self?.sweepExpiredOffers()
        }
        timer.resume()
        sweepTimer = timer
    }

    private func handleConnection(_ connection: NWConnection) {
        let authFlag = TransferAuthFlag()
        queue.asyncAfter(deadline: .now() + 10.0) { [weak connection] in
            if !authFlag.isAuthorized {
                connection?.cancel()
            }
        }
        connection.start(queue: queue)

        readExact(bytes: 8, on: connection) { [weak self] lengthData in
            guard let self, let lengthData, lengthData.count == 8 else {
                connection.cancel()
                return
            }
            let headerLen = lengthData.withUnsafeBytes { ptr -> UInt64 in
                var value: UInt64 = 0
                for byte in ptr { value = (value << 8) | UInt64(byte) }
                return value
            }
            guard headerLen > 0, headerLen <= 16_384 else {
                connection.cancel()
                return
            }

            self.readExact(bytes: Int(headerLen), on: connection) { [weak self] headerData in
                guard let self,
                      let headerData,
                      let obj = try? JSONSerialization.jsonObject(with: headerData) as? [String: Any],
                      let token = obj["token"] as? String,
                      self.constantTimeEquals(token, self.tokenProvider()) else {
                    self?.onError?("Rejected unauthorized binary drop")
                    connection.cancel()
                    return
                }
                authFlag.markAuthorized()

                if (obj["op"] as? String) == "pull" {
                    self.servePull(offerId: obj["offerId"] as? String ?? "", on: connection)
                    return
                }

                guard let rawName = obj["fileName"] as? String else {
                    self.onError?("Missing fileName in binary drop")
                    connection.cancel()
                    return
                }

                let rawTransferId = (obj["transferId"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
                let transferId = (rawTransferId?.isEmpty == false) ? rawTransferId! : UUID().uuidString
                let expectedSize = (obj["fileSize"] as? NSNumber)?.int64Value ?? -1

                let safeName = URL(fileURLWithPath: rawName).lastPathComponent
                    .replacingOccurrences(of: "\0", with: "")
                    .replacingOccurrences(of: "\r", with: "")
                    .replacingOccurrences(of: "\n", with: "")
                let finalName = (safeName.isEmpty || safeName == "." || safeName == "..") ? "GalaxDeck-File" : safeName
                let maxFileBytes: Int64 = 10 * 1024 * 1024 * 1024 // 10 GB sanity cap
                guard expectedSize == -1 || (expectedSize >= 0 && expectedSize <= maxFileBytes) else {
                    self.onError?("Rejected binary drop with invalid fileSize")
                    connection.cancel()
                    return
                }
                let destURL = self.uniqueDownloadsURL(fileName: finalName)
                FileManager.default.createFile(atPath: destURL.path, contents: nil)
                guard let handle = try? FileHandle(forWritingTo: destURL) else {
                    connection.cancel()
                    return
                }

                self.streamBody(
                    on: connection,
                    to: handle,
                    destURL: destURL,
                    transferId: transferId,
                    fileName: finalName,
                    expectedSize: expectedSize,
                    receivedBytes: 0,
                    lastReportTime: 0
                )
            }
        }
    }

    /// Pull response: 8-byte big-endian size, then raw bytes, then close.
    private func servePull(offerId: String, on connection: NWConnection) {
        guard let offer = peekOffer(offerId),
              let handle = try? FileHandle(forReadingFrom: offer.url) else {
            onError?("Phone requested unknown or expired file offer")
            var notFound = UInt64.max.bigEndian
            connection.send(content: Data(bytes: &notFound, count: 8), completion: .contentProcessed { _ in
                connection.cancel()
            })
            return
        }

        let sizeU64 = UInt64(max(0, offer.size))
        var sizeBE = sizeU64.bigEndian
        let header = Data(bytes: &sizeBE, count: 8)
        connection.send(content: header, completion: .contentProcessed { [weak self] error in
            guard let self else {
                try? handle.close()
                connection.cancel()
                return
            }
            guard error == nil else {
                try? handle.close()
                connection.cancel()
                self.markOfferDone(offerId, success: false)
                return
            }
            self.sendChunks(
                from: handle,
                on: connection,
                offerId: offerId,
                offer: offer,
                sentBytes: 0,
                lastReportTime: 0
            )
        })
    }

    private func sendChunks(
        from handle: FileHandle,
        on connection: NWConnection,
        offerId: String,
        offer: Offer,
        sentBytes: Int64,
        lastReportTime: TimeInterval
    ) {
        if isCancelled(offerId) {
            clearCancelled(offerId)
            try? handle.close()
            connection.cancel()
            onTransferProgress?(BinaryTransferUpdate(
                transferId: offerId,
                fileName: offer.fileName,
                direction: .upload,
                bytesDone: sentBytes,
                totalBytes: offer.size,
                isComplete: false,
                error: "Cancelled"
            ))
            return
        }

        let chunk = (try? handle.read(upToCount: 262_144)) ?? Data()
        if chunk.isEmpty {
            try? handle.close()
            connection.send(content: nil, contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { [weak self] _ in
                connection.cancel()
                self?.onTransferProgress?(BinaryTransferUpdate(
                    transferId: offerId,
                    fileName: offer.fileName,
                    direction: .upload,
                    bytesDone: sentBytes,
                    totalBytes: offer.size,
                    isComplete: true,
                    error: nil
                ))
                self?.markOfferDone(offerId, success: true)
            })
            return
        }

        let nextSent = sentBytes + Int64(chunk.count)
        let now = ProcessInfo.processInfo.systemUptime
        let shouldReport = (now - lastReportTime) >= 0.14
        if shouldReport {
            onTransferProgress?(BinaryTransferUpdate(
                transferId: offerId,
                fileName: offer.fileName,
                direction: .upload,
                bytesDone: nextSent,
                totalBytes: offer.size,
                isComplete: false,
                error: nil
            ))
        }
        let reportMark = shouldReport ? now : lastReportTime

        connection.send(content: chunk, completion: .contentProcessed { [weak self] error in
            if error != nil {
                try? handle.close()
                connection.cancel()
                self?.onTransferProgress?(BinaryTransferUpdate(
                    transferId: offerId,
                    fileName: offer.fileName,
                    direction: .upload,
                    bytesDone: nextSent,
                    totalBytes: offer.size,
                    isComplete: false,
                    error: "Connection interrupted"
                ))
                self?.markOfferDone(offerId, success: false)
            } else {
                self?.sendChunks(
                    from: handle,
                    on: connection,
                    offerId: offerId,
                    offer: offer,
                    sentBytes: nextSent,
                    lastReportTime: reportMark
                )
            }
        })
    }

    private func streamBody(
        on connection: NWConnection,
        to handle: FileHandle,
        destURL: URL,
        transferId: String,
        fileName: String,
        expectedSize: Int64,
        receivedBytes: Int64,
        lastReportTime: TimeInterval
    ) {
        if isCancelled(transferId) {
            clearCancelled(transferId)
            try? handle.close()
            try? FileManager.default.removeItem(at: destURL)
            connection.cancel()
            onTransferProgress?(BinaryTransferUpdate(
                transferId: transferId,
                fileName: fileName,
                direction: .download,
                bytesDone: receivedBytes,
                totalBytes: expectedSize,
                isComplete: false,
                error: "Cancelled"
            ))
            return
        }

        connection.receive(minimumIncompleteLength: 1, maximumLength: 131_072) { [weak self] data, _, isComplete, error in
            guard let self else {
                try? handle.close()
                connection.cancel()
                return
            }
            var updatedBytes = receivedBytes
            if let data, !data.isEmpty {
                try? handle.write(contentsOf: data)
                updatedBytes += Int64(data.count)
            }

            let now = ProcessInfo.processInfo.systemUptime
            let shouldReport = (now - lastReportTime) >= 0.14
            if shouldReport && !isComplete && error == nil {
                self.onTransferProgress?(BinaryTransferUpdate(
                    transferId: transferId,
                    fileName: fileName,
                    direction: .download,
                    bytesDone: updatedBytes,
                    totalBytes: expectedSize,
                    isComplete: false,
                    error: nil
                ))
            }

            if isComplete || error != nil {
                try? handle.close()
                connection.cancel()
                let truncated = (expectedSize > 0 && updatedBytes < expectedSize)
                if error == nil && !truncated {
                    self.onTransferProgress?(BinaryTransferUpdate(
                        transferId: transferId,
                        fileName: fileName,
                        direction: .download,
                        bytesDone: updatedBytes,
                        totalBytes: expectedSize > 0 ? expectedSize : updatedBytes,
                        isComplete: true,
                        error: nil
                    ))
                    self.onFileReceived?(transferId, destURL, updatedBytes)
                } else {
                    try? FileManager.default.removeItem(at: destURL)
                    let reason = truncated ? "Transfer incomplete (\(updatedBytes)/\(expectedSize) bytes)" : "Connection interrupted"
                    self.onTransferProgress?(BinaryTransferUpdate(
                        transferId: transferId,
                        fileName: fileName,
                        direction: .download,
                        bytesDone: updatedBytes,
                        totalBytes: expectedSize,
                        isComplete: false,
                        error: reason
                    ))
                    self.onError?(reason)
                }
            } else {
                self.streamBody(
                    on: connection,
                    to: handle,
                    destURL: destURL,
                    transferId: transferId,
                    fileName: fileName,
                    expectedSize: expectedSize,
                    receivedBytes: updatedBytes,
                    lastReportTime: shouldReport ? now : lastReportTime
                )
            }
        }
    }

    /// Accumulates bytes across fragmented TCP segments until `bytes` are received or EOF/error occurs.
    private func readExact(
        bytes: Int,
        accumulated: Data = Data(),
        on connection: NWConnection,
        completion: @escaping @Sendable (Data?) -> Void
    ) {
        let remaining = bytes - accumulated.count
        guard remaining > 0 else {
            completion(accumulated)
            return
        }
        connection.receive(minimumIncompleteLength: 1, maximumLength: remaining) { [weak self] data, _, isComplete, error in
            guard let self else {
                completion(nil)
                return
            }
            var next = accumulated
            if let data { next.append(data) }
            if next.count >= bytes {
                completion(next)
            } else if isComplete || error != nil {
                completion(nil)
            } else {
                self.readExact(bytes: bytes, accumulated: next, on: connection, completion: completion)
            }
        }
    }

    private func uniqueDownloadsURL(fileName: String) -> URL {
        let downloads = FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask).first
            ?? FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("Downloads")
        var candidate = downloads.appendingPathComponent(fileName)
        let base = candidate.deletingPathExtension().lastPathComponent
        let ext = candidate.pathExtension
        var index = 1
        while FileManager.default.fileExists(atPath: candidate.path) {
            let nextName = ext.isEmpty ? "\(base)-\(index)" : "\(base)-\(index).\(ext)"
            candidate = downloads.appendingPathComponent(nextName)
            index += 1
        }
        return candidate
    }

    private func constantTimeEquals(_ a: String, _ b: String) -> Bool {
        let aBytes = Array(a.utf8)
        let bBytes = Array(b.utf8)
        guard aBytes.count == bBytes.count else { return false }
        var diff: UInt8 = 0
        for i in aBytes.indices { diff |= aBytes[i] ^ bBytes[i] }
        return diff == 0
    }
}

private final class TransferAuthFlag: @unchecked Sendable {
    private let lock = NSLock()
    private var authorized = false

    var isAuthorized: Bool {
        lock.lock()
        defer { lock.unlock() }
        return authorized
    }

    func markAuthorized() {
        lock.lock()
        authorized = true
        lock.unlock()
    }
}
