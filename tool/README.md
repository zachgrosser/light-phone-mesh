# Mesh

Off-grid messaging on a Light Phone, through your own [Meshtastic](https://meshtastic.org) radio.

Mesh is not affiliated with or endorsed by Meshtastic LLC. Meshtastic® is a registered trademark of Meshtastic LLC. Mesh is an independent tool that speaks the same open protocol as the official apps.

## What it does

- **Messages.** Every channel on your radio, plus direct messages, in one list with unread counts. Write with Light's keyboard. Your messages show Sending, Sent (a relay heard it), Delivered (the other node confirmed it) or Failed with the reason; tap a failed one to try again. Reactions from other apps show under the message. Messages are saved on the phone.
- **Nodes.** Everyone your radio has heard, favorites first: last heard, hops, and distance when both have a position. Each node has its hardware, role, signal, battery, airtime, uptime, position and sensor readings, and whether direct messages to it are end-to-end encrypted.
- **Node actions.** Message, trace route (with signal at each hop), ask for its position, exchange details, add to favorites, ignore, remove from the list.
- **Your radio.** Change your name and short name, role, region and modem preset. See channels and their encryption, share them as a QR code the Meshtastic apps can scan, see firmware and other details, restart the radio or clear its node list.
- **Notifications** (off by default): for direct messages or all messages, while Mesh is in the background and still connected.

## Setting it up

Light Phone tools can't use Bluetooth or USB, so Mesh talks to the radio over Wi‑Fi using Meshtastic's network API (TCP port 4403). This is Mesh's biggest limitation and needs Light's SDK to change; it's tracked in [#2](https://github.com/zachgrosser/light-phone-mesh/issues/2).

1. In the Meshtastic app on another phone or computer, turn on the radio's Wi‑Fi (Settings → Network) with your network's name and password. On ESP32 radios this turns Bluetooth off.
2. Find the radio's address. It's on the radio's screen if it has one, or in your router's list of devices.
3. Open Mesh on the Light Phone, connected to the same Wi‑Fi, and enter the address. A port other than 4403 goes after a colon, like `192.168.1.20:4404`.

Most ESP32 radios have Wi‑Fi (Heltec V3, LilyGO T-Beam and T3-S3, Station G2 and others). nRF52 radios (RAK4631 without an Ethernet module, T-Echo, T1000-E) don't. A Linux radio running `meshtasticd` works too.

Away from home, the radio and phone still need a shared network, such as a travel router or another phone's hotspot.

## Compared with the Meshtastic Android app

Mesh covers the everyday parts. Some things are left out because Light Phone tools can't do them, and some to keep Mesh simple:

| Not in Mesh | Why |
|---|---|
| Bluetooth and USB connections | Not available to Light Phone tools. Wi‑Fi only ([#2](https://github.com/zachgrosser/light-phone-mesh/issues/2)). |
| Staying connected in the background | Tools can't run background services, so Mesh is connected while LightOS keeps it running. Messages that arrive while it's closed may be missed. |
| Map | No maps in the SDK. Positions and distances are shown as text. |
| Sharing the phone's location | Tools can't use Android's location service. |
| Editing channels and full radio, module and network config | Easy to get wrong on a small screen, and a Wi‑Fi mistake would cut Mesh off from the radio. Use the Meshtastic app for these. |
| Firmware updates, factory reset, remote admin | Risky, and a factory reset turns off Wi‑Fi. |
| Waypoints, telemetry charts, store and forward, range test, MQTT, key verification | Maybe later. |

## How it works

The radio speaks protobuf messages in small frames over TCP. Mesh has its own small protobuf reader and writer instead of a generated library, because Light's allow-list doesn't include protobuf. Field numbers come from Meshtastic's [protobufs](https://github.com/meshtastic/protobufs).

| File | What's in it |
|---|---|
| `Proto.kt` | The protobuf wire format. Unknown fields are kept, so a setting can be changed and sent back without losing the rest. |
| `MeshProtocol.kt` | Frames, `ToRadio` and `FromRadio`, and decoding nodes, positions, telemetry, channels, routes and admin messages. |
| `MeshState.kt` | What the radio has told us (nodes, channels, config) and how each incoming packet changes it and the saved messages. No Android code, so it's unit tested. |
| `Mesh.kt` | The one connection, shared by every screen: connects, asks for the radio's setup, sends heartbeats, reconnects after 3 to 30 seconds, sends messages and admin changes. |
| `RadioLink.kt` | The TCP socket, and parsing what people type as an address. |
| `MeshStore.kt` | `settings.json` (address, what's been read, notifications, names for offline) and `messages.json` (up to 500 per conversation) in Mesh's private storage. |
| `Names.kt`, `HardwareModels.kt` | Readable names for roles, regions, presets and hardware, and formatting. |
| `*Screen.kt`, `MeshUi.kt` | The screens, built from Light's components. `MeshPreviews.kt` shows each at both screen sizes. |

On connecting, Mesh sends `want_config_id` and the radio replies with its node number, node list, channels and config, then `config_complete_id`. Mesh shows Connected from there.

Text messages are sent with `want_ack`. A routing reply from the other node marks a direct message Delivered; one from anyone else marks it Sent.

Changes to our own radio are admin messages addressed to it. Recent firmware wants a session passkey with each change, so Mesh asks for the owner first (the reply carries the passkey) and includes it.

## What leaves the phone

Mesh connects to the address you enter and nothing else. What you send goes out over LoRa through the radio. Nothing goes to the internet, and there are no analytics.

## Tests

```bash
./gradlew :tool:testDebugUnitTest -DlightSdk.toolOnly=true
```

They cover the protobuf code, frames, decoding, delivery states, traceroutes, the share link (checked against the default channel's well-known link), and a sync with a pretend radio over a real socket. `scripts/fake-radio.py` is the same idea for trying the app by hand; see [DEVELOPING.md](../DEVELOPING.md).
