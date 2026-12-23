import AVFoundation
import Foundation
import MediaToolbox
import Observation
import os

/// 5-band parametric peaking EQ (60 Hz – 14 kHz) + 80 Hz low-shelf bass boost backed by an
/// `MTAudioProcessingTap` audio mix for `AVPlayerItem`.
@MainActor
@Observable
final class AudioEqualizer {
    static let frequencies: [Float] = [60, 230, 910, 3600, 14000]

    enum Preset: String, CaseIterable, Identifiable {
        case flat, bassBooster, rock, pop, electronic, jazz, vocalBooster, custom
        var id: String { rawValue }

        var title: String {
            switch self {
            case .flat: "Flat"
            case .bassBooster: "Bassi potenziati"
            case .rock: "Rock"
            case .pop: "Pop"
            case .electronic: "Elettronica"
            case .jazz: "Jazz"
            case .vocalBooster: "Voce chiara"
            case .custom: "Personalizzato"
            }
        }

        var defaultBands: [Float] {
            switch self {
            case .flat: [0, 0, 0, 0, 0]
            case .bassBooster: [6, 4, 1, 0, 0]
            case .rock: [4, 2, -1, 3, 4]
            case .pop: [-1, 2, 4, 3, 1]
            case .electronic: [5, 3, 0, 3, 5]
            case .jazz: [3, 2, -1, 2, 3]
            case .vocalBooster: [-2, 0, 4, 4, 1]
            case .custom: [0, 0, 0, 0, 0]
            }
        }
    }

    var enabled: Bool {
        didSet {
            UserDefaults.standard.set(enabled, forKey: "eqEnabled")
            pushParameters()
        }
    }

    var preset: Preset {
        didSet {
            UserDefaults.standard.set(preset.rawValue, forKey: "eqPreset")
        }
    }

    var bands: [Float] {
        didSet {
            let clamped = bands.prefix(5).map { min(max($0, -15), 15) }
            if clamped.count == 5, clamped != bands {
                bands = clamped
                return
            }
            UserDefaults.standard.set(bands.map(Double.init), forKey: "eqBands")
            pushParameters()
        }
    }

    var bassBoost: Float {
        didSet {
            let clamped = min(max(bassBoost, 0), 100)
            if clamped != bassBoost {
                bassBoost = clamped
                return
            }
            UserDefaults.standard.set(Double(bassBoost), forKey: "eqBassBoost")
            pushParameters()
        }
    }

    private let sharedParams = SharedEQParameters()

    init() {
        let d = UserDefaults.standard
        let savedEnabled = d.bool(forKey: "eqEnabled")
        let savedPreset = Preset(rawValue: d.string(forKey: "eqPreset") ?? "") ?? .flat
        let rawBands = (d.array(forKey: "eqBands") as? [Double])?.map(Float.init)
        let savedBands: [Float] = (rawBands?.count == 5) ? rawBands!.map { min(max($0, -15), 15) } : savedPreset.defaultBands
        let savedBass = min(max(Float(d.double(forKey: "eqBassBoost")), 0), 100)

        self.enabled = savedEnabled
        self.preset = savedPreset
        self.bands = savedBands
        self.bassBoost = savedBass
        self.sharedParams.setMuted(d.bool(forKey: "mute") || ProcessInfo.processInfo.arguments.contains("-mute"))
        pushParameters()
    }

    func setMuted(_ muted: Bool) {
        sharedParams.setMuted(muted)
    }

    var isFlat: Bool {
        !enabled || (preset == .flat && bassBoost < 0.1 && bands.allSatisfy { abs($0) < 0.05 })
    }

    func selectPreset(_ p: Preset) {
        preset = p
        if p != .custom {
            bands = p.defaultBands
        }
    }

    func setBand(_ idx: Int, db: Float) {
        guard bands.indices.contains(idx) else { return }
        preset = .custom
        bands[idx] = min(max(db, -15), 15)
    }

