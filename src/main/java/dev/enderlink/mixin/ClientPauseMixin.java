package dev.enderlink.mixin;

import dev.enderlink.client.EnderLinkClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.server.integrated.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftClient.class)
abstract class ClientPauseMixin {
    @Shadow private boolean paused;
    @Shadow private IntegratedServer server;

    @Inject(method = "render", at = @At(value = "FIELD", opcode = org.objectweb.asm.Opcodes.PUTFIELD,
            target = "Lnet/minecraft/client/MinecraftClient;paused:Z", shift = At.Shift.AFTER))
    private void enderlink$keepSharedWorldRunning(boolean tick, CallbackInfo callback) {
        if (paused && server != null && EnderLinkClient.sharing(server)) paused = false;
    }
}
