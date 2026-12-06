package dev.enderlink.mixin;

import com.mojang.authlib.GameProfile;
import dev.enderlink.transport.PeerConnection;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.packet.c2s.login.LoginKeyC2SPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerLoginNetworkHandler;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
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

    @Redirect(method = "onHello", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;isOnlineMode()Z"))
    private boolean enderlink$keepEncryption(MinecraftServer minecraft) {
        return minecraft.isOnlineMode() || connection instanceof PeerConnection;
    }

    @ModifyArg(method = "onHello", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/packet/s2c/login/LoginHelloS2CPacket;<init>(Ljava/lang/String;[B[BZ)V"), index = 3)
    private boolean enderlink$authenticateWithSteam(boolean needsMinecraftAuthentication) {
        return needsMinecraftAuthentication && !(connection instanceof PeerConnection);
    }

    @Inject(method = "onKey", at = @At(value = "INVOKE", target = "Ljava/lang/Thread;start()V"), cancellable = true)
    private void enderlink$useSteamProfile(LoginKeyC2SPacket packet, CallbackInfo callback) {
        if (connection instanceof PeerConnection peer) {
            // Vanilla has already checked the nonce and installed the encryption ciphers.
            callback.cancel();
            startVerify(peer.profile(profileName));
        }
    }

    @Inject(method = "startVerify", at = @At("HEAD"), cancellable = true)
    private void enderlink$blockHostProfileShortcut(GameProfile profile, CallbackInfo callback) {
        if (connection instanceof PeerConnection && !connection.isEncrypted()) {
            callback.cancel();
            disconnect(Text.literal("That Minecraft name is reserved by the host. Use a different name and try again."));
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
