package dev.enderlink.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.enderlink.client.EnderLinkClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.server.integrated.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MinecraftClient.class)
abstract class ClientPauseMixin {
    @WrapOperation(method = "render", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/integrated/IntegratedServer;isRemote()Z"))
    private boolean enderlink$keepSharedWorldRunning(IntegratedServer server, Operation<Boolean> original) {
        return original.call(server) || EnderLinkClient.sharing(server);
    }
}
