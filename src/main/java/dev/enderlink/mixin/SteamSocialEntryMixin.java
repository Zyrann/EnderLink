package dev.enderlink.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.enderlink.client.SteamPlayerNames;
import net.minecraft.client.gui.screen.multiplayer.SocialInteractionsPlayerListEntry;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.UUID;

@Mixin(SocialInteractionsPlayerListEntry.class)
abstract class SteamSocialEntryMixin {
    @Shadow @Final private UUID uuid;

    @ModifyExpressionValue(method = {"render", "getName", "getNarrationMessage", "getReportButtonTooltip"},
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/screen/multiplayer/SocialInteractionsPlayerListEntry;name:Ljava/lang/String;"))
    private String enderlink$steamSocialName(String name) {
        return SteamPlayerNames.clientLabel(uuid, Text.literal(name)).getString();
    }
}
