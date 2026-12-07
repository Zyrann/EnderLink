package dev.enderlink.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class WorldPackPreferencesTest {
    @TempDir Path directory;

    @Test
    void remembersSelectionAndSwitchIndependentlyForEachWorld() throws IOException {
        var first = Files.createDirectory(directory.resolve("first"));
        var second = Files.createDirectory(directory.resolve("second"));
        var packs = Files.createDirectory(directory.resolve("resourcepacks"));
        var localPack = Files.createFile(packs.resolve("resources.zip"));
        var firstPack = Files.createFile(first.resolve("resources.zip"));
        var secondPack = Files.createFile(second.resolve("resources.zip"));
        var firstAvailable = WorldSharing.availablePacks(packs, first);
        var secondAvailable = WorldSharing.availablePacks(packs, second);

        new WorldPackPreferences(true, List.of(firstPack, localPack)).save(first, firstAvailable);
        new WorldPackPreferences(false, List.of(localPack, secondPack)).save(second, secondAvailable);

        var firstSettings = WorldPackPreferences.load(first, firstAvailable);
        var secondSettings = WorldPackPreferences.load(second, secondAvailable);
        assertTrue(firstSettings.enabled());
        assertEquals(List.of(firstPack, localPack), firstSettings.sharedPacks());
        assertFalse(secondSettings.enabled());
        assertEquals(List.of(localPack, secondPack), secondSettings.selected());
        assertEquals(List.of(), secondSettings.sharedPacks());

        new WorldPackPreferences(true, secondSettings.selected()).save(second, secondAvailable);
        assertEquals(secondSettings.selected(), WorldPackPreferences.load(second, secondAvailable).sharedPacks());
    }

    @Test
    void keepsTheSwitchOnWithoutASelectionAndIgnoresMissingOrUnlistedPacks() throws IOException {
        var world = Files.createDirectory(directory.resolve("world"));
        var packs = Files.createDirectory(directory.resolve("resourcepacks"));
        var removed = Files.createFile(packs.resolve("World colors.zip"));
        var unlisted = Files.createFile(directory.resolve("elsewhere.zip"));
        assertFalse(WorldPackPreferences.load(world, List.of(removed)).enabled());

        new WorldPackPreferences(true, List.of(removed, unlisted)).save(world, List.of(removed));
        assertEquals(List.of(removed), WorldPackPreferences.load(world, List.of(removed, unlisted)).selected());
        Files.delete(removed);
        var reopened = WorldPackPreferences.load(world, WorldSharing.availablePacks(packs, world));
        assertTrue(reopened.enabled());
        assertEquals(List.of(), reopened.selected());
    }

    @Test
    void rejectsInvalidSettingsWithAnExplanation() throws IOException {
        var world = Files.createDirectory(directory.resolve("world"));
        Files.writeString(world.resolve("enderlink-resource-packs.properties"), "version=1\nenabled=maybe\ncount=0\n");

        var error = assertThrows(IOException.class, () -> WorldPackPreferences.load(world, List.of()));
        assertTrue(error.getMessage().contains("resource pack settings"));
    }
}
