# Migzu's HandyPhone

**Migzu's HandyPhone is a Minecraft mod (Fabric 26.4, 26.3, 1.21.11, 1.21.1 and 1.20.1, NeoForge 1.21.11 and 1.21.1, and Forge 1.20.1) that adds a working smartphone to multiplayer servers:**
texting, group chats, photos and video clips, maps with directions, and voice and video calls (as a Simple Voice Chat addon). Press **Z** and the phone comes out in your hand.

**Download:** [CurseForge](https://www.curseforge.com/minecraft/mc-mods/handyphone) or [Modrinth](https://modrinth.com/mod/handyphone) (use this link: it doesn't show up in Modrinth's search yet).
**Paper plugin:** [CurseForge](https://www.curseforge.com/minecraft/bukkit-plugins/handyphone-server-plugin). **Server guide:** [wiki](../../wiki). **Bugs and ideas:** open an [issue](../../issues).

**Official downloads only:** HandyPhone is published only on [CurseForge](https://www.curseforge.com/minecraft/mc-mods/handyphone) and [Modrinth](https://modrinth.com/mod/handyphone).
Builds from anywhere else, including forks or other sites, are not official, are not supported and may not be safe to install.

## Features
- **Messages and groups:** every player gets a phone number; text anyone on the server, create group chats, save contacts, get notifications,
  record voice messages (with Simple Voice Chat), and receive messages sent while you were offline.
- **Camera and gallery:** take photos without your hand or the HUD, keep them in a gallery and send them in any chat; drag an image from your
  computer, or paste it with Ctrl+V on 26.3 and 26.4.
- **Video clips:** record clips with the game's sound (and nearby voices with Simple Voice Chat), send them in chats or post them on scroll.in.
- **scroll.in:** a shared photo and clip feed for the whole server, with likes, comments and moderation.
- **Map and directions:** see where you are, send your location or a dropped pin, share your live location (15 min, 1 h or 8 h), save places,
  and tap "Go here" to follow an arrow and a beam of light. With squaremap or BlueMap on the server, the map shows the real terrain.
- **Voice and video calls:** with Simple Voice Chat, call any player or a whole group, from anywhere and across dimensions, and turn on the camera.
- **Weather and Music:** see the forecast, and play the game's music discs or your own OGG files, just for you.
- **Four styles:** Classic (2009), Aero (2012), Minimal (2016) and Modern, each with its own sounds.
- **Seven languages:** English, Portuguese, Spanish, French, German, Russian and Turkish.
- **For server owners:** the server stores everything, moderation commands (`/handyphone mute`, `unmute`, `info`, `wipe`), anti-spam limits,
  blocking, and a config file to turn features on or off. Messages are not encrypted: the server owner can read them.

## Requirements
The mod for your version and loader on every player's client: **Fabric 26.4 (also 26.4.1), 26.3, 1.21.11, 1.21.1 or 1.20.1** (with Fabric API), **NeoForge 1.21.11 or 1.21.1** or **Forge 1.20.1**.
Server: the same mod on the same version and loader, **or a Paper 26.4, 26.3 or 1.21.11 server with the [HandyPhone plugin](https://www.curseforge.com/minecraft/bukkit-plugins/handyphone-server-plugin)**. Paper 26.4 itself is still an alpha build.
Optional: Simple Voice Chat (calls and voice messages) and squaremap or BlueMap (map terrain). Works with Sodium and Iris (Oculus and Embeddium on Forge).

## Source layout
`common/` is shared by every version (server, network, phone screens); `paper/` is the Paper plugin; each Minecraft version lives in
`versions/<version>/`, with `mc/` (client code for that game version) and one folder per loader.

## Translations
Turkish was translated by WemmOrange, from the community. Spanish, French, German and Russian were translated with AI and still need native speakers. Found a mistake? See
[TRANSLATING.md](TRANSLATING.md): an issue is enough, no coding needed.

## Source code
The source of each release is here to read: to check what the mod does on your server, learn from it, report bugs or make content that
works with it. **This is not open source.** The code, assets and name are All Rights Reserved, see [LICENSE](LICENSE): forks, ports,
re-uploads and mods built from this code are not allowed and will be taken down. Each release is one commit tagged with its version.

*Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.*
