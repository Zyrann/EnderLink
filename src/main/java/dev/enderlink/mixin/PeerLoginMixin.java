package dev.enderlink.mixin;

import com.mojang.authlib.GameProfile;
import dev.enderlink.transport.PeerConnection;
import dev.enderlink.world.HostWorld;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.c2s.login.LoginKeyC2SPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerLoginNetworkHandler;
import net.minecraft.text.Text;
import net.minecraft.util.Uuids;
import java.io.IOException;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ServerLoginNetworkHandler.class, priority = 900)
abstract class PeerLoginMixin {
    @Shadow @Final private ClientConnection connection;
    @Shadow @Final private MinecraftServer server;
    @Shadow private String profileName;
    @Shadow public abstract void disconnect(Text reason);
    @Shadow abstract void startVerify(GameProfile profile);
    @Unique private boolean enderlink$resolvingProfile;

    @Redirect(method = "onHello", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;isOnlineMode()Z"))
    private boolean enderlink$keepEncryption(MinecraftServer minecraft) {
        return minecraft.isOnlineMode() || connection instanceof PeerConnection;
    }

    @ModifyArg(method = "onHello", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/packet/s2c/login/LoginHelloS2CPacket;<init>(Ljava/lang/String;[B[BZ)V"), index = 3)
    private boolean enderlink$authenticateWithSteam(boolean needsMinecraftAuthentication) {
        return connection instanceof PeerConnection peer ? !peer.allowOffline() : needsMinecraftAuthentication;
    }

    @Inject(method = "onKey", at = @At(value = "INVOKE", target = "Ljava/lang/Thread;start()V"), cancellable = true)
    private void enderlink$useSteamProfile(LoginKeyC2SPacket packet, CallbackInfo callback) {
        if (connection instanceof PeerConnection peer && peer.allowOffline()) {
            // Vanilla has already checked the nonce and installed the encryption ciphers.
            callback.cancel();
            startVerify(peer.profile(profileName));
        }
    }

    @Inject(method = "startVerify", at = @At("HEAD"), cancellable = true)
    private void enderlink$blockHostProfileShortcut(GameProfile profile, CallbackInfo callback) {
        if (enderlink$resolvingProfile) return;
        var world = HostWorld.get(server);
        if (connection instanceof PeerConnection peer) {
            callback.cancel();
            if (!connection.isEncrypted()) {
                disconnect(Text.literal("That Minecraft name is reserved by the host. Use a different name and try again."));
                return;
            }
            if (!peer.allowOffline() && Uuids.getOfflinePlayerUuid(profile.getName()).equals(profile.getId())) {
                disconnect(Text.literal("This world requires an authenticated Minecraft account. Sign in to Minecraft and try again."));
                return;
            }
            try {
                if (world == null) throw new IOException("The host's EnderLink identity store is unavailable.");
                enderlink$verifyMapped(world.guestProfile(peer.steamId(), profile));
            } catch (IOException | IllegalArgumentException error) {
                disconnect(Text.literal(error.getMessage()));
            }
        } else if (HostWorld.managed(server)) {
            if (!connection.isLocal() || !server.isHost(profile)) {
                callback.cancel();
                disconnect(Text.literal("Join this protected world through the EnderLink menu."));
            } else if (world != null) {
                callback.cancel();
                try {
                    GameProfile mapped = world.hostProfile(profile);
                    server.setHostProfile(mapped);
                    enderlink$verifyMapped(mapped);
                } catch (IOException error) {
                    disconnect(Text.literal(error.getMessage()));
                }
            }
        }
    }

    @Unique
    private void enderlink$verifyMapped(GameProfile profile) {
        enderlink$resolvingProfile = true;
        try {
            startVerify(profile);
        } finally {
            enderlink$resolvingProfile = false;
        }
    }

    @Inject(method = "tickVerify", at = @At("HEAD"), cancellable = true)
    private void enderlink$requireDistinctPlayerName(GameProfile profile, CallbackInfo callback) {
        if (!(connection instanceof PeerConnection)) return;
        var online = server.getPlayerManager().getPlayer(profile.getName());
        if (online != null && !online.getUuid().equals(profile.getId())) {
            callback.cancel();
            disconnect(Text.literal("Another player is using that Minecraft name. Use a different name and try again."));
        }
    }
}
