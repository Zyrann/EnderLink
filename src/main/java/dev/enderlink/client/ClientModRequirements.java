package dev.enderlink.client;

import net.fabricmc.fabric.api.event.registry.RegistryAttribute;
import net.fabricmc.fabric.api.event.registry.RegistryAttributeHolder;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModDependency;
import net.minecraft.registry.Registries;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ClientModRequirements {
    record Candidate(String id, String name, Set<String> ids, Set<String> dependencies) {}

    private final List<Candidate> candidates;
    private final Map<String, Candidate> byId = new HashMap<>();

    ClientModRequirements(List<Candidate> candidates) {
        this.candidates = List.copyOf(candidates);
        for (var candidate : candidates) {
            for (String id : candidate.ids) byId.putIfAbsent(id, candidate);
        }
        candidates.forEach(candidate -> byId.put(candidate.id, candidate));
    }

    static ClientModRequirements capture() {
        var groups = new HashMap<String, Candidate>();
        for (var mod : FabricLoader.getInstance().getAllMods()) {
            var root = Compatibility.sharedRoot(mod, true);
            if (root == null) continue;
            var metadata = root.getMetadata();
            var candidate = groups.computeIfAbsent(metadata.getId(), id ->
                    new Candidate(id, metadata.getName(), new HashSet<>(), new HashSet<>()));
            candidate.ids.add(mod.getMetadata().getId());
            candidate.ids.addAll(mod.getMetadata().getProvides());
            for (var dependency : mod.getMetadata().getDependencies()) {
                if (dependency.getKind() == ModDependency.Kind.DEPENDS) candidate.dependencies.add(dependency.getModId());
            }
        }
        var candidates = new ArrayList<>(groups.values());
        candidates.sort(Comparator.comparing(Candidate::name, String.CASE_INSENSITIVE_ORDER).thenComparing(Candidate::id));
        return new ClientModRequirements(candidates);
    }

    List<Candidate> candidates() { return candidates; }

    static Set<String> syncedNamespaces() {
        var namespaces = new HashSet<String>();
        for (var entry : Registries.REGISTRIES.getEntrySet()) {
            var attributes = RegistryAttributeHolder.get(entry.getKey());
            if (!attributes.hasAttribute(RegistryAttribute.SYNCED) || !attributes.hasAttribute(RegistryAttribute.MODDED)) continue;
            for (var id : entry.getValue().getIds()) namespaces.add(id.getNamespace());
        }
        return namespaces;
    }

    static Set<String> clientRegistryMods(Collection<ModContainer> loaded, Set<String> namespaces) {
        var affected = new HashSet<String>();
        for (var mod : loaded) {
            var metadata = mod.getMetadata();
            if (!namespaces.contains(metadata.getId()) && metadata.getProvides().stream().noneMatch(namespaces::contains)) {
                continue;
            }
            var root = Compatibility.sharedRoot(mod, false);
            if (root != null && Compatibility.sharedRoot(mod, true) == null) {
                affected.add(metadata.getId());
            }
        }
        return Set.copyOf(affected);
    }

    Set<String> suggest(Set<String> namespaces) {
        var selected = new HashSet<String>();
        for (String namespace : namespaces) {
            var owner = byId.get(namespace);
            if (owner != null) selected.add(owner.id);
        }
        return selected;
    }

    Set<String> expand(Set<String> selected) {
        var result = new HashSet<String>();
        var pending = new ArrayDeque<>(selected);
        while (!pending.isEmpty()) {
            var candidate = byId.get(pending.removeFirst());
            if (candidate != null && result.add(candidate.id)) pending.addAll(candidate.dependencies);
        }
        return Set.copyOf(result);
    }
}
