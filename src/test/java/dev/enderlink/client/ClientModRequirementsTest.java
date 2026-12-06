package dev.enderlink.client;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClientModRequirementsTest {
    private final ClientModRequirements requirements = new ClientModRequirements(List.of(
            new ClientModRequirements.Candidate("baritone-meteor", "Baritone", Set.of("baritone-meteor"), Set.of()),
            new ClientModRequirements.Candidate("building", "Building", Set.of("building", "building_blocks"), Set.of("library")),
            new ClientModRequirements.Candidate("library", "Library", Set.of("library"), Set.of())));

    @Test
    void suggestsOnlyModsOwningSyncedNamespaces() {
        assertEquals(Set.of("building"), requirements.suggest(Set.of("minecraft", "building_blocks", "datapack")));
        assertEquals(Set.of(), requirements.suggest(Set.of("minecraft")));
    }

    @Test
    void includesRequiredDependenciesOfSelectedMods() {
        assertEquals(Set.of("building", "library"), requirements.expand(Set.of("building")));
        assertEquals(Set.of(), requirements.expand(Set.of()));
    }
}
