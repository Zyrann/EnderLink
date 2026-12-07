package dev.enderlink.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PermissionPolicyTest {
    @Test
    void managedWorldIgnoresVanillaOperatorStatus() {
        assertEquals(4, PermissionPolicy.level(4, false, false));
        assertEquals(0, PermissionPolicy.level(4, true, false));
        assertEquals(4, PermissionPolicy.level(0, true, true));
    }

    @Test
    void onlyApprovedCommandsReceiveTemporaryPrivileges() {
        assertEquals(PermissionPolicy.Rule.NORMAL, PermissionPolicy.rule("enderlink"));
        assertEquals(PermissionPolicy.Rule.NORMAL, PermissionPolicy.rule("minecraft:msg"));
        assertEquals(PermissionPolicy.Rule.VOTE, PermissionPolicy.rule("minecraft:gamemode"));
        assertEquals(PermissionPolicy.Rule.VOTE, PermissionPolicy.rule("mod:admin"));
        assertEquals(PermissionPolicy.Rule.BLOCKED, PermissionPolicy.rule("minecraft:op"));
        assertEquals(PermissionPolicy.Rule.BLOCKED, PermissionPolicy.rule("minecraft:execute"));
    }
}
