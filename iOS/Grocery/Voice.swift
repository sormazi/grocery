import Foundation
import UIKit
import AVFoundation
import Speech

struct RelayResult {
    let clear: [String]
    let review: [String]
}

private struct VoicePayload: Decodable {
    let clear: [String]
    let review: [String]
}

extension Grocery {
    func toggleMic() {
        if listening {
            finishSpeech()
            return
        }
        guard !transcribing else { return }
        Task {
            guard await AVAudioApplication.requestRecordPermission() else {
                status = "Allow microphone access to dictate."
                return
            }
            guard !listening, !transcribing, UIApplication.shared.applicationState == .active else { return }
            startRecording()
        }
    }

    func startRecording() {
        let session = AVAudioSession.sharedInstance()
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(newId() + ".wav")
        do {
            try session.setCategory(.record, mode: .default)
            try session.setActive(true)
            let settings: [String: Any] = [
                AVFormatIDKey: kAudioFormatLinearPCM,
                AVSampleRateKey: 16_000,
                AVNumberOfChannelsKey: 1,
                AVLinearPCMBitDepthKey: 16,
                AVLinearPCMIsFloatKey: false,
                AVLinearPCMIsBigEndianKey: false,
                AVLinearPCMIsNonInterleaved: false
            ]
            let active = try AVAudioRecorder(url: file, settings: settings)
            guard active.prepareToRecord(), active.record() else { throw URLError(.cannotCreateFile) }
            recorder = active
            recordingURL = file
            listening = true
            status = "recording…"
            speechTimeout?.cancel()
            speechTimeout = Task { [weak self] in
                try? await Task.sleep(for: .seconds(20))
                if !Task.isCancelled { self?.finishSpeech() }
            }
        } catch {
            try? FileManager.default.removeItem(at: file)
            try? session.setActive(false)
            status = "Could not start the microphone."
        }
    }

    func finishSpeech(save: Bool = true) {
        guard let recorder, let file = recordingURL else {
            if !save { cancelVoiceWork() }
            return
        }
        let duration = recorder.currentTime
        recorder.stop()
        self.recorder = nil
        recordingURL = nil
        listening = false
        speechTimeout?.cancel()
        speechTimeout = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        status = ""
        guard save, duration >= 0.25 else {
            try? FileManager.default.removeItem(at: file)
            if save { status = "Recording too short. Try again or type an item." }
            else { cancelVoiceWork() }
            return
        }
        guard let url = relaySigner.voiceURL else {
            usePhoneDictation(file)
            return
        }
        guard let raw = try? Data(contentsOf: file), let wav = canonicalWAV(raw) else {
            try? FileManager.default.removeItem(at: file)
            status = "Transcription unavailable. Try again or type an item."
            return
        }
        transcribing = true
        status = "transcribing…"
        Task {
            let result = await requestRelay(url: url, audio: wav)
            if let result {
                transcribing = false
                try? FileManager.default.removeItem(at: file)
                handleRelay(result)
            } else {
                transcribing = false
                usePhoneDictation(file)
            }
        }
    }

    func cancelVoiceWork() {
        speechTimeout?.cancel()
        speechTimeout = nil
        nativeSpeechTask?.cancel()
        nativeSpeechTask = nil
        if let file = nativeSpeechFile { try? FileManager.default.removeItem(at: file) }
        nativeSpeechFile = nil
        transcribing = false
    }

