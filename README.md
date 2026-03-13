<p align="center">
  <img src="logo.svg" alt="offpost" width="100" />
</p>

<h1 align="center">offpost</h1>

<p align="center"><strong>Encrypted peer-to-peer messaging over Bluetooth — no internet, no servers, no accounts.</strong></p>

<p align="center">
  <img alt="Android" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" />
  <img alt="Bluetooth LE" src="https://img.shields.io/badge/Transport-Bluetooth%20LE-0082FC" />
  <img alt="E2E Encrypted" src="https://img.shields.io/badge/Encryption-Noise%20XX-7B61FF" />
  <img alt="License" src="https://img.shields.io/badge/License-MIT-lightgrey" />
</p>

---

offpost turns nearby Android phones into a self-healing mesh network. Messages hop from device to device through Bluetooth, so they reach people even when there's no Wi-Fi or mobile signal. Every message is end-to-end encrypted. Nothing touches a server.

---

## What it does

- **Chat without infrastructure.** Works in areas with no connectivity: remote locations, crowded events, power outages, or anywhere you'd rather not rely on a carrier.
- **Reaches beyond direct range.** Phones in between automatically relay messages, extending range with every device in the mesh.
- **End-to-end encrypted by default.** Direct messages use the [Noise Protocol](https://noiseprotocol.org/) — the same family of cryptography used in Signal — so only the intended recipient can read them.
- **No accounts or phone numbers.** Each device gets a random, ephemeral ID on every launch. There's nothing to sign up for.
- **Open protocol.** The mesh protocol is documented and the full source is here.

---

## How it works

Each phone continuously broadcasts a short Bluetooth beacon so nearby devices can find it. When you send a message, it gets encrypted, split into small packets if needed, and flooded through the mesh — each device in range relays it exactly once until it reaches the destination. The network self-organises: no configuration, no pairing, no central node.

```
Your phone  →  nearby phone  →  another phone  →  recipient
              (relay)            (relay)
```

Direct messages use a mutual-authentication handshake before any content is exchanged, so both sides verify each other's identity before the encrypted channel opens.

---

## Getting started

### Requirements

- Android 8.0 or newer (API 26+)
- Bluetooth LE hardware (all modern Android phones have this)
- At least two physical devices to test — the Android emulator does not support Bluetooth

### Install

Download the latest APK from [Releases](../../releases) and install it on your Android device. You may need to allow installation from unknown sources in your device settings.

### Build from source

```bash
git clone https://github.com/your-org/offpost-android
cd offpost-android
./gradlew installDebug
```

Build tools needed: Android Studio Hedgehog or newer, JDK 17–25. The Gradle wrapper is included.

### Permissions

On first launch the app requests Bluetooth permissions. These are required to advertise and scan for nearby devices. No location data is stored or transmitted.

| Android version | Permissions requested |
|-----------------|-----------------------|
| Android 12 and above | Bluetooth Scan, Advertise, Connect |
| Android 8–11 | Location (required by Android for BLE scanning) |

---

## Using the app

1. **Launch** on two or more devices within Bluetooth range (~10–30 m).
2. The mesh starts automatically once permissions are granted. The toolbar shows how many peers are visible.
3. **Broadcast** ("Everyone") sends to all devices in the mesh — no encryption, everyone can read it.
4. **Direct message** — open the side drawer (swipe right or tap ☰), tap a peer. The app performs a cryptographic handshake and shows "Connecting…" until the secure channel is ready. Then type and send.
5. Messages relay automatically through any devices in between, so direct range doesn't limit who you can reach.

---

## Privacy and security

| Property | Detail |
|----------|--------|
| Direct message encryption | Noise_XX with X25519 key exchange, ChaCha20-Poly1305 AEAD |
| Authentication | Mutual — both sides verify the other before exchanging any content |
| Identity | Random per-boot ID derived from a UUID via BLAKE3; no persistent identity |
| Metadata | Sender and recipient IDs are visible in packet headers to relaying nodes; message content is not |
| Broadcasts | Not encrypted — intended for open group announcements |
| Server | None. No data leaves the local Bluetooth mesh |

**Broadcast messages are not encrypted** and should be treated as public within the mesh.

---

## Range and limitations

- Bluetooth LE range is typically 10–30 metres between two devices. Each relay hop extends this.
- Message delivery is best-effort. There are no acknowledgements or retries at the protocol level.
- A fresh identity is generated on every app launch. There is no persistent contact list.
- Maximum message size after encryption and fragmentation reassembly: several kilobytes. Not suited for file transfer.

---

## For developers

### Protocol stack

```
┌──────────────────────────────┐
│  Application (plaintext)     │
├──────────────────────────────┤
│  Layer 4 — Noise XX crypto   │  mutual auth, AEAD encryption
├──────────────────────────────┤
│  Layer 3 — Fragmentation     │  split / reassemble for MTU
├──────────────────────────────┤
│  Layer 2 — Epidemic Flood    │  deterministic broadcast routing
├──────────────────────────────┤
│  Layer 1 — Topology Beacon   │  neighbor discovery
├──────────────────────────────┤
│  BLE transport (251 B MTU)   │
└──────────────────────────────┘
```

Beacons travel in the BLE scan response (18 bytes, one hop). Data frames travel over GATT connections using Data Length Extension for a 251-byte effective MTU.

### Source layout

```
app/src/main/java/com/offpost/mesh/
├── MainActivity.kt             UI — chat view, drawer, connection state
├── MainViewModel.kt            State management, peer tracking
├── ui/
│   ├── ChatMessage.kt          Message model
│   ├── Peer.kt                 Peer model
│   ├── ChatAdapter.kt          RecyclerView adapter for messages
│   └── PeerAdapter.kt          RecyclerView adapter for drawer peer list
├── ble/
│   └── BleTransport.kt         BLE advertiser, scanner, GATT server + client
└── protocol/
    ├── Constants.kt            Protocol constants and BLE UUIDs
    ├── Blake3.kt               Minimal BLAKE3 for NodeID derivation
    ├── NodeIdentity.kt         Ephemeral NodeID: UUIDv4 → BLAKE3 → u64
    ├── WireFormats.kt          Encode / decode BEACON, Topology, Fragment headers
    ├── MeshNode.kt             Protocol orchestrator
    ├── layer1/                 Neighbor discovery and beacon scheduling
    ├── layer2/                 Flood routing and duplicate suppression
    ├── layer3/                 Fragmentation and reassembly
    └── layer4/                 Noise XX handshake and transport cipher
```

### Key protocol constants

| Constant | Value | Notes |
|----------|-------|-------|
| BLE MTU | 251 bytes | Via Data Length Extension |
| Max fragment payload | 204 bytes | After headers |
| TTL | 30 hops | Decremented each relay |
| Beacon interval | 10 s ± 2 s | Randomised to reduce collisions |
| Neighbor expiry | 30 s | Removed if no beacon received |
| Seen-set capacity | 256 entries, 60 s TTL | Prevents re-forwarding |

### Dependencies

| Library | Purpose |
|---------|---------|
| `com.github.rweather:noise-java` | Noise XX — X25519, ChaCha20-Poly1305, BLAKE2s |
| `androidx.recyclerview:recyclerview` | Chat and peer list |
| `androidx.lifecycle:lifecycle-viewmodel-ktx` | ViewModel + coroutine scope |
| `kotlinx.coroutines:coroutines-android` | Async beacon scheduling |
| AndroidX Core / AppCompat / Material | Standard Android UI |

---

## Contributing

Pull requests are welcome. Please open an issue first for anything beyond small fixes so we can discuss the approach.

## License

MIT
