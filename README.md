# EnderLink

Play your Minecraft singleplayer world with Steam friends. Host and join from inside Minecraft without port forwarding or renting a server.

**[Download EnderLink 0.4.28-dev](https://github.com/Zyrann/EnderLink/releases/download/v0.4.28-dev/enderlink-0.4.28-dev.jar)** · [Release notes](https://github.com/Zyrann/EnderLink/releases/tag/v0.4.28-dev)

## Getting started

Everyone needs **Windows x64**, **Minecraft Java 1.21.1**, **Java 21**, **Fabric Loader 0.16.14 or newer**, and **Fabric API for 1.21.1**. Sign in to Steam with separate accounts and add each other as friends.

1. Put the same EnderLink JAR in the `mods` folder on both computers. In Prism Launcher, use the `mods` folder for the instance you play on.
2. The host clicks **Host**, picks a world, and clicks **Next**. If the world is already open, use the globe icon in the pause menu.
3. Add friends under **Members**, then click **Start hosting**. Friends can accept the in-game invite or join from **Friends**. Use the globe menu to stop hosting.

Steam runs in the background. If it needs a sign-in, Minecraft shows what to do. EnderLink asks Steam to close when Minecraft exits normally if it started Steam itself.

## Playing together

- **World access.** Members can join whenever that world is shared. You can also send direct invites. Advanced settings let you require invites, use a Steam ID list, or set a password.
- **Mods.** EnderLink checks the required mods when a guest joins. It offers to download missing Modrinth files and shows what needs a manual install or replacement. Review the host's list under **General → Advanced → Mods guests need**.
- **Resource packs.** Turn sharing on under **Packs**, then pick what to share. The world remembers your choices. Guests can use or skip the packs, and shared packs are cleared when they disconnect.
- **Chat.** Open **Friends** for Steam-friend messages, group chats, invites, and join requests. Unsent direct-message drafts survive a restart.
- **World controls.** Player labels use Steam display names. **EnderLink World** lets players vote on temporary command access and read the world's integrity log.

## If you can't join

Check that both computers use the same EnderLink JAR, Minecraft 1.21.1, and the required mods. If you install a missing mod by hand, click **Verify installed files**, then restart Minecraft. Keep Steam signed in and check that the host is still sharing. If the issue continues, save `latest.log` from both instances for the [bug report](https://github.com/Zyrann/EnderLink/issues).

This is a Windows development build. The automated tests pass, and the latest two-computer checks are still in progress. [Test checklist](docs/manual-test-checklist.md)

## Building from source

Run `gradlew.bat build` with JDK 21. The mod JAR is in `build/libs`. Run `gradlew.bat steamSmoke` to check the Windows Steam libraries and try opening a P2P listener. The development build uses Steam's Spacewar AppID 480.

[Development report](docs/post-phase-3-report.md) · [Phase 3 report](docs/phase-3-report.md) · [MIT License](LICENSE)