    func reset() {
        enabled = false
        preset = .flat
        bands = [0, 0, 0, 0, 0]
        bassBoost = 0
    }

    private func pushParameters() {
        sharedParams.update(enabled: enabled, bands: bands, bassBoost: bassBoost)
    }

    func makeAudioMix(for asset: AVAsset) async -> AVAudioMix? {
        guard !isFlat else { return nil }
        guard let tracks = try? await asset.loadTracks(withMediaType: .audio), let track = tracks.first else {
            return nil
        }

        let context = TapContext(shared: sharedParams)
        var callbacks = MTAudioProcessingTapCallbacks(
            version: kMTAudioProcessingTapCallbacksVersion_0,
            clientInfo: Unmanaged.passRetained(context).toOpaque(),
            init: { _, clientInfo, tapStorageOut in
                tapStorageOut.pointee = clientInfo
            },
            finalize: { tap in
                let ptr = MTAudioProcessingTapGetStorage(tap)
                Unmanaged<TapContext>.fromOpaque(ptr).release()
            },
            prepare: { tap, _, processingFormat in
                let ptr = MTAudioProcessingTapGetStorage(tap)
                let ctx = Unmanaged<TapContext>.fromOpaque(ptr).takeUnretainedValue()
                ctx.prepare(format: processingFormat.pointee)
            },
            unprepare: { tap in
                let ptr = MTAudioProcessingTapGetStorage(tap)
                let ctx = Unmanaged<TapContext>.fromOpaque(ptr).takeUnretainedValue()
                ctx.resetState()
            },
            process: { tap, numberFrames, _, bufferListInOut, numberFramesOut, flagsOut in
                var timeRange = CMTimeRange.zero
                let status = MTAudioProcessingTapGetSourceAudio(
                    tap,
                    numberFrames,
                    bufferListInOut,
                    flagsOut,
                    &timeRange,
                    numberFramesOut
                )
                guard status == noErr else { return }
                let frames = Int(numberFramesOut.pointee)
                guard frames > 0 else { return }
                let ptr = MTAudioProcessingTapGetStorage(tap)
                let ctx = Unmanaged<TapContext>.fromOpaque(ptr).takeUnretainedValue()
                ctx.process(bufferListInOut, frameCount: frames)
            }
        )

        var tapOut: MTAudioProcessingTap?
        let status = MTAudioProcessingTapCreate(
            kCFAllocatorDefault,
            &callbacks,
            kMTAudioProcessingTapCreationFlag_PostEffects,
            &tapOut
        )
        guard status == noErr, let tap = tapOut else {
            return nil
        }

        let params = AVMutableAudioMixInputParameters(track: track)
        params.audioTapProcessor = tap
        let mix = AVMutableAudioMix()
        mix.inputParameters = [params]
        return mix
    }
}

// MARK: - Lock-safe DSP Pipeline

private final class SharedEQParameters: @unchecked Sendable {
    private var lock = os_unfair_lock_s()
    private var enabled = false
    private var muted = false
    private var bands: (Float, Float, Float, Float, Float) = (0, 0, 0, 0, 0)
    private var bassBoost: Float = 0
    private var version: UInt64 = 1

    func setMuted(_ m: Bool) {
        os_unfair_lock_lock(&lock)
        if muted != m {
            muted = m
            version &+= 1
        }
        os_unfair_lock_unlock(&lock)
    }

    func update(enabled: Bool, bands: [Float], bassBoost: Float) {
        os_unfair_lock_lock(&lock)
        self.enabled = enabled
        self.bands = (
            bands.indices.contains(0) ? bands[0] : 0,
            bands.indices.contains(1) ? bands[1] : 0,
            bands.indices.contains(2) ? bands[2] : 0,
            bands.indices.contains(3) ? bands[3] : 0,
            bands.indices.contains(4) ? bands[4] : 0
        )
        self.bassBoost = bassBoost
        self.version &+= 1
        os_unfair_lock_unlock(&lock)
    }

