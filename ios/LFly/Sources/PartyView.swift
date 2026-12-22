import AVFoundation
import CoreImage.CIFilterBuiltins
import SwiftUI

/// LFly Party: create one, join nearby or by code, or scan a QR code (`lfly://party?code=...`).
struct PartyView: View {
    @Environment(PartyManager.self) private var party
    @Environment(PhoneTheme.self) private var theme
    @State private var typed = ""
    @State private var scanningQR = false

    var body: some View {
        List {
            Group {
                if party.role == .host { hostSections } else if party.inParty { guestSections } else { startSections }
                if party.isActive { nudgeSection }
            }
            .listRowBackground(theme.glassTint)
        }
        .phonePage()
        .tint(theme.accent)
        // Role, guests and nearby parties change from the network: sections and rows animate in.
        .animation(theme.fade(Motion.smooth), value: party.role)
        .animation(theme.fade(Motion.smooth), value: party.guests.map(\.id))
        .animation(theme.fade(Motion.smooth), value: party.found.map(\.id))
        .animation(theme.fade(Motion.crossfade), value: party.syncReady)
        .animation(theme.fade(Motion.crossfade), value: party.busy)
        .sensoryFeedback(.success, trigger: party.isActive) { _, active in active }
        .sensoryFeedback(.impact(weight: .light), trigger: party.guests.count) { old, new in new > old }
        .navigationTitle(L10n.t("LFly Party"))
        .navigationBarTitleDisplayMode(.inline)
        .alert(L10n.t("LFly Party"), isPresented: Binding(get: { party.error != nil }, set: { if !$0 { party.error = nil } })) {
            Button(L10n.t("OK"), role: .cancel) {}
        } message: {
            Text(party.error ?? "")
        }
        .sheet(isPresented: $scanningQR) {
            QRScannerSheet { codeOrUri in
                scanningQR = false
                if let code = PartyCode.parse(uri: codeOrUri) ?? PartyCode.normalize(codeOrUri) {
                    _ = party.join(code: code)
                } else {
                    party.error = "Codice non valido"
                }
            }
        }
    }

    // MARK: Not in a party (or still looking)

    @ViewBuilder private var startSections: some View {
        Section {
            Button { party.startHosting() } label: {
                Label(L10n.t("Crea un Party"), systemImage: "party.popper.fill")
                    .lflyBounce(party.role)
            }
            .disabled(party.role != .idle)
        } footer: {
            Text("Chi è vicino si unisce e ascolta la stessa musica, in sincrono. Ogni telefono scarica il brano da sé.")
        }
        Section(L10n.t("Unisciti con un codice")) {
            HStack {
                TextField("Codice", text: $typed)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .font(.body.monospaced())
                    .onSubmit(joinTyped)
                Button("Unisciti", action: joinTyped)
                    .disabled(PartyCode.normalize(typed) == nil)
            }
            Button { scanningQR = true } label: {
                Label(L10n.t("Scansiona QR"), systemImage: "qrcode.viewfinder")
            }
        }
        Section {
            if party.role == .guest {
                if party.found.isEmpty {
                    Label("Cerco Party vicini…", systemImage: "dot.radiowaves.left.and.right")
                        .foregroundStyle(.secondary)
                        .symbolEffect(.variableColor.iterative.reversing, isActive: !theme.motionReduced)
                }
                ForEach(party.found) { f in
                    Button { party.join(f.id) } label: {
                        HStack {
                            Label(f.code, systemImage: "person.3.fill").font(.body.monospaced())
                            Spacer()
                            if party.busy { ProgressView() }
                        }
                    }
                }
                Button(L10n.t("Smetti di cercare"), role: .cancel) { party.stopDiscovery() }
            } else {
                Button { party.startDiscovery() } label: {
                    Label(L10n.t("Cerca Party vicini"), systemImage: "dot.radiowaves.left.and.right")
                }
            }
        } header: {
            Text("Vicino a te")
        }
    }

    private func joinTyped() {
        if party.join(code: typed) { typed = "" } else { party.error = "Codice non valido" }
    }

    // MARK: Host

