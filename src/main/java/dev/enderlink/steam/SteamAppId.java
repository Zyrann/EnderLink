package dev.enderlink.steam;

import java.io.IOException;
import java.util.Properties;

public final class SteamAppId {
    private SteamAppId() {}

    public static int configured() throws IOException {
        String override = System.getProperty("enderlink.steamAppId");
        if (override != null) return parse(override);
        try (var input = SteamAppId.class.getResourceAsStream("/enderlink-build.properties")) {
            if (input == null) throw new IOException("EnderLink's Steam AppID configuration is missing.");
            Properties properties = new Properties();
            properties.load(input);
            return parse(properties.getProperty("steamAppId"));
        }
    }

    public static int parse(String value) {
        try {
            if (value == null || !value.matches("[0-9]{1,10}")) throw new NumberFormatException();
            int id = Integer.parseUnsignedInt(value);
            if (id == 0) throw new NumberFormatException();
            return id;
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException("The Steam AppID must be a whole number from 1 to 4294967295.");
        }
    }
}