    /// Wait-free snapshot for the audio render thread. Returns nil if the lock is currently
    /// contended on the main thread (the audio thread keeps using its previous coefficients).
    func trySnapshot() -> (enabled: Bool, muted: Bool, bands: (Float, Float, Float, Float, Float), bassBoost: Float, version: UInt64)? {
        guard os_unfair_lock_trylock(&lock) else { return nil }
        let out = (enabled, muted, bands, bassBoost, version)
        os_unfair_lock_unlock(&lock)
        return out
    }
}

private struct BiquadCoeffs {
    var b0: Float = 1
    var b1: Float = 0
    var b2: Float = 0
    var a1: Float = 0
    var a2: Float = 0
    var active: Bool = false

    static let bypass = BiquadCoeffs()

    static func peaking(freq: Float, q: Float, dbGain: Float, sampleRate: Float) -> BiquadCoeffs {
        guard abs(dbGain) >= 0.05, sampleRate > 0 else { return .bypass }
        let nyquist = sampleRate * 0.45
        let f = min(max(freq, 20), nyquist)
        let a = powf(10, dbGain / 40)
        let w0 = 2 * Float.pi * f / sampleRate
        let alpha = sinf(w0) / (2 * q)
        let cosW0 = cosf(w0)
        let b0 = 1 + alpha * a
        let b1 = -2 * cosW0
        let b2 = 1 - alpha * a
        let a0 = 1 + alpha / a
        let a1 = -2 * cosW0
        let a2 = 1 - alpha / a
        return BiquadCoeffs(b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0, active: true)
    }

    static func lowShelf(freq: Float, q: Float, dbGain: Float, sampleRate: Float) -> BiquadCoeffs {
        guard abs(dbGain) >= 0.05, sampleRate > 0 else { return .bypass }
        let nyquist = sampleRate * 0.45
        let f = min(max(freq, 20), nyquist)
        let a = powf(10, dbGain / 40)
        let w0 = 2 * Float.pi * f / sampleRate
        let cosW0 = cosf(w0)
        let alpha = sinf(w0) / (2 * q)
        let beta = 2 * sqrtf(a) * alpha
        let b0 = a * ((a + 1) - (a - 1) * cosW0 + beta)
        let b1 = 2 * a * ((a - 1) - (a + 1) * cosW0)
        let b2 = a * ((a + 1) - (a - 1) * cosW0 - beta)
        let a0 = (a + 1) + (a - 1) * cosW0 + beta
        let a1 = -2 * ((a - 1) + (a + 1) * cosW0)
        let a2 = (a + 1) + (a - 1) * cosW0 - beta
        return BiquadCoeffs(b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0, active: true)
    }
}

private final class TapContext: @unchecked Sendable {
    private static let maxChannels = 8
    private static let stageCount = 6 // 5 peaking bands + 1 low-shelf bass boost

    private let shared: SharedEQParameters
    private var sampleRate: Float = 44100
    private var isFloat32PCM = false
    private var expectedChannels = 2

    private var appliedVersion: UInt64 = 0
    private var isEnabled = false
    private var isMuted = false
    private var coeffs = [BiquadCoeffs](repeating: .bypass, count: TapContext.stageCount)
    // Preallocated Direct Form II Transposed filter states: stage * maxChannels + channel
    private var z1 = [Float](repeating: 0, count: TapContext.stageCount * TapContext.maxChannels)
    private var z2 = [Float](repeating: 0, count: TapContext.stageCount * TapContext.maxChannels)

    init(shared: SharedEQParameters) {
        self.shared = shared
    }

    func prepare(format: AudioStreamBasicDescription) {
        sampleRate = format.mSampleRate > 0 ? Float(format.mSampleRate) : 44100
        expectedChannels = max(1, min(Int(format.mChannelsPerFrame), Self.maxChannels))
        isFloat32PCM = format.mFormatID == kAudioFormatLinearPCM
            && (format.mFormatFlags & kAudioFormatFlagIsFloat) != 0
            && format.mBitsPerChannel == 32
        appliedVersion = 0
        resetState()
    }

