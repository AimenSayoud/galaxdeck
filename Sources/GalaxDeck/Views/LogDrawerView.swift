import SwiftUI

struct LogDrawerView: View {
    @Bindable var viewModel: BridgeViewModel

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text("Process Logs")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                Spacer()
                Button("Clear") {
                    viewModel.clearLogs()
                }
                .buttonStyle(.borderless)
                .font(.caption2)
            }

            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 3) {
                        if viewModel.logs.isEmpty {
                            Text("No log output yet.")
                                .font(.system(.caption2, design: .monospaced))
                                .foregroundStyle(.tertiary)
                                .padding(6)
                        } else {
                            ForEach(viewModel.logs) { entry in
                                HStack(alignment: .top, spacing: 6) {
                                    Text(entry.level.rawValue)
                                        .font(.system(size: 9, weight: .bold, design: .monospaced))
                                        .foregroundStyle(color(for: entry.level))
                                        .frame(width: 30, alignment: .leading)
                                    Text(entry.message)
                                        .font(.system(size: 10, design: .monospaced))
                                        .textSelection(.enabled)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                }
                                .id(entry.id)
                            }
                        }
                    }
                    .padding(6)
                }
                .frame(height: 120)
                .background(Color(nsColor: .textBackgroundColor).opacity(0.6), in: RoundedRectangle(cornerRadius: 6))
                .onChange(of: viewModel.logs.count) { _, _ in
                    if let last = viewModel.logs.last {
                        proxy.scrollTo(last.id, anchor: .bottom)
                    }
                }
            }
        }
        .padding(10)
        .background(DexTheme.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(DexTheme.border, lineWidth: 1)
        )
    }

    private func color(for level: LogEntry.Level) -> Color {
        switch level {
        case .info: return .white.opacity(0.55)
        case .success: return DexTheme.emerald
        case .warning: return DexTheme.amber
        case .error: return DexTheme.coral
        }
    }
}
