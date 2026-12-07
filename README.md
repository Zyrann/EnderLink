# EnderLink

Play your Minecraft singleplayer world with Steam friends. Host and join from inside Minecraft without port forwarding or renting a server.

**[Download EnderLink 0.4.28-dev](https://github.com/Zyrann/EnderLink/releases/download/v0.4.28-dev/enderlink-0.4.28-dev.jar)** · [Release notes](https://github.com/Zyrann/EnderLink/releases/tag/v0.4.28-dev)

## Install

| Requirement | What to use |
| --- | --- |
| Operating system | Windows x64 |
| Minecraft | Java Edition 1.21.1 |
| Java | 64-bit Java 21 |
| Fabric | Fabric Loader 0.16.14 or newer and Fabric API for Minecraft 1.21.1 |
| Steam | A signed-in Steam account for each player. Add each other as Steam friends. |

Download the JAR above and put it in the `mods` folder on each computer. In Prism Launcher, open the folder for the instance you actually play on. Keep the same EnderLink JAR on both computers. Fabric Loader versions can differ as long as both meet the minimum.

Steam runs in the background. Minecraft shows setup instructions if Steam is missing or needs a sign-in. When Minecraft exits normally, EnderLink asks the Steam process it started to close. Steam stays open if it was already running. Steam may show its own sign-in or update prompts.

## Host a world

1. On the title screen, click **Host**, choose a world, and click **Next**. If you are already in singleplayer, open the globe icon in the pause menu to set up that world.
2. Under **Members**, add the friends you want to give regular access. Use **Packs** to select optional resource packs. In **General** you can edit the world name and open the save folder from the header.
3. Click **Start hosting**. While the world is shared, members can join and EnderLink sends each online member an in-game invite once per session. A member who comes online later can receive an invite while the world is still shared.
4. To end the session, open the globe icon and click **Stop hosting**, or leave the world.

In an open world, **General → Advanced → Join protection** lets you require invites, use a Steam ID whitelist, or set a password. **Allow offline Minecraft guests** controls whether guests must also pass Minecraft's online account check. Every guest still needs an authenticated Steam account that is friends with the host.

## Join a friend

Accept **Join world** in the invitation popup, or open **Friends** and use **Join** if you are a member. If the world allows requests, you can also use **Request** and wait for the host to approve it. Dismissed invitations stay in the friend's conversation until they expire.

EnderLink asks for a password only if the host has set one. You get a separate choice to use or skip any resource packs the host offers.

## Mods and resource packs

EnderLink checks required mod versions and file hashes before the guest enters the world. The host can review the list in **General → Advanced → Mods guests need**. EnderLink suggests required mods from Minecraft data that Fabric synchronizes, so hosts may need to add mods that require a matching client for custom networking. Client-only mods stay out of normal requirements. If a client-only mod registers data the guest cannot load, EnderLink shows the conflict when it can identify it.

Guests can approve downloads of matching files found on Modrinth. EnderLink verifies each download before installing it and shows which mods need a manual install or replacement. When Fabric API differs, the review lists the outer Fabric API JAR rather than asking you to install each bundled module.

To share resource packs, turn sharing on in **Packs** and use **+** to add the packs you want. Each world remembers the switch and the list. Turning sharing off keeps your selections for later. Guests who opt in receive the packs for that connection only. EnderLink removes them on disconnect. The limit is 16 packs and 16 MiB in the transfer archive.

## Chat and world controls

Open **Friends** to message a Steam friend, mute a conversation, start a group, or respond to a world invite. Unsent direct-message drafts survive a restart. A group can include the creator and up to seven friends. Group chats work while the creator's EnderLink client is connected. Chat history is kept for the session.

Players appear under their Steam display names in EnderLink worlds. The underlying player UUID keeps inventory, stats, and advancements attached to the same player. In **EnderLink World**, players can vote to grant access for one command or for 10, 15, or 20 seconds. Everyone except the recipient must approve within 30 seconds. Approved privileged commands are recorded in the world's integrity log.

## If you can't join

| What you see | What to check |
| --- | --- |
| Different EnderLink version or file | Install the same JAR in the active instance on both computers. |
| Missing or different mods | Follow the guest's mod list. If you copy a JAR in by hand, click **Verify installed files**, then restart Minecraft. |
| Invite or connection fails | Check that both Steam accounts are online and friends. Confirm the host is still sharing and your account is a member or has a current invite. |
| Safe mode | Read the reason shown in Minecraft and check the instance's `latest.log`. |

If it keeps happening, attach `latest.log` from both instances and include the exact error message. [Report an issue](https://github.com/Zyrann/EnderLink/issues)

This is a Windows development build. The automated tests pass, and live two-computer checks for the latest build are still in progress. [Manual test checklist](docs/manual-test-checklist.md)

## Building from source

Run `gradlew.bat build` with JDK 21. The remapped mod JAR is in `build/libs`. Run `gradlew.bat steamSmoke` to check the Windows Steam libraries and try opening a P2P listener.

EnderLink uses Steam Networking Sockets for peer-to-peer transport and passes Minecraft packets through its normal login, encryption, and compression. Steamworks4j supplies initialization and friends APIs. The transport uses Valve's native sockets API through JNA.

The development build uses Steam's Spacewar AppID 480. Set a different build default with `-PsteamAppId=<id>` or override it at launch with `-Denderlink.steamAppId=<id>`. When an AppID file is needed for development, EnderLink creates it temporarily and preserves any existing file. A public Steam release needs an approved AppID and launch context. [Steamworks setup](https://partner.steamgames.com/doc/sdk/api) · [Steam Datagram Relay](https://partner.steamgames.com/doc/features/multiplayer/steamdatagramrelay)

[Development report](docs/post-phase-3-report.md) · [Phase 3 report](docs/phase-3-report.md) · [MIT License](LICENSE)