    func resetState() {
        for i in z1.indices {
            z1[i] = 0
            z2[i] = 0
        }
    }

    private func refreshCoefficientsIfNeeded() {
        guard let snap = shared.trySnapshot(), snap.version != appliedVersion else { return }
        appliedVersion = snap.version
        isEnabled = snap.enabled
        isMuted = snap.muted
        guard snap.enabled else {
            for i in 0..<Self.stageCount { coeffs[i] = .bypass }
            return
        }
        let b = snap.bands
        let freqs: [Float] = [60, 230, 910, 3600, 14000]
        let gains: [Float] = [b.0, b.1, b.2, b.3, b.4]
        for i in 0..<5 {
            coeffs[i] = BiquadCoeffs.peaking(freq: freqs[i], q: 1.4, dbGain: gains[i], sampleRate: sampleRate)
        }
        let bassDb = (snap.bassBoost / 100.0) * 12.0
        coeffs[5] = BiquadCoeffs.lowShelf(freq: 80, q: 0.7071, dbGain: bassDb, sampleRate: sampleRate)
    }

    func process(_ bufferListInOut: UnsafeMutablePointer<AudioBufferList>, frameCount: Int) {
        refreshCoefficientsIfNeeded()
        guard isFloat32PCM else { return }
        if isMuted {
            let abl = UnsafeMutableAudioBufferListPointer(bufferListInOut)
            for i in 0..<abl.count {
                guard let raw = abl[i].mData else { continue }
                let chs = abl.count == 1 ? max(1, min(Int(abl[i].mNumberChannels), Self.maxChannels)) : 1
                let total = frameCount * chs
                let samples = raw.assumingMemoryBound(to: Float.self)
                for j in 0..<total { samples[j] = 0 }
            }
            return
        }
        guard isEnabled else { return }
        guard coeffs.contains(where: \.active) else { return }

        let abl = UnsafeMutableAudioBufferListPointer(bufferListInOut)
        if abl.count == 1 {
            // Interleaved PCM
            let buf = abl[0]
            let chCount = max(1, min(Int(buf.mNumberChannels), Self.maxChannels))
            guard let raw = buf.mData else { return }
            let samples = raw.assumingMemoryBound(to: Float.self)
            for f in 0..<frameCount {
                let base = f * chCount
                for ch in 0..<chCount {
                    samples[base + ch] = filterSample(samples[base + ch], channel: ch)
                }
            }
        } else {
            // Non-interleaved PCM (1 channel per AudioBuffer)
            let bufCount = min(abl.count, Self.maxChannels)
            for ch in 0..<bufCount {
                guard let raw = abl[ch].mData else { continue }
                let samples = raw.assumingMemoryBound(to: Float.self)
                for f in 0..<frameCount {
                    samples[f] = filterSample(samples[f], channel: ch)
                }
            }
        }
    }

    @inline(__always)
    private func filterSample(_ input: Float, channel: Int) -> Float {
        var x = input
        for stage in 0..<Self.stageCount {
            let c = coeffs[stage]
            if !c.active { continue }
            let idx = stage * Self.maxChannels + channel
            let y = c.b0 * x + z1[idx]
            z1[idx] = c.b1 * x - c.a1 * y + z2[idx]
            z2[idx] = c.b2 * x - c.a2 * y
            x = y
        }
        // C1-smooth soft knee limiter near 0 dBFS so strong boosts never exceed [-1.0, 1.0].
        if x > 0.98 { return 0.98 + 0.02 * tanhf((x - 0.98) / 0.02) }
        if x < -0.98 { return -0.98 + 0.02 * tanhf((x + 0.98) / 0.02) }
        return x
    }
}

// MARK: - Headless DSP Verification (Zero Audio Output)

