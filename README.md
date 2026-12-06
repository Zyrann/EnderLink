# EnderLink

EnderLink is a work-in-progress Fabric mod for Minecraft Java 1.21.1. It aims to let small friend groups share a world over Steam peer-to-peer networking, with hosting, invites, and joining handled inside Minecraft.

## Development status

The project currently has a Fabric scaffold, Steamworks bindings, and transport code. The in-game entry point and vanilla login integration are incomplete. There is no playable release yet.

## Build from source

Use JDK 21 and Gradle 9.2.0. Run `gradle build` from the project directory. The build defaults to Spacewar AppID 480 for development. Use `gradle build -PsteamAppId=<id>` to set a different default and `-Denderlink.steamAppId=<id>` to override it at runtime.

## License

EnderLink source is available under the [MIT License](LICENSE). Its dependencies retain their own licenses.
