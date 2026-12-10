package dev.enderlink.eos;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EosConfigurationTest {
    @TempDir Path gameDir;

    @Test
    void missingConfigProvidesAnEmptyTemplateWithoutOverwritingEdits() throws IOException {
        assertThrows(IOException.class, () -> EosConfiguration.load(gameDir));
        Path template = gameDir.resolve(EosConfiguration.TEMPLATE_PATH);
        assertTrue(Files.readString(template).contains("\"ClientSecret\": \"\""));
        Files.writeString(template, "Keep these edits");
        assertThrows(IOException.class, () -> EosConfiguration.load(gameDir));
        assertEquals("Keep these edits", Files.readString(template));
    }

    @Test
    void loadsDeveloperPortalFieldsAndRedactsCredentials() throws IOException {
        write("""
                {
                  "ProductId": "product",
                  "SandboxId": "sandbox",
                  "DeploymentId": "deployment",
                  "ClientId": "test-client",
                  "ClientSecret": "test-secret"
                }
                """);
        EosConfiguration config = EosConfiguration.load(gameDir);
        assertEquals("test-client", config.clientId());
        assertEquals("test-secret", config.clientSecret());
        assertFalse(config.toString().contains("test-secret"));
    }

    @Test
    void malformedJsonDoesNotEchoFileContents() throws IOException {
        write("{ secret-content }");
        IOException error = assertThrows(IOException.class, () -> EosConfiguration.load(gameDir));
        assertTrue(error.getMessage().contains(EosConfiguration.CONFIG_PATH));
        assertFalse(error.getMessage().contains("secret-content"));
    }

    @Test
    void rejectsMissingAndNonStringCredentials() throws IOException {
        write("""
                {"ProductId":"product","SandboxId":"sandbox","DeploymentId":"deployment","ClientId":97}
                """);
        assertTrue(assertThrows(IOException.class, () -> EosConfiguration.load(gameDir))
                .getMessage().contains("ClientId"));
    }

    private void write(String json) throws IOException {
        Path path = gameDir.resolve(EosConfiguration.CONFIG_PATH);
        Files.createDirectories(path.getParent());
        Files.writeString(path, json);
    }
}
