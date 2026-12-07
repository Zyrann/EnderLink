package dev.enderlink.mixin;

import dev.enderlink.world.HostWorld;
import net.minecraft.network.packet.c2s.play.UpdateCommandBlockC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateCommandBlockMinecartC2SPacket;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayNetworkHandler.class)
abstract class WorldCommandBlockMixin {
    @Shadow public ServerPlayerEntity player;

    @Inject(method = "onUpdateCommandBlock", at = @At("HEAD"), cancellable = true)
    private void enderlink$blockCommandBlock(UpdateCommandBlockC2SPacket packet, CallbackInfo callback) {
        if (HostWorld.managed(player.getServer())) {
            callback.cancel();
            player.getServer().execute(() -> player.sendMessage(Text.literal("Command automation is disabled in this EnderLink world.")));
        }
    }

    @Inject(method = "onUpdateCommandBlockMinecart", at = @At("HEAD"), cancellable = true)
    private void enderlink$blockCommandMinecart(UpdateCommandBlockMinecartC2SPacket packet, CallbackInfo callback) {
        if (HostWorld.managed(player.getServer())) {
            callback.cancel();
            player.getServer().execute(() -> player.sendMessage(Text.literal("Command automation is disabled in this EnderLink world.")));
        }
    }
}
