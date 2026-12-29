# BluetoothMic · ESP32-EYE headset for Android

**Status — design only.** This directory has no buildable firmware yet.

The goal is to use the original ESP32-EYE microphone during a phone or Zoom call. The board would act as a Bluetooth Classic Hands-Free Profile (HFP) client. Android would act as the audio gateway. Pairing and call routing use the phone’s Bluetooth settings, so the first prototype needs no companion app.

## First prototype

1. Start a standalone ESP-IDF project from Espressif’s [hands-free client example](https://github.com/espressif/esp-idf/tree/master/examples/bluetooth/bluedroid/classic_bt/hfp_hf). Verify pairing and a hands-free connection before adding microphone code.
2. Enable voice over HCI for application access to call audio. Log the negotiated codec and audio connection state. Confirm that Android opens a call audio link.
3. Reuse the [EyeMic](../EyeMic/README.md) acquisition approach. Use GPIO26 for BCLK, GPIO32 for WS and GPIO33 for data. Read both 32-bit slots and extract the left slot. Feed mono PCM through a bounded queue at the negotiated voice rate.
4. Start acquisition when the audio link opens. Stop on disconnect. Test reconnection and confirm with a remote listener that the board supplies the audio.

## Call playback is a separate requirement

HFP carries audio in both directions. Android may send the other participant’s voice to the board as well. Test the return path early. If the phone cannot route playback separately, plan an external audio output and verify pin availability before wiring it. Test Zoom separately from a phone call.

## Planned files

Keep the ESP-IDF build configuration, Bluetooth connection handling, microphone driver and audio buffering in this directory. Leave EyeMic and [VirtualMic](../VirtualMic/README.md) independently buildable.

See the [Espressif HFP client API](https://docs.espressif.com/projects/esp-idf/en/latest/esp32/api-reference/bluetooth/esp_hf_client.html) for connection events and audio callbacks.