    func requestRelay(url: URL, audio: Data) async -> RelayResult? {
        let timestamp = String(nowMs())
        guard timestamp.count == 13, let signature = relaySigner.signature(timestamp: timestamp, audio: audio) else {
            return nil
        }
        var request = URLRequest(url: url, timeoutInterval: 25)
        request.httpMethod = "POST"
        request.setValue("audio/wav", forHTTPHeaderField: "Content-Type")
        request.setValue(timestamp, forHTTPHeaderField: "X-Time")
        request.setValue(signature, forHTTPHeaderField: "X-Signature")
        let upload = try? await URLSession.shared.upload(for: request, from: audio, delegate: NoRedirect())
        guard let upload, (upload.1 as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        guard let payload = try? JSONDecoder().decode(VoicePayload.self, from: upload.0),
              payload.clear.count <= 50, payload.review.count <= 50 else { return nil }
        func clean(_ names: [String]) -> [String] {
            var seen = Set<String>()
            var result: [String] = []
            for name in names {
                let value = normalized(name)
                if (1...100).contains(value.count), seen.insert(value).inserted { result.append(value) }
            }
            return result
        }
        let reviews = clean(payload.review)
        let reviewSet = Set(reviews)
        let clears = clean(payload.clear).filter { !reviewSet.contains($0) }
        return RelayResult(clear: clears, review: reviews)
    }

    func handleRelay(_ result: RelayResult) {
        let open = Set(items.filter { !$0.done }.map { normalized($0.name) })
        let clear = result.clear.filter { !open.contains($0) }
        let clearSet = Set(clear)
        let incomingReview = result.review.filter { !open.contains($0) && !clearSet.contains($0) }
        var merged: [String] = []
        var seen = Set<String>()
        for name in review + incomingReview where seen.insert(name).inserted {
            merged.append(name)
        }
        review = merged.filter { !open.contains($0) && !clearSet.contains($0) }
        if !clear.isEmpty {
            addNames(clear, source: "gemini")
            if review.isEmpty { status = "" }
        } else {
            status = review.isEmpty ? "no new items" : ""
        }
    }

    func canonicalWAV(_ data: Data) -> Data? {
        guard data.count > 44 else { return nil }
        let marker = Data("data".utf8)
        guard let range = data.range(of: marker, options: [], in: 12..<data.count) else { return nil }
        let start = range.upperBound + 4
        guard start <= data.count else { return nil }
        var payload = data.subdata(in: start..<data.count)
        let limit = 640_000
        if payload.count > limit { payload = payload.prefix(limit) }
        if payload.count % 2 == 1 { payload = payload.dropLast() }
        guard payload.count > 0, payload.count <= limit else { return nil }
        var wav = Data()
        wav.append(contentsOf: Array("RIFF".utf8))
        appendLE32(UInt32(36 + payload.count), to: &wav)
        wav.append(contentsOf: Array("WAVE".utf8))
        wav.append(contentsOf: Array("fmt ".utf8))
        appendLE32(16, to: &wav)
        appendLE16(1, to: &wav)
        appendLE16(1, to: &wav)
        appendLE32(16_000, to: &wav)
        appendLE32(32_000, to: &wav)
        appendLE16(2, to: &wav)
        appendLE16(16, to: &wav)
        wav.append(contentsOf: Array("data".utf8))
        appendLE32(UInt32(payload.count), to: &wav)
        wav.append(payload)
        return wav
    }

    private func appendLE32(_ value: UInt32, to data: inout Data) {
        var little = value.littleEndian
        withUnsafeBytes(of: &little) { data.append(contentsOf: $0) }
    }

    private func appendLE16(_ value: UInt16, to data: inout Data) {
        var little = value.littleEndian
        withUnsafeBytes(of: &little) { data.append(contentsOf: $0) }
    }

    func usePhoneDictation(_ file: URL) {
        nativeSpeechFile = file
        nativeSpeechTask?.cancel()
        transcribing = true
        status = "transcribing…"
        Task {
            let authorized = await withCheckedContinuation { continuation in
                SFSpeechRecognizer.requestAuthorization { continuation.resume(returning: $0 == .authorized) }
            }
            guard authorized, let recognizer = SFSpeechRecognizer(), recognizer.isAvailable else {
                finishPhoneDictation(file, text: nil)
                return
            }
            guard nativeSpeechFile == file, transcribing else {
                finishPhoneDictation(file, text: nil)
                return
            }
            let request = SFSpeechURLRecognitionRequest(url: file)
            request.requiresOnDeviceRecognition = recognizer.supportsOnDeviceRecognition
            request.addsPunctuation = true
            nativeSpeechTask = recognizer.recognitionTask(with: request) { [weak self] result, error in
                let final = result?.isFinal == true
                let text = result?.bestTranscription.formattedString
                let failed = error != nil
                guard final || failed else { return }
                Task { @MainActor in
                    guard let self, self.nativeSpeechFile == file else { return }
                    self.finishPhoneDictation(file, text: final ? text : nil)
                }
            }
            speechTimeout?.cancel()
            speechTimeout = Task { [weak self] in
                try? await Task.sleep(for: .seconds(25))
                if !Task.isCancelled {
                    self?.nativeSpeechTask?.cancel()
                    self?.finishPhoneDictation(file, text: nil)
                }
            }
        }
    }

    func finishPhoneDictation(_ file: URL, text: String?) {
        nativeSpeechFile = nil
        nativeSpeechTask = nil
        speechTimeout?.cancel()
        speechTimeout = nil
        try? FileManager.default.removeItem(at: file)
        transcribing = false
        guard let text, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            status = "Phone dictation unavailable. Check Speech Recognition access or type an item."
            return
        }
        status = ""
        add(text, spoken: true)
    }
}
