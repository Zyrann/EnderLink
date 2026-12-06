# EnderLink phase report

**Status:** Windows x64 development build, `0.3.4-dev`. The project targets Minecraft Java 1.21.1 on Java 21 and uses the integrated server to host a singleplayer world. Both computers need the same EnderLink release, Fabric API for 1.21.1, and separate Steam accounts signed in online. Fabric Loader versions may differ, with a minimum of 0.16.14.

The phase began with Steam transport, in-game friends and invites, join codes, and Steam-linked guest login in place. It added compatibility checks, Modrinth installation, per-session resource packs, and safeguards for failures in EnderLink's Minecraft hooks.

## Steam hosting and joining

- The host uses **Open to friends** from the pause menu. Guests can join through **EnderLink Friends**, an in-game invitation, or a copied join code. Closing sharing or leaving the world closes the session. The host's world can keep ticking while its pause menu is open.
- Steam runs in the background. Windows startup can launch Steam silently, and Minecraft displays its status. The setup screen offers a download link, sign-in instructions, and retry. Windows x64 is the supported platform for this build.
- `PeerTransport` provides the transport interface. The Steam backend uses Steam Networking Sockets P2P and can use Steam Datagram Relay. JNA calls Valve's flat sockets exports, and steamworks4j 1.10.0 supplies initialization, friends, and the native DLLs. Minecraft traffic continues through its standard Netty login, encryption, compression, and play pipeline. [Steamworks4j](https://code-disaster.github.io/steamworks4j/) · [Steam Networking Sockets](https://partner.steamgames.com/doc/api/ISteamNetworkingSockets)
- The development build defaults to Spacewar AppID 480. Steam initialization temporarily writes `steam_appid.txt` when needed, respects an existing file, and reports conflicting AppIDs. The packaged JAR omits the temporary file. [Steamworks initialization](https://partner.steamgames.com/doc/sdk/api)
- The host derives a stable guest player UUID from the authenticated Steam identity and uses Minecraft's normal world folder for player data. Hosting tokens, invitations, and sharing selections are session state. No external database or relay service is needed for this design beyond Steam.

## Compatibility and mod installation

- A versioned exchange runs after Steam admission and before Minecraft login. It compares the Minecraft version, loader type, and EnderLink version. It compares versions and SHA-512 hashes for required mod JARs. Join failures report the stage and, when available, a Steam error code.
- **Mods guests need** proposes requirements from namespaces found in Fabric's synchronized registry entries. The host can adjust that selection and EnderLink includes declared required dependencies. Mods without a registry signal start optional. Registry-based suggestions are a starting point, so mods with custom networking may need to be selected manually. [Fabric registry sync](https://github.com/FabricMC/fabric-api/issues/2168)
- Missing required JARs are looked up by SHA-512 using Modrinth's public API. The guest sees the list and approves the download. EnderLink uses Modrinth's CDN and verifies the hash, expected mod ID, and Fabric metadata before installing in the guest instance's `mods` folder. Replacing an installed version and installing files unavailable on Modrinth are manual actions. Matching and guest-only mods stay in place. [Modrinth hash lookup](https://docs.modrinth.com/api/operations/versionsfromhashes/)
- **Verify installed files** checks manually added JARs even if they were renamed. Exact files disappear from the unresolved list and Minecraft prompts for a restart. A bundle such as Fabric API appears as one replacement row with the required and installed versions. Fabric API is compared as a required JAR when it is in the host's selected dependency set.

## Resource packs and safe mode

- The host selects pack folders and ZIPs in Minecraft, including packs dropped onto the sharing screen. Sharing also works with an empty selection. EnderLink packages the chosen files into one transfer ZIP with a limit of 16 packs and 16 MiB compressed.
- Guests opt in for each join. EnderLink validates and extracts the bundle into a temporary session directory, loads it through Minecraft's world pack loader, and removes it on disconnect. Resource packs apply to that connection. World-config synchronization was removed after the initial build.
- EnderLink verifies its optional login and pause hooks before enabling Steam features. A detected hook failure enters safe mode, closes EnderLink sharing, and reports the reason in Minecraft and `latest.log`.

## Build history

| Build | Changes |
|---|---|
| 0.2.0-dev | Added the pre-login manifest, Modrinth review and verification, initial world-file sync options, and safe mode. Scoped the release to Windows x64. |
| 0.3.0-dev | Removed world-config sync, added host pack selection and per-connection extraction, and allowed different Fabric Loader versions. |
| 0.3.1-dev | Improved disconnect diagnostics and delivery of compatibility replies. Added manual JAR verification and prevented duplicate downloads of exact files already on disk. |
| 0.3.2-dev | Added registry-based suggestions and host review of required mods. Baritone's universal metadata alone leaves it optional. |
| 0.3.3-dev | Grouped bundled mod conflicts so Fabric API appears as one replacement row. |
| 0.3.4-dev | Added an early warning for client-only mods whose namespaces appear in Fabric's synced entries. The observed Meteor+ conflict now points guests to a host-side fix before login. |

## Verification

| Check | Result |
|---|---|
| Windows Gradle build and automated tests | Build passed. All 23 tests passed, covering compatibility, archive grouping, manual verification, host mod selection, pre-login exchange, pack handling, and Minecraft transport. |
| Fabric startup | The current build's headless probe verified the optional hooks on Fabric Loader 0.19.2. Earlier in the phase, the same probe also passed on 0.16.14. |
| Windows Steam smoke test | Loaded native libraries, signed in with AppID 480, exchanged reliable data through a native socket pair, and opened a P2P listener. |
| Modrinth and packaging | Verified a live SHA-512 lookup for the Fabric API artifact. Checked the current mod metadata, bundled Windows x64 DLLs, license, and AppID configuration. |
| Two-computer testing | In progress. The host logs showed Steam connections, including relay assignment. Testing identified an old EnderLink instance, a Fabric API version difference, and two missing Meteor+ registry entries. The guest reported successful mod downloads. |

An end-to-end join on both computers with the latest build, resource-pack cleanup after play, and sustained play behind confirmed CGNAT remain open. The [manual test checklist](manual-test-checklist.md) covers these along with supported invite paths and recovery tests. Obtain an approved Steam AppID and launch context before a public release. [Steam Datagram Relay](https://partner.steamgames.com/doc/features/multiplayer/steamdatagramrelay)

**Windows JAR SHA-256:** `449c69e71a0cce66be00e5d4e67d03a8ea8fe91097a94ec3817f403d2155c974`
