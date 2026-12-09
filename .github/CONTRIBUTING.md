# Contributing

Thanks for wanting to help with Mesh. Bug reports, testing with real radios and code are all welcome.

(The `CONTRIBUTING.md` and `CODE_OF_CONDUCT.md` at the root of the repo are Light's, for their SDK. This one is for Mesh.)

## Where to start

- Found a bug? [Open an issue](https://github.com/zachgrosser/light-phone-mesh/issues/new/choose). Please leave out channel keys and QR codes.
- Want to code? Issues labelled [good first issue](https://github.com/zachgrosser/light-phone-mesh/labels/good%20first%20issue) are small. Leave a comment so we know you're on it.
- Have an idea? Open an issue first. Mesh is meant to stay simple, so it's worth talking it through before building.

## Making a change

1. Fork the repo and make a branch.
2. Set up your machine with [DEVELOPING.md](../DEVELOPING.md).
3. Run the tests and check your screens in `MeshPreviews.kt`:
   ```bash
   ./gradlew :tool:testDebugUnitTest -DlightSdk.toolOnly=true
   ```
4. Open a pull request. We'll review it and the checks will run.

## Things to keep in mind

- Only change `tool/` and our own docs. The rest is Light's SDK.
- Use `editText()` for text entry, so Mesh gets Light's system keyboard. See [DEVELOPING.md](../DEVELOPING.md#lights-rules).
- Changes to the radio need a clear choice, and risky ones a second tap. Factory reset is left out on purpose: it would turn off the radio's Wi‑Fi and leave Mesh unable to reach it.
- Mesh only talks to the radio. No analytics, nothing sent to the internet.
- Protocol changes: Meshtastic's [protobufs](https://github.com/meshtastic/protobufs) are the reference. Mesh has its own small encoder (`Proto.kt`), so add field numbers by hand and add a test.

## AI tools

Fine to use, but you're responsible for what you submit. Make sure you understand your changes and can explain them, and please write issues and PR descriptions yourself.

By contributing you agree your work is MIT licensed, like the rest of Mesh.
