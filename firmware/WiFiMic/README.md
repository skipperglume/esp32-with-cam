# WiFiMic · ESP32-EYE audio over a local network

**Status — design only.** No firmware or receiver is implemented here yet.

The goal is to stream the onboard microphone to a laptop or a future EyeMicAndroid app for playback, recording and signal analysis. A receiver can use the samples inside its own app. This stream alone does not register a microphone for other Android apps. See [BluetoothMic](../BluetoothMic/README.md) for call integration.

## Proposed first stream

Use the [EyeMic](../EyeMic/README.md) left-slot acquisition settings. Start with one fixed format so that an independent receiver can detect packet loss and check the sample clock.

| Parameter | Initial choice |
|---|---|
| Transport | Unicast UDP to one explicitly configured receiver |
| Audio | 16,000 Hz, mono, signed 16-bit little-endian PCM |
| Packet interval | 20 ms, or 50 packets per second |
| Payload | 320 samples, 640 bytes |
| Proposed header | Two unsigned 32-bit integers in network byte order, sequence number followed by first sample index |
| Total datagram payload | 648 bytes including the header |

Start both counters at zero. Increment the sequence number by one and the sample index by 320 per packet. The receiver can use these counters to identify gaps and insert silence to preserve recording duration.

## Implementation and verification

1. Create a standalone firmware project. Keep network credentials out of version control. Start idle and require an explicit start action. Stop transmission on disconnect or session timeout.
2. First send synthetic test samples to a laptop. Verify byte order, sample rate, packet sequence and a five-second WAV containing 80,000 samples in a loss-free run.
3. Add a small receiver buffer for jitter. Track late, missing and reordered packets. Compare latency and drop counts under varying Wi-Fi conditions.
4. Protect the audio transport and authenticate the receiver before sending private audio. Plain UDP exposes microphone data to anyone able to observe the traffic.
5. Connect live microphone acquisition and implement the same packet decoder in the Android app. Keep the receiver code outside this firmware directory.