extension AudioEqualizer {
    private nonisolated static func makeAsbd(sampleRate: Double, channels: UInt32, interleaved: Bool) -> AudioStreamBasicDescription {
        let bytesPerSample = UInt32(MemoryLayout<Float>.size)
        let bytesPerFrame = interleaved ? bytesPerSample * channels : bytesPerSample
        var flags = kAudioFormatFlagIsFloat | kAudioFormatFlagIsPacked
        if !interleaved { flags |= kAudioFormatFlagIsNonInterleaved }
        return AudioStreamBasicDescription(
            mSampleRate: sampleRate,
            mFormatID: kAudioFormatLinearPCM,
            mFormatFlags: flags,
            mBytesPerPacket: bytesPerFrame,
            mFramesPerPacket: 1,
            mBytesPerFrame: bytesPerFrame,
            mChannelsPerFrame: channels,
            mBitsPerChannel: 32,
            mReserved: 0
        )
    }

    private nonisolated static func runBuffer(
        ctx: TapContext,
        channels: Int,
        interleaved: Bool,
        input: [[Float]]
    ) -> [[Float]] {
        let frames = input[0].count
        if interleaved {
            var bufData = [Float](repeating: 0, count: frames * channels)
            for f in 0..<frames {
                for ch in 0..<channels { bufData[f * channels + ch] = input[ch][f] }
            }
            bufData.withUnsafeMutableBytes { raw in
                var abl = AudioBufferList(
                    mNumberBuffers: 1,
                    mBuffers: AudioBuffer(
                        mNumberChannels: UInt32(channels),
                        mDataByteSize: UInt32(raw.count),
                        mData: raw.baseAddress
                    )
                )
                ctx.process(&abl, frameCount: frames)
            }
            var out = [[Float]](repeating: [Float](repeating: 0, count: frames), count: channels)
            for f in 0..<frames {
                for ch in 0..<channels { out[ch][f] = bufData[f * channels + ch] }
            }
            return out
        } else {
            var ptrs: [UnsafeMutablePointer<Float>] = []
            ptrs.reserveCapacity(channels)
            for ch in 0..<channels {
                let p = UnsafeMutablePointer<Float>.allocate(capacity: frames)
                input[ch].withUnsafeBufferPointer { src in
                    if let base = src.baseAddress {
                        p.initialize(from: base, count: frames)
                    }
                }
                ptrs.append(p)
            }
            defer {
                for p in ptrs {
                    p.deinitialize(count: frames)
                    p.deallocate()
                }
            }
            let ablPtr = AudioBufferList.allocate(maximumBuffers: channels)
            defer { free(ablPtr.unsafeMutablePointer) }
            for ch in 0..<channels {
                ablPtr[ch] = AudioBuffer(
                    mNumberChannels: 1,
                    mDataByteSize: UInt32(frames * MemoryLayout<Float>.size),
                    mData: UnsafeMutableRawPointer(ptrs[ch])
                )
            }
            ctx.process(ablPtr.unsafeMutablePointer, frameCount: frames)
            return ptrs.map { Array(UnsafeBufferPointer(start: $0, count: frames)) }
        }
    }

