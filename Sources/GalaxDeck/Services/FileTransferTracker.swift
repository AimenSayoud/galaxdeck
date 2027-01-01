import Foundation
import Observation

enum MacTransferDirection: String, Sendable {
    case upload
    case download
}

enum MacTransferState: String, Sendable {
    case active
    case waitingWifi = "waiting_wifi"
    case completed
    case failed
    case cancelled
}

struct MacFileTransferItem: Identifiable, Equatable, Sendable {
    let id: String
    var fileName: String
    let direction: MacTransferDirection
    var transport: String
    var bytesDone: Int64
    var totalBytes: Int64
    var speedBps: Int64
    var state: MacTransferState
    var localURL: URL?
    var error: String?
    var updatedAt: Date = Date()

    var progress: Double? {
        guard totalBytes > 0 else { return nil }
        return min(max(Double(bytesDone) / Double(totalBytes), 0), 1)
    }

    var formattedProgress: String {
        let done = ByteCountFormatter.string(fromByteCount: bytesDone, countStyle: .file)
        if totalBytes > 0 {
            let total = ByteCountFormatter.string(fromByteCount: totalBytes, countStyle: .file)
            return "\(done) / \(total)"
        }
        return done
    }

    var formattedSpeed: String? {
        guard speedBps > 512, state == .active else { return nil }
        return "\(ByteCountFormatter.string(fromByteCount: speedBps, countStyle: .file))/s"
    }

    var etaText: String? {
        guard state == .active, totalBytes > bytesDone, speedBps > 1024 else { return nil }
        let seconds = max(1, Int((totalBytes - bytesDone) / speedBps))
        if seconds < 60 { return "\(seconds)s left" }
        return "\(seconds / 60)m \(seconds % 60)s left"
    }
}

@Observable
@MainActor
final class FileTransferTracker {
    var items: [MacFileTransferItem] = []

    var activeItems: [MacFileTransferItem] {
        items.filter { $0.state == .active || $0.state == .waitingWifi }
    }

    var recentCompletedItems: [MacFileTransferItem] {
        items.filter { $0.state == .completed || $0.state == .failed || $0.state == .cancelled }
    }

    private var cancelHandlers: [String: () -> Void] = [:]
    private var startTimes: [String: Date] = [:]
    private var lastNotifyTimes: [String: Date] = [:]

    func begin(
        id: String,
        fileName: String,
        direction: MacTransferDirection,
        transport: String,
        totalBytes: Int64,
        localURL: URL? = nil,
        onCancel: (() -> Void)? = nil
    ) {
        startTimes[id] = Date()
        if let onCancel { cancelHandlers[id] = onCancel }
        let item = MacFileTransferItem(
            id: id,
            fileName: fileName,
            direction: direction,
            transport: transport,
            bytesDone: 0,
            totalBytes: totalBytes,
            speedBps: 0,
            state: .active,
            localURL: localURL
        )
        upsert(item)
    }

    func update(
        id: String,
        fileName: String? = nil,
        direction: MacTransferDirection = .upload,
        transport: String = "Wi-Fi",
        bytesDone: Int64,
        totalBytes: Int64,
        speedBps: Int64? = nil,
        state: MacTransferState = .active,
        error: String? = nil
    ) {
        let now = Date()
        if let idx = items.firstIndex(where: { $0.id == id }) {
            let started = startTimes[id] ?? items[idx].updatedAt
            let elapsed = max(0.1, now.timeIntervalSince(started))
            let computedSpeed = speedBps ?? Int64(Double(bytesDone) / elapsed)
            items[idx].bytesDone = bytesDone
            if totalBytes > 0 { items[idx].totalBytes = totalBytes }
            items[idx].speedBps = computedSpeed
            items[idx].state = state
            if let fileName, !fileName.isEmpty { items[idx].fileName = fileName }
            items[idx].error = error
            items[idx].updatedAt = now
            if state == .completed || state == .failed || state == .cancelled {
                cancelHandlers.removeValue(forKey: id)
                startTimes.removeValue(forKey: id)
                lastNotifyTimes.removeValue(forKey: id)
            }
            return
        }

        // Only throttle-create from remote progress if it's still active
        let started = now
        startTimes[id] = started
        upsert(
            MacFileTransferItem(
                id: id,
                fileName: fileName ?? "File",
                direction: direction,
                transport: transport,
                bytesDone: bytesDone,
                totalBytes: totalBytes,
                speedBps: speedBps ?? 0,
                state: state,
                error: error,
                updatedAt: now
            )
        )
    }

    func complete(id: String, fileName: String? = nil, localURL: URL? = nil) {
        if let idx = items.firstIndex(where: { $0.id == id }) {
            items[idx].state = .completed
            if items[idx].totalBytes > 0 {
                items[idx].bytesDone = items[idx].totalBytes
            }
            items[idx].speedBps = 0
            if let fileName { items[idx].fileName = fileName }
            if let localURL { items[idx].localURL = localURL }
            items[idx].updatedAt = Date()
        }
        cancelHandlers.removeValue(forKey: id)
        startTimes.removeValue(forKey: id)
        lastNotifyTimes.removeValue(forKey: id)
    }

    func fail(id: String, error: String, waitingWifi: Bool = false) {
        if let idx = items.firstIndex(where: { $0.id == id }) {
            items[idx].state = waitingWifi ? .waitingWifi : .failed
            items[idx].speedBps = 0
            items[idx].error = error
            items[idx].updatedAt = Date()
        }
        if !waitingWifi {
            cancelHandlers.removeValue(forKey: id)
            startTimes.removeValue(forKey: id)
            lastNotifyTimes.removeValue(forKey: id)
        }
    }

    func cancel(id: String) {
        cancelHandlers[id]?()
        cancelHandlers.removeValue(forKey: id)
        startTimes.removeValue(forKey: id)
        lastNotifyTimes.removeValue(forKey: id)
        if let idx = items.firstIndex(where: { $0.id == id }) {
            items[idx].state = .cancelled
            items[idx].speedBps = 0
            items[idx].updatedAt = Date()
        }
    }

    func clearFinished() {
        items.removeAll { $0.state == .completed || $0.state == .failed || $0.state == .cancelled }
    }

    func shouldPostProgressNotification(id: String, interval: TimeInterval = 1.5) -> Bool {
        let now = Date()
        if let last = lastNotifyTimes[id], now.timeIntervalSince(last) < interval {
            return false
        }
        lastNotifyTimes[id] = now
        return true
    }

    private func upsert(_ item: MacFileTransferItem) {
        if let idx = items.firstIndex(where: { $0.id == item.id }) {
            items[idx] = item
        } else {
            items.insert(item, at: 0)
            if items.count > 16 {
                items.removeLast(items.count - 16)
            }
        }
    }
}
