package dev.enderlink.mixin;

import com.mojang.authlib.GameProfile;
import dev.enderlink.transport.PeerConnection;
import net.minecraft.network.ClientConnection;
import net.minecraft.server.network.ServerLoginNetworkHandler;
import net.minecraft.text.Text;
import net.minecraft.util.Uuids;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLoginNetworkHandler.class)
abstract class PeerLoginMixin {
    @Shadow @Final private ClientConnection connection;
    @Shadow public abstract void disconnect(Text reason);

    @Inject(method = "startVerify", at = @At("HEAD"), cancellable = true)
    private void enderlink$requireVerifiedProfile(GameProfile profile, CallbackInfo callback) {
        if (!(connection instanceof PeerConnection)) return;
        // The integrated server otherwise allows local-owner shortcuts and offline profiles.
        if (!connection.isEncrypted() || Uuids.getOfflinePlayerUuid(profile.getName()).equals(profile.getId())) {
            callback.cancel();
            disconnect(Text.literal("EnderLink couldn't verify this Minecraft account. Sign in to Minecraft and try again."));
        }
    }
}
