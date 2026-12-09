# Submitting to Light

Light builds tools from a public GitHub repo and reviews them before they go in the Tool Library. Their steps are in [README.md](README.md#submitting-your-tool). This is our checklist.

## Before submitting

- [ ] Everything is merged into `main` and the Tool check is green
- [ ] Light's latest SDK is merged in ([DEVELOPING.md](DEVELOPING.md#updating-lights-sdk))
- [ ] It builds against the SDK version Light's server uses ([DEVELOPING.md](DEVELOPING.md#lights-rules))
- [ ] Tried the release APK with a real radio: connecting, a wrong address, the radio going away and coming back, channel and direct messages both ways, delivery status, nodes, trace route, renaming, a radio setting change, sharing channels, notifications, Forget radio, About
- [ ] Checked both screen sizes
- [ ] Raised `versionCode` in `tool/lighttool.toml` and updated `versionName`
- [ ] `id` is `com.zachgrosser.mesh` and `serverPackage` is `com.lightos`
- [ ] About still describes what Mesh sends and stores, and says it isn't affiliated with Meshtastic
- [ ] Fits Light's [Tool Guidelines](TOOL_GUIDELINES.md)

## On Light's dashboard

1. At [dashboard.thelightphone.com](https://dashboard.thelightphone.com), turn on developer mode under Settings → Account → Developer Account.
2. Manage Custom Tools → Submit New Tool, with `https://github.com/zachgrosser/light-phone-mesh`.
3. Add a screenshot or two from the emulator, using `scripts/fake-radio.py` so no real names or places show.
4. Submit a build with a tag made on `main`:
   ```bash
   git tag mesh-v0.1.0 && git push origin mesh-v0.1.0
   ```
5. If the build fails, the dashboard shows why. Once it works, Light reviews it and emails feedback. Questions go to tools@thelightphone.com.

## Listing text

> Mesh is an app for connecting your Light Phone to LoRa devices. A LoRa device to pair is required. Mesh is currently built for Meshtastic; MeshCore may be supported as well in the future (looking for testers). No ads or tracking. Not affiliated with or endorsed by Meshtastic.
