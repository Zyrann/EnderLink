# EnderLink Phase 1 manual test checklist

Use two computers or VMs, separate Steam accounts, the same EnderLink JAR, and two Fabric 1.21.1 clients. At least one test client should use a launcher profile without a Microsoft login. Keep a copy of both `latest.log` files. Use a disposable singleplayer world and the Spacewar development AppID on both clients.

## Startup and packaging

- [ ] Run `./gradlew clean build steamSmoke`. The build succeeds, tests run, and the JAR contains a nested steamworks4j 1.10.0 JAR and the MIT license. The mod JAR contains no `steam_appid.txt`.
- [ ] Repeat `steamSmoke` and launch the built mod on Windows x64, Linux x64, macOS Intel, and macOS Apple Silicon. Record Java architecture, native load result, Steam login result, and P2P listen result for each platform.
- [ ] With Steam absent, verify the Minecraft setup screen offers **Download Steam**, **Retry**, and **Back**. Verify singleplayer works after returning to the menu.
- [ ] With Steam installed but signed out, verify Minecraft explains how to sign in and retry. With a saved, working Steam session, verify Minecraft reports that Steam is ready in the background.
- [ ] Verify a development launch leaves no temporary `steam_appid.txt` behind. If there is an existing file, verify its contents remain intact. Check invalid and mismatched AppIDs produce an actionable error.
- [ ] Build once with `-PsteamAppId=<test-id>` and inspect `enderlink-build.properties` inside that JAR. Test with the same known, configured AppID on both clients.

## Hosting, authorization, and invites

- [ ] Open a new singleplayer world. Confirm a friend cannot join it before **Open to friends** is pressed. On the title screen, confirm the host button opens the world-selection flow without publishing a session.
- [ ] Press **Open to friends** from the world pause menu. Confirm the friend's in-game list shows **Hosting**, and **Join** opens the correct world. Keep the pause menu open on the host while the guest moves or interacts.
- [ ] Send an invite. Confirm the recipient sees a Minecraft pop-up and can join or dismiss from **EnderLink Friends**. Check that Steam's overlay stays closed. Test an offline recipient and confirm the game makes no delivery promise.
- [ ] Use an account outside the host's Steam friends list. Confirm a valid copied code joins, a mistyped or stale code fails, and a regular friend join without a code fails for that account.
- [ ] Close sharing with guests connected. Verify they disconnect, hosting presence clears, and the old code no longer works after reopening. Repeat by exiting the world and relaunching Minecraft.

## Vanilla protocol and network conditions

- [ ] Confirm a guest can join using only Steam and that changing their Minecraft name preserves their player inventory. Confirm choosing the host's name is rejected. Verify chunks load, inventory opens, chat works, and a player can change dimensions and reconnect.
- [ ] Repeat with hosts on two independent networks, one behind confirmed CGNAT. Disable UPnP and port forwarding for the test. Confirm both clients log `Relay assigned by Steam: true` and can play together for at least ten minutes. Test friend joins, invitations, and join codes in this setup.
- [ ] Interrupt the guest's network during play. Confirm both clients remain responsive and display a readable disconnect reason. Reconnect after restoring connectivity.
- [ ] Verify vanilla singleplayer, **Open to LAN**, a normal TCP multiplayer server, and a representative Fabric modpack still work.
