package dev.enderlink.mixin;

import dev.enderlink.transport.GuestConnection;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.encryption.PlayerKeyPair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayNetworkHandler.class)
abstract class WorldGuestChatMixin {
    @Shadow public abstract ClientConnection getConnection();

    @Inject(method = "updateKeyPair", at = @At("HEAD"), cancellable = true)
    private void enderlink$keepSteamIdentityChat(PlayerKeyPair keyPair, CallbackInfo callback) {
        // Mojang's chat key is certified for the launcher UUID, not the Steam-derived UUID used in this world.
        if (getConnection() instanceof GuestConnection) callback.cancel();
    }
}