    nonisolated static func runDspSelfTest() -> (passed: Bool, summary: String) {
        var notes: [String] = []
        let rates: [Double] = [44100, 48000]
        let layouts: [(channels: Int, interleaved: Bool, label: String)] = [
            (1, true, "mono-interleaved"),
            (2, true, "stereo-interleaved"),
            (2, false, "stereo-noninterleaved"),
        ]

        // 1. Flat mode (both disabled and enabled-all-zero): bit-exact passthrough
        for sr in rates {
            for lay in layouts {
                for enabled in [false, true] {
                    let params = SharedEQParameters()
                    params.update(enabled: enabled, bands: [0, 0, 0, 0, 0], bassBoost: 0)
                    let ctx = TapContext(shared: params)
                    ctx.prepare(format: makeAsbd(sampleRate: sr, channels: UInt32(lay.channels), interleaved: lay.interleaved))
                    let frames = 1024
                    let inp: [[Float]] = (0..<lay.channels).map { ch in
                        (0..<frames).map { i in
                            let t = Float(i) / Float(sr)
                            return 0.45 * sinf(2 * .pi * 60 * t + Float(ch) * 0.3)
                                + 0.35 * sinf(2 * .pi * 3600 * t)
                        }
                    }
                    let out = runBuffer(ctx: ctx, channels: lay.channels, interleaved: lay.interleaved, input: inp)
                    var maxDiff: Float = 0
                    for ch in 0..<lay.channels {
                        for i in 0..<frames {
                            let d = abs(out[ch][i] - inp[ch][i])
                            if d.isNaN { return (false, "NaN in flat \(sr) \(lay.label)") }
                            if d > maxDiff { maxDiff = d }
                        }
                    }
                    if maxDiff != 0 {
                        return (false, "Flat not bit-exact at \(sr) \(lay.label) enabled=\(enabled): maxDiff=\(maxDiff)")
                    }
                }
            }
        }
        notes.append("flat=bit-exact(maxDiff=0)")

        // 2. Boosted across mono/stereo, 44.1/48kHz, interleaved/non-interleaved + limiter check
        var worstBoostMaxAbs: Float = 0
        var minLowGainRatio: Float = .greatestFiniteMagnitude
        for sr in rates {
            for lay in layouts {
                let params = SharedEQParameters()
                params.update(enabled: true, bands: [12, 0, 0, 12, 0], bassBoost: 80)
                let ctx = TapContext(shared: params)
                ctx.prepare(format: makeAsbd(sampleRate: sr, channels: UInt32(lay.channels), interleaved: lay.interleaved))
                let frames = 4096
                let inp: [[Float]] = (0..<lay.channels).map { ch in
                    (0..<frames).map { i in
                        let t = Float(i) / Float(sr)
                        return 0.1 * sinf(2 * .pi * 60 * t + Float(ch) * 0.1)
                    }
                }
                let out = runBuffer(ctx: ctx, channels: lay.channels, interleaved: lay.interleaved, input: inp)
                var inRms: Float = 0
                var outRms: Float = 0
                for ch in 0..<lay.channels {
                    for i in 0..<frames {
                        let v = out[ch][i]
                        if v.isNaN || v.isInfinite { return (false, "NaN/Inf in boosted \(sr) \(lay.label)") }
                        worstBoostMaxAbs = max(worstBoostMaxAbs, abs(v))
                        if i >= frames / 2 {
                            inRms += inp[ch][i] * inp[ch][i]
                            outRms += v * v
                        }
                    }
                }
                let ratio = sqrtf(outRms / max(inRms, 1e-12))
                minLowGainRatio = min(minLowGainRatio, ratio)
                if ratio < 3.0 {
                    return (false, "Boost too weak at 60Hz (\(sr) \(lay.label)): gainRatio=\(ratio)")
                }
            }
        }
        notes.append(String(format: "boost60HzMinRatio=%.2fx", minLowGainRatio))

        // 3. Extreme overdrive (+15dB all bands + 100% bassBoost on 0.9 multi-tone) -> limiter <= 1.0
        var extremeMaxAbs: Float = 0
        for sr in rates {
            for lay in layouts {
                let params = SharedEQParameters()
                params.update(enabled: true, bands: [15, 15, 15, 15, 15], bassBoost: 100)
                let ctx = TapContext(shared: params)
                ctx.prepare(format: makeAsbd(sampleRate: sr, channels: UInt32(lay.channels), interleaved: lay.interleaved))
                let frames = 2048
                let inp: [[Float]] = (0..<lay.channels).map { _ in
                    (0..<frames).map { i in
                        let t = Float(i) / Float(sr)
                        return 0.55 * sinf(2 * .pi * 60 * t) + 0.35 * sinf(2 * .pi * 1000 * t)
                    }
                }
                let out = runBuffer(ctx: ctx, channels: lay.channels, interleaved: lay.interleaved, input: inp)
                for ch in 0..<lay.channels {
                    for v in out[ch] {
                        if v.isNaN || v.isInfinite { return (false, "NaN/Inf in extreme boost \(sr) \(lay.label)") }
                        extremeMaxAbs = max(extremeMaxAbs, abs(v))
                        if abs(v) > 1.0 {
                            return (false, "Limiter exceeded 1.0: \(abs(v)) at \(sr) \(lay.label)")
                        }
                    }
                }
            }
        }
        notes.append(String(format: "extremeLimiterMaxAbs=%.5f", extremeMaxAbs))

        // 4. Filter state continuity across chunk boundaries (1x2048 vs 4x512)
        var maxChunkDiff: Float = 0
        for lay in layouts {
            let sr = 48000.0
            let frames = 2048
            let inp: [[Float]] = (0..<lay.channels).map { ch in
                (0..<frames).map { i in
                    let t = Float(i) / Float(sr)
                    return 0.3 * sinf(2 * .pi * 80 * t + Float(ch)) + 0.2 * sinf(2 * .pi * 3600 * t)
                }
            }
            let pWhole = SharedEQParameters()
            pWhole.update(enabled: true, bands: [8, 3, -2, 6, 4], bassBoost: 60)
            let cWhole = TapContext(shared: pWhole)
            cWhole.prepare(format: makeAsbd(sampleRate: sr, channels: UInt32(lay.channels), interleaved: lay.interleaved))
            let wholeOut = runBuffer(ctx: cWhole, channels: lay.channels, interleaved: lay.interleaved, input: inp)

            let pChunk = SharedEQParameters()
            pChunk.update(enabled: true, bands: [8, 3, -2, 6, 4], bassBoost: 60)
            let cChunk = TapContext(shared: pChunk)
            cChunk.prepare(format: makeAsbd(sampleRate: sr, channels: UInt32(lay.channels), interleaved: lay.interleaved))
            var chunkOut = [[Float]](repeating: [], count: lay.channels)
            for start in stride(from: 0, to: frames, by: 512) {
                let slice = inp.map { Array($0[start..<(start + 512)]) }
                let piece = runBuffer(ctx: cChunk, channels: lay.channels, interleaved: lay.interleaved, input: slice)
                for ch in 0..<lay.channels { chunkOut[ch].append(contentsOf: piece[ch]) }
            }
            for ch in 0..<lay.channels {
                for i in 0..<frames {
                    maxChunkDiff = max(maxChunkDiff, abs(wholeOut[ch][i] - chunkOut[ch][i]))
                }
            }
        }
        if maxChunkDiff >= 1e-6 {
            return (false, "Chunk discontinuity: maxDiff=\(maxChunkDiff)")
        }
        notes.append(String(format: "chunkMaxDiff=%.1e", maxChunkDiff))

        // 5. Muted tap zeroes output under extreme boost
        let pMuted = SharedEQParameters()
        pMuted.setMuted(true)
        pMuted.update(enabled: true, bands: [15, 15, 15, 15, 15], bassBoost: 100)
        let cMuted = TapContext(shared: pMuted)
        cMuted.prepare(format: makeAsbd(sampleRate: 48000, channels: 2, interleaved: true))
        let mutedIn: [[Float]] = [[Float](repeating: 0.5, count: 256), [Float](repeating: -0.5, count: 256)]
        let mutedOut = runBuffer(ctx: cMuted, channels: 2, interleaved: true, input: mutedIn)
        let mutedMax = mutedOut.flatMap { $0 }.map { abs($0) }.max() ?? 0
        if mutedMax != 0 {
            return (false, "Muted tap leaked audio: maxAbs=\(mutedMax)")
        }
        notes.append("mutedMax=0")

        return (true, notes.joined(separator: ", "))
    }
}
