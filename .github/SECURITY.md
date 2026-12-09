# Security

If you find a security problem in Mesh, please report it privately: go to the **Security** tab and choose **Report a vulnerability**. Don't include real channel keys.

Issues with Light's SDK go to Light, and issues with Meshtastic's firmware or protocol go to [Meshtastic](https://github.com/meshtastic/firmware/security).

## What Mesh does with your data

- The radio's address, your messages and a few settings are stored only in Mesh's private storage on the phone. "Forget radio" in Settings deletes them.
- Mesh talks only to the radio at that address, over your local network. The connection isn't encrypted, the same as Meshtastic's own network clients, so use a network you trust.
- Messages go out over LoRa encrypted with the channel's key, or the other node's key for direct messages. The default channel's key is public.
- The channel QR code contains the channel keys. Only show it to people you want on those channels.
