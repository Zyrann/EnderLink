package dev.enderlink.mixin;

import com.mojang.brigadier.ParseResults;
import dev.enderlink.world.HostWorld;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CommandManager.class)
abstract class WorldCommandMixin {
    @Inject(method = "execute", at = @At("HEAD"), cancellable = true)
    private void enderlink$checkWorldCommand(ParseResults<ServerCommandSource> parse, String command, CallbackInfo callback) {
        var source = parse.getContext().getSource();
        if (!HostWorld.managed(source.getServer())) return;
        var nodes = parse.getContext().getNodes();
        String root = nodes.isEmpty() ? command.stripLeading().split("\\s+", 2)[0].replaceFirst("^/", "")
                : nodes.getFirst().getNode().getName();
        if (!HostWorld.allowCommand(source, root, command,
                !parse.getReader().canRead() && parse.getContext().getLastChild().getCommand() != null)) {
            callback.cancel();
        }
    }
}
