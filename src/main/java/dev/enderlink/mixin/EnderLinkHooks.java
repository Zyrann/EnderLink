package dev.enderlink.mixin;

import dev.enderlink.SafeMode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class EnderLinkHooks implements IMixinConfigPlugin {
    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo info) {
        String mixin = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        List<String> required = switch (mixin) {
            case "ClientPauseMixin" -> List.of("keepSharedWorldRunning");
            case "PeerLoginMixin" -> List.of("keepEncryption", "authenticateWithSteam", "useSteamProfile",
                    "blockHostProfileShortcut", "requireDistinctPlayerName");
            case "WorldPermissionMixin" -> List.of("applyWorldPermission");
            case "WorldCommandMixin" -> List.of("checkWorldCommand");
            case "WorldLanMixin" -> List.of("preventUnprotectedLan", "disableCommandAutomation");
            case "WorldServerPermissionMixin" -> List.of("disableAmbientOperator");
            case "WorldClientProfileMixin" -> List.of("refreshRenamedEntry");
            case "WorldGuestChatMixin" -> List.of("keepSteamIdentityChat");
            case "WorldCommandBlockMixin" -> List.of("blockCommandBlock", "blockCommandMinecart");
            default -> List.of();
        };
        var calls = new HashSet<String>();
        for (var method : targetClass.methods) {
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call && call.owner.equals(targetClass.name)) calls.add(call.name);
            }
        }
        for (String name : required) {
            if (calls.stream().noneMatch(call -> call.contains("enderlink$" + name))) {
                SafeMode.disable("Another mod or a game update prevented an EnderLink Minecraft hook from loading.");
                return;
            }
        }
        if (mixin.equals("PeerLoginMixin")) SafeMode.markLoginHookReady();
        else if (mixin.equals("ClientPauseMixin")) SafeMode.markPauseHookReady();
        else if (mixin.equals("WorldPlayerMixin")) {
            if (targetClass.methods.stream().anyMatch(method -> method.name.equals("enderlink$setProfile"))) {
                SafeMode.markWorldHookReady(mixin);
            }
        } else if (!required.isEmpty()) SafeMode.markWorldHookReady(mixin);
    }

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) { return true; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo info) {}
}