    @ViewBuilder private var hostSections: some View {
        Section {
            VStack(spacing: 12) {
                if let code = party.code {
                    if let qr = Self.qr(PartyCode.uri(code, hostNick: party.selfNick)) {
                        Image(uiImage: qr)
                            .interpolation(.none)
                            .resizable()
                            .frame(width: 180, height: 180)
                            .padding(10)
                            .background(.white, in: .rect(cornerRadius: 12))
                            .accessibilityLabel("Codice QR del Party")
                            .transition(theme.transition(.lflyAppear))
                    }
                    Text(code)
                        .font(.largeTitle.monospaced().bold())
                        .tracking(4)
                        .textSelection(.enabled)
                        .transition(theme.transition(.lflyLift))
                }
                HStack(spacing: 6) {
                    if !party.busy && !party.guests.isEmpty {
                        Circle().fill(Color.green).frame(width: 7, height: 7)
                            .lflyLivePulse()
                            .transition(theme.transition(.lflyPop))
                    }
                    Text(party.busy ? "Avvio…" : party.guests.isEmpty ? "In attesa degli ospiti" : "Live")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .contentTransition(.opacity)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 8)
            .animation(theme.fade(Motion.emphasizedSpring), value: party.code)
            .animation(theme.fade(Motion.crossfade), value: party.guests.isEmpty)
        }
        Section("Ospiti") {
            if party.guests.isEmpty {
                Text("Nessuno ancora: fai inquadrare il QR o dai il codice.").foregroundStyle(.secondary)
            }
            ForEach(party.guests) { g in
                Label(g.nick, systemImage: "iphone")
                    .transition(theme.transition(.lflyLift))
            }
        }
        Section("Permessi") {
            Toggle("Gli ospiti possono comandare", isOn: Binding(get: { party.allowGuestControl }, set: { party.setAllowGuestControl($0) }))
            Toggle("Gli ospiti possono aggiungere brani", isOn: Binding(get: { party.allowQueueAdd }, set: { party.setAllowQueueAdd($0) }))
        }
        Section {
            Button(L10n.t("Chiudi il Party"), role: .destructive) { party.leave() }
        }
    }

    // MARK: Guest

    @ViewBuilder private var guestSections: some View {
        Section {
            HStack(spacing: 12) {
                Image(systemName: "person.3.fill").font(.title2).foregroundStyle(.tint)
                    .lflyBounce(party.syncReady)
                VStack(alignment: .leading) {
                    Text(party.hostNick ?? "Party").font(.headline)
                    Text(party.syncReady ? "In sincrono" : "Sincronizzo…").font(.subheadline).foregroundStyle(.secondary)
                        .contentTransition(.opacity)
                }
            }
        } footer: {
            Text(party.allowGuestControl ? "I comandi di riproduzione vanno all'host." : "Solo l'host comanda la riproduzione.")
        }
        Section {
            Button(L10n.t("Esci dal Party"), role: .destructive) { party.leave() }
        }
    }

    // MARK: Delay

    private var nudgeSection: some View {
        @Bindable var party = party
        let range = Double(SyncEngine.nudgeRangeMs)
        return Section {
            VStack(alignment: .leading) {
                Text("Ritardo: \(party.nudgeMs) ms").monospacedDigit()
                    .lflyNumeric(party.nudgeMs, countsDown: party.nudgeMs < 0)
                Slider(value: Binding(get: { Double(party.nudgeMs) }, set: { party.nudgeMs = Int64($0.rounded()) }), in: -range...range, step: 10)
            }
        } header: {
            Text("Ritardo cuffie")
        } footer: {
            Text("Se questo telefono suona in anticipo o in ritardo (cuffie Bluetooth, casse), spostalo finché non coincide.")
        }
    }

    private static func qr(_ text: String) -> UIImage? {
        let f = CIFilter.qrCodeGenerator()
        f.message = Data(text.utf8)
        f.correctionLevel = "M"
        guard let out = f.outputImage, let cg = CIContext().createCGImage(out, from: out.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
}

/// Shared AVCaptureSession QR code scanner sheet with clean fallback on Simulator/no-camera devices.
struct QRScannerSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(PhoneTheme.self) private var theme
    let onScanned: (String) -> Void
    @State private var unavailable = false
    /// Set on a successful scan: a check confirms it for a moment before the sheet goes.
    @State private var scanned = false
    /// The delayed hand-off after the check; cancelled if the sheet closes first.
    @State private var pendingScan: Task<Void, Never>?

    var body: some View {
        NavigationStack {
            ZStack {
                if unavailable {
                    ContentUnavailableView(
                        "Fotocamera non disponibile",
                        systemImage: "camera.fill",
                        description: Text("Usa l'inserimento manuale del codice su questo dispositivo.")
                    )
                } else {
                    CameraQRView(onScanned: { value in
                        guard pendingScan == nil else { return }
                        withAnimation(theme.fade(Motion.bouncy)) { scanned = true }
                        pendingScan = Task { @MainActor in
                            try? await Task.sleep(for: .seconds(Motion.emphasized))
                            // Closed during the check: the scan is dropped, nothing joins or adds.
                            guard !Task.isCancelled else { return }
                            onScanned(value)
                        }
                    }, onUnavailable: { unavailable = true })
                        .ignoresSafeArea()
                    viewfinder
                }
            }
            .sensoryFeedback(.success, trigger: scanned) { _, done in done }
            .onDisappear { pendingScan?.cancel() }
            .navigationTitle(L10n.t("Scansiona QR"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L10n.t("Chiudi")) { dismiss() } } }
        }
    }

    /// The frame to aim at: breathes gently while looking, turns into a check on success.
    private var viewfinder: some View {
        ZStack {
            if scanned {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 64, weight: .semibold))
                    .foregroundStyle(.white, Color.green)
                    .lflyBounce(scanned)
                    .transition(theme.transition(.lflyPop))
            } else {
                Group {
                    if theme.motionReduced {
                        RoundedRectangle(cornerRadius: 28).strokeBorder(.white.opacity(0.9), lineWidth: 3)
                    } else {
                        RoundedRectangle(cornerRadius: 28).strokeBorder(.white.opacity(0.9), lineWidth: 3)
                            .phaseAnimator([1, Motion.pressScale]) { c, s in c.scaleEffect(s) } animation: { _ in Motion.viewfinderPulse }
                    }
                }
                .frame(width: 240, height: 240)
                .transition(.opacity)
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

private struct CameraQRView: UIViewControllerRepresentable {
    let onScanned: (String) -> Void
    let onUnavailable: () -> Void

    func makeUIViewController(context: Context) -> ScannerVC {
        let vc = ScannerVC()
        vc.onScanned = onScanned
        vc.onUnavailable = onUnavailable
        return vc
    }

    func updateUIViewController(_ uiViewController: ScannerVC, context: Context) {}

    final class ScannerVC: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
        var onScanned: ((String) -> Void)?
        var onUnavailable: (() -> Void)?
        private var session: AVCaptureSession?
        private var preview: AVCaptureVideoPreviewLayer?
        private var handled = false

        override func viewDidLoad() {
            super.viewDidLoad()
            view.backgroundColor = .black
            guard let device = AVCaptureDevice.default(for: .video),
                  let input = try? AVCaptureDeviceInput(device: device) else {
                onUnavailable?()
                return
            }
            let session = AVCaptureSession()
            guard session.canAddInput(input) else {
                onUnavailable?()
                return
            }
            session.addInput(input)
            let output = AVCaptureMetadataOutput()
            guard session.canAddOutput(output) else {
                onUnavailable?()
                return
            }
            session.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: .main)
            if output.availableMetadataObjectTypes.contains(.qr) {
                output.metadataObjectTypes = [.qr]
            }
            let layer = AVCaptureVideoPreviewLayer(session: session)
            layer.videoGravity = .resizeAspectFill
            layer.frame = view.bounds
            view.layer.addSublayer(layer)
            self.session = session
            self.preview = layer
            DispatchQueue.global(qos: .userInitiated).async { session.startRunning() }
        }

        override func viewDidLayoutSubviews() {
            super.viewDidLayoutSubviews()
            preview?.frame = view.bounds
        }

        override func viewWillDisappear(_ animated: Bool) {
            super.viewWillDisappear(animated)
            session?.stopRunning()
        }

        nonisolated func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
            let value = (metadataObjects.first as? AVMetadataMachineReadableCodeObject)?.stringValue
            MainActor.assumeIsolated {
                guard !handled, let value, !value.isEmpty else { return }
                handled = true
                session?.stopRunning()
                onScanned?(value)
            }
        }
    }
}
