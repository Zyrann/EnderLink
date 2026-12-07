package dev.enderlink.mixin;

import dev.enderlink.world.HostWorld;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.world.GameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(IntegratedServer.class)
abstract class WorldLanMixin {
    @Inject(method = "openToLan", at = @At("HEAD"), cancellable = true)
    private void enderlink$preventUnprotectedLan(GameMode mode, boolean commands, int port,
                                                CallbackInfoReturnable<Boolean> callback) {
        if (HostWorld.managed((IntegratedServer) (Object) this)) callback.setReturnValue(false);
    }

    @Inject(method = "areCommandBlocksEnabled", at = @At("HEAD"), cancellable = true)
    private void enderlink$disableCommandAutomation(CallbackInfoReturnable<Boolean> callback) {
        if (HostWorld.managed((IntegratedServer) (Object) this)) callback.setReturnValue(false);
    }
}
