package dev.enderlink.client;

import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModEnvironment;
import net.fabricmc.loader.api.metadata.ModMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CompatibilityTest {
    private static final String HASH = "a".repeat(128);
    private final Compatibility.Mod mod = new Compatibility.Mod("example", "1", HASH);
    private final Compatibility.Manifest host = manifest("1.21.1", "Fabric", List.of(mod));

    @Test
    void comparesVersionsAndExactArtifacts() {
        assertTrue(host.compare(manifest("1.21.4", "Fabric", List.of())).message().contains("1.21.4"));
        assertTrue(host.compare(manifest("1.21.1", "Other", List.of())).message().contains("needs Fabric"));
        assertEquals(List.of(mod), host.compare(manifest("1.21.1", "Fabric", List.of())).missing());
        assertTrue(host.compare(manifest("1.21.1", "Fabric",
                List.of(new Compatibility.Mod("example", "1", "b".repeat(128))))).message().contains("example"));
        assertTrue(host.compare(manifest("1.21.1", "Fabric", List.of(mod))).ok());
    }

    @Test
    void allowsDifferentFabricLoaderVersions() {
        var guest = new Compatibility.Manifest("1.21.1", "Fabric", "0.16.14", "1", List.of(mod));
        assertTrue(host.compare(guest).ok());
    }

    @Test
    void refusesDifferentEnderLinkJarHashesEvenWithSameVersion() {
        var host = new Compatibility.Manifest("1.21.1", "Fabric", "0.19.2", "1", List.of(), Set.of(), HASH);
        var guest = new Compatibility.Manifest("1.21.1", "Fabric", "0.16.14", "1", List.of(), Set.of(), "b".repeat(128));
        assertTrue(host.compare(guest).message().contains("JAR hashes"));
        assertTrue(guest.compare(host).message().contains("JAR hashes"));
    }

    @Test
    void reportsOneReplacementWhenABundledModAndItsModulesDiffer() {
        var api = new Compatibility.Mod("fabric-api", "0.116.12+1.21.1", HASH);
        var base = new Compatibility.Mod("fabric-api-base", "1", "b".repeat(128), HASH);
        var another = new Compatibility.Mod("fabric-networking-api-v1", "1", "c".repeat(128), HASH);
        var newer = new Compatibility.Mod("fabric-api", "0.116.19+1.21.1", "d".repeat(128));
        var newerBase = new Compatibility.Mod("fabric-api-base", "2", "e".repeat(128), newer.hash());
        var host = manifest("1.21.1", "Fabric", List.of(api, base, another));
        var guest = manifest("1.21.1", "Fabric", List.of(newer, newerBase));

        assertEquals(List.of(new Compatibility.Conflict(api, newer)), host.compare(guest).different());
        assertTrue(host.compare(guest).missing().isEmpty());
        assertEquals(List.of(api), host.compare(manifest("1.21.1", "Fabric", List.of())).missing());
        assertEquals(List.of(another), host.compare(manifest("1.21.1", "Fabric", List.of(api, base))).missing());
    }

    @Test
    void hidesOnlyManuallyInstalledFilesThatMatchTheHostHash(@TempDir Path game) throws Exception {
        Path mods = Files.createDirectory(game.resolve("mods"));
        Path manual = Files.writeString(mods.resolve("renamed-manual.jar"), "exact host bytes");
        String hash = Compatibility.sha512(manual);
        var root = new Compatibility.Mod("example", "1", hash);
        var nested = new Compatibility.Mod("example-lib", "1", HASH, hash);
        var different = new Compatibility.Mod("updated", "2", "b".repeat(128));
        Path oldFile = Files.writeString(mods.resolve("updated.jar"), "different bytes");
        var old = new Compatibility.Mod("updated", "1", Compatibility.sha512(oldFile));
        var conflict = new Compatibility.Conflict(different, old);
        var unresolved = new Compatibility.Result(null, List.of(root, nested), List.of(conflict));
        var review = unresolved.verifyOnDisk(game);
        assertTrue(review.remaining().missing().isEmpty());
        assertEquals(List.of(conflict), review.remaining().different());
        assertEquals(1, review.verifiedFiles());

        Files.move(manual, mods.resolve("renamed-manual.jar.disabled"));
        assertEquals(unresolved, unresolved.verifyOnDisk(game).remaining());
    }

    @Test
    void reportsOnlyRequiredDifferencesAndIgnoresExtraGuestMods() {
        var matching = new Compatibility.Mod("matching", "1", HASH);
        var different = new Compatibility.Mod("different", "2", HASH);
        var guestExtra = new Compatibility.Mod("guest-extra", "1", HASH);
        var actual = manifest("1.21.1", "Fabric", List.of(matching, guestExtra,
                new Compatibility.Mod("different", "1", "b".repeat(128))));
        var result = manifest("1.21.1", "Fabric", List.of(mod, matching, different)).compare(actual);
        assertEquals(List.of(mod), result.missing());
        assertEquals(different, result.different().getFirst().required());
    }

    @Test
    void excludesClientOnlyHostModsAndTheirBundledDependencies() {
        var hostClient = container("a-client-mod", ModEnvironment.CLIENT, null);
        var bundled = container("bundled-library", ModEnvironment.UNIVERSAL, hostClient);
        assertNull(Compatibility.sharedRoot(hostClient, true));
        assertNull(Compatibility.sharedRoot(bundled, true));
        assertSame(hostClient, Compatibility.sharedRoot(bundled, false));
        var shared = container("gameplay", ModEnvironment.UNIVERSAL, null);
        assertSame(shared, Compatibility.sharedRoot(container("shared-library", ModEnvironment.UNIVERSAL, shared), true));
    }

    @Test
    void reportsAClientOnlyModWithSyncedContentWithoutOfferingToInstallIt() {
        var meteorPlus = container("meteorplus", ModEnvironment.CLIENT, null);
        var otherClientMod = container("minimap", ModEnvironment.CLIENT, null);
        var affected = ClientModRequirements.clientRegistryMods(List.of(meteorPlus, otherClientMod), Set.of("meteorplus"));
        assertEquals(Set.of("meteorplus"), affected);
        var sharing = new Compatibility.Manifest("1.21.1", "Fabric", "0.19.2", "1", List.of(), affected);
        var absent = sharing.compare(manifest("1.21.1", "Fabric", List.of()));
        assertFalse(absent.ok());
        assertTrue(absent.message().contains("meteorplus"));
        assertTrue(absent.message().contains("disable"));
        assertTrue(absent.missing().isEmpty());
        assertTrue(sharing.compare(manifest("1.21.1", "Fabric",
                List.of(new Compatibility.Mod("meteorplus", "1", HASH)))).ok());
    }

    @Test
    void onlyAcceptsOfficialHttpsDownloadOrigin() {
        assertTrue(Modrinth.isDownload(URI.create("https://cdn.modrinth.com/data/p/versions/v/a.jar")));
        assertFalse(Modrinth.isDownload(URI.create("https://cdn.modrinth.com.example/data/a.jar")));
        assertFalse(Modrinth.isDownload(URI.create("https://evil@cdn.modrinth.com/data/a.jar")));
        assertFalse(Modrinth.isDownload(URI.create("http://cdn.modrinth.com/data/a.jar")));
    }

    private static Compatibility.Manifest manifest(String mc, String loader, List<Compatibility.Mod> mods) {
        return new Compatibility.Manifest(mc, loader, "0.19.2", "1", mods);
    }

    private static ModContainer container(String id, ModEnvironment environment, ModContainer parent) {
        var metadata = (ModMetadata) Proxy.newProxyInstance(ModMetadata.class.getClassLoader(),
                new Class<?>[]{ModMetadata.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "getId" -> id;
                    case "getEnvironment" -> environment;
                    case "getProvides" -> List.of();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        return (ModContainer) Proxy.newProxyInstance(ModContainer.class.getClassLoader(),
                new Class<?>[]{ModContainer.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "getMetadata" -> metadata;
                    case "getContainingMod" -> Optional.ofNullable(parent);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
