package dev.enderlink.eos;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

record EosConfiguration(String productId, String sandboxId, String deploymentId,
                        String clientId, String clientSecret) {
    static final String CONFIG_PATH = "config/enderlink-eos.json";
    static final String TEMPLATE_PATH = "config/enderlink-eos.example.json";
    static final String DLL_PATH = "mods/enderlink/natives/EOSSDK-Win64-Shipping.dll";
    private static final int MAX_CONFIG_BYTES = 16 * 1024;
    private static final String TEMPLATE = """
            {
              "ProductId": "",
              "SandboxId": "",
              "DeploymentId": "",
              "ClientId": "",
              "ClientSecret": ""
            }
            """;

    static EosConfiguration load(Path gameDir) throws IOException {
        Path path = gameDir.resolve(CONFIG_PATH);
        if (Files.notExists(path)) {
            writeTemplate(gameDir);
            throw new IOException("Epic setup is missing. Copy " + TEMPLATE_PATH + " to " + CONFIG_PATH
                    + " and fill in your EOS deployment settings.");
        }
        byte[] bytes;
        try (var input = Files.newInputStream(path)) {
            bytes = input.readNBytes(MAX_CONFIG_BYTES + 1);
        } catch (IOException ex) {
            throw new IOException("EnderLink could not read " + CONFIG_PATH + ". Check that Minecraft can access it.");
        }
        if (bytes.length > MAX_CONFIG_BYTES) {
            throw new IOException("Epic setup is too large. Check " + CONFIG_PATH + ".");
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
        } catch (JsonParseException ex) {
            throw new IOException("Epic setup contains invalid JSON. Check " + CONFIG_PATH + ".");
        }
        if (!parsed.isJsonObject()) {
            throw new IOException("Epic setup must be a JSON object. Check " + CONFIG_PATH + ".");
        }
        JsonObject object = parsed.getAsJsonObject();
        return new EosConfiguration(read(object, "ProductId", 64), read(object, "SandboxId", 64),
                read(object, "DeploymentId", 64), read(object, "ClientId", 256),
                read(object, "ClientSecret", 256));
    }

    @Override
    public String toString() {
        return "EosConfiguration[credentials hidden]";
    }

    private static String read(JsonObject object, String key, int maxLength) throws IOException {
        JsonElement item = object.get(key);
        if (item != null && item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
            String value = item.getAsString();
            if (!value.isEmpty() && value.length() <= maxLength
                    && value.chars().allMatch(character -> character >= 33 && character <= 126)) {
                return value;
            }
        }
        throw new IOException("Enter a valid " + key + " in " + CONFIG_PATH + ".");
    }

    private static void writeTemplate(Path gameDir) throws IOException {
        Path path = gameDir.resolve(TEMPLATE_PATH);
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, TEMPLATE, StandardOpenOption.CREATE_NEW);
        } catch (FileAlreadyExistsException ignored) {
            // Keep any values the player added to an existing template.
        } catch (IOException ex) {
            throw new IOException("Epic setup is missing. Minecraft could not create " + TEMPLATE_PATH
                    + ". Create " + CONFIG_PATH + " with the EOS deployment settings from the README.");
        }
    }
}
