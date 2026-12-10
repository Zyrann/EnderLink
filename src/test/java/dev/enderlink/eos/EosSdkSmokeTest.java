package dev.enderlink.eos;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "ENDERLINK_EOS_SMOKE_PROFILE", matches = ".+")
class EosSdkSmokeTest {
    @Test
    void deviceLoginReturnsAProductIdentityAndP2pInterface() throws Exception {
        EosPlatform platform = new EosPlatform(Path.of(System.getenv("ENDERLINK_EOS_SMOKE_PROFILE")));
        AtomicBoolean releasedBeforeHandles = new AtomicBoolean();
        try {
            String id = platform.start().get(35, TimeUnit.SECONDS);
            assertTrue(EosNative.validProductUser(id));
            assertTrue(platform.status().ready());
            platform.loop().submit(() -> {
                assertTrue(platform.localUser() != null && platform.p2pHandle() != null);
                var transport = new EosTransport(platform, peer -> false);
                platform.beforeRelease(() -> {
                    transport.close();
                    releasedBeforeHandles.set(platform.localUser() != null && platform.p2pHandle() != null);
                });
                transport.relayPolicy(EosTransport.RelayPolicy.ALLOW_RELAY);
                transport.listen(stream -> stream.close());
                transport.poll();
                return null;
            }).get(5, TimeUnit.SECONDS);
        } finally {
            platform.close();
            assertTrue(platform.loop().terminationFuture().await(5, TimeUnit.SECONDS));
        }
        assertTrue(releasedBeforeHandles.get());
    }
}
