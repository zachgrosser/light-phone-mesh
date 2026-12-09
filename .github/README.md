# Mesh

Mesh is an app for connecting your Light Phone to LoRa devices. A LoRa device to pair is required. Mesh is currently built for Meshtastic; MeshCore may be supported as well in the future (looking for testers). No ads or tracking. Not affiliated with or endorsed by Meshtastic.

With a [Meshtastic](https://meshtastic.org) radio, you can read and send messages on your mesh's channels, message people directly, see who's around, trace routes, and change your radio's basic settings, all from your Light Phone.

> [!WARNING]
> **Wi‑Fi only, for now.** Light Phone tools can't use Bluetooth or USB, so Mesh connects to the radio over Wi‑Fi. That means a radio with Wi‑Fi (most ESP32 boards, like Heltec V3 or T-Beam) on the same network as the phone. Radios without Wi‑Fi, like the RAK4631, T‑Echo and T1000‑E, can't connect. This is the biggest open problem; see [#2](https://github.com/zachgrosser/light-phone-mesh/issues/2).

Mesh only talks to your radio. No ads, no tracking, nothing sent to the internet.

More on how it works and how to set it up: [tool/README.md](../tool/README.md)

## Getting started

- [DEVELOPING.md](../DEVELOPING.md): set up Android Studio and Light's emulator, run the tests, try Mesh with a pretend radio
- [CONTRIBUTING.md](CONTRIBUTING.md): how to help
- [COLLABORATING.md](../COLLABORATING.md): branches, pull requests, forks
- [SUBMITTING.md](../SUBMITTING.md): sending a release to Light

## About this repo

This is a copy of [Light's SDK](https://github.com/lightphone/light-sdk) with Mesh added in `tool/`. We only edit `tool/`, `scripts/`, `.github/` and our own guides. Everything else is Light's and gets updated from their repo, so please leave it alone.

Our other Light Phone tools live in their own repos: [Wiki](https://github.com/zachgrosser/light-phone-tools) and [House](https://github.com/zachgrosser/light-phone-house). Light builds one tool per repo.

## License

Mesh is MIT licensed ([tool/LICENSE](../tool/LICENSE)). Light's SDK is also MIT.

Mesh is not affiliated with or endorsed by Meshtastic LLC or Light. Meshtastic® is a registered trademark of Meshtastic LLC.
