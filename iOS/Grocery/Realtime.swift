import Foundation
import Network
import Dispatch

/// The real WebSocket connection, on URLSessionWebSocketTask.
final class URLSessionLiveConnection: NSObject, LiveConnection, URLSessionWebSocketDelegate {
    var onOpen: (() -> Void)?
    var onMessage: ((String) -> Void)?
    var onLost: (() -> Void)?

    private let url: URL
    private var session: URLSession?
    private var task: URLSessionWebSocketTask?
    private var heartbeat: DispatchSourceTimer?
    private var closed = false

    init(url: URL) {
        self.url = url
    }

    func connect() {
        guard !closed, task == nil else { return }
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 15
        let session = URLSession(configuration: configuration, delegate: self, delegateQueue: .main)
        self.session = session
        let task = session.webSocketTask(with: url)
        self.task = task
        task.resume()
    }

    func send(_ text: String) {
        guard !closed, let task else { return }
        task.send(.string(text)) { [weak self] error in
            if error != nil { DispatchQueue.main.async { self?.fail() } }
        }
    }

    func cancel() {
        guard !closed else { return }
        closed = true
        stop()
    }

    func urlSession(_ session: URLSession, webSocketTask: URLSessionWebSocketTask,
                    didOpenWithProtocol `protocol`: String?) {
        DispatchQueue.main.async { [weak self] in
            guard let self, !self.closed, self.task === webSocketTask else { return }
            self.receive()
            self.startHeartbeat()
            self.onOpen?()
        }
    }

    func urlSession(_ session: URLSession, webSocketTask: URLSessionWebSocketTask,
                    didCloseWith closeCode: URLSessionWebSocketTask.CloseCode, reason: Data?) {
        DispatchQueue.main.async { [weak self] in self?.fail() }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard error != nil else { return }
        DispatchQueue.main.async { [weak self] in self?.fail() }
    }

    private func receive() {
        guard !closed, let task else { return }
        task.receive { [weak self] result in
            DispatchQueue.main.async {
                guard let self, !self.closed, self.task === task else { return }
                switch result {
                case .success(let message):
                    switch message {
                    case .string(let text):
                        self.onMessage?(text)
                    case .data(let data):
                        if let text = String(data: data, encoding: .utf8) { self.onMessage?(text) }
                    @unknown default:
                        break
                    }
                    self.receive()
                case .failure:
                    self.fail()
                }
            }
        }
    }

    private func startHeartbeat() {
        let timer = DispatchSource.makeTimerSource(queue: .main)
        timer.schedule(deadline: .now() + 25, repeating: 25)
        timer.setEventHandler { [weak self] in self?.beat() }
        timer.resume()
        heartbeat = timer
    }

    private func beat() {
        guard !closed, let task else { return }
        let heartbeat = #"{"topic":"phoenix","event":"heartbeat","payload":{},"ref":"hb"}"#
        task.send(.string(heartbeat)) { [weak self] error in
            if error != nil { DispatchQueue.main.async { self?.fail() } }
        }
        task.sendPing { [weak self] error in
            if error != nil { DispatchQueue.main.async { self?.fail() } }
        }
    }

    private func fail() {
        guard !closed else { return }
        closed = true
        stop()
        onLost?()
    }

    private func stop() {
        heartbeat?.cancel()
        heartbeat = nil
        task?.cancel(with: .goingAway, reason: nil)
        task = nil
        session?.invalidateAndCancel()
        session = nil
    }
}

/// Tells the app when the network comes back.
final class NetworkWatch {
    private var monitor: NWPathMonitor?
    var onChange: ((Bool) -> Void)?

    func start() {
        guard monitor == nil else { return }
        let monitor = NWPathMonitor()
        self.monitor = monitor
        monitor.pathUpdateHandler = { [weak self] path in
            let up = path.status == .satisfied
            DispatchQueue.main.async { self?.onChange?(up) }
        }
        monitor.start(queue: DispatchQueue(label: "grocery.network"))
    }

    func stop() {
        monitor?.cancel()
        monitor = nil
    }
}
