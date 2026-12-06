package dev.enderlink.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

final class ModSyncScreen extends Screen {
    private final Screen back;
    private final Compatibility.Result result;
    private final String minecraft;
    private List<String> rows;
    private String status = "Checking Modrinth for the host's exact files…";
    private Modrinth.Plan plan;
    private boolean checking;
    private boolean installing;
    private int page;
    private int pageSize;
    private ButtonWidget install;
    private ButtonWidget verify;
    private ButtonWidget previous;
    private ButtonWidget next;

    ModSyncScreen(Screen back, Compatibility.Result result, String minecraft) {
        super(Text.literal("Missing or different mods"));
        this.back = back;
        this.result = result;
        this.minecraft = minecraft;
        rows = rowsFor(result, null);
    }

    void verifyInstalled() {
        checking = true;
        plan = null;
        status = "Verifying the files in this instance's mods folder…";
        tick();
        var game = client;
        CompletableFuture.runAsync(() -> {
            Compatibility.DiskReview review;
            try {
                review = result.verifyOnDisk(FabricLoader.getInstance().getGameDir());
            } catch (Exception error) {
                game.execute(() -> finish(result, null, "Couldn't verify the mods folder. " + error.getMessage()));
                return;
            }
            var remaining = review.remaining();
            String verified = review.verifiedFiles() == 0 ? ""
                    : review.verifiedFiles() + " verified. Restart Minecraft to load them. ";
            if (remaining.missing().isEmpty()) {
                String message = remaining.different().isEmpty() ? verified.strip()
                        : verified + "Replace the listed files with the host's versions and restart.";
                game.execute(() -> finish(remaining, null, message));
                return;
            }
            game.execute(() -> {
                if (game.currentScreen != this) return;
                rows = rowsFor(remaining, null);
                status = verified + "Checking Modrinth for the remaining files…";
                tick();
            });
            try {
                var found = Modrinth.find(remaining.missing(), minecraft);
                var instructions = found.downloads().isEmpty() ? "Install the remaining files manually."
                        : "Review the remaining files before downloading.";
                game.execute(() -> finish(remaining, found, verified + instructions));
            } catch (Exception error) {
                game.execute(() -> finish(remaining, null, verified + "Couldn't check Modrinth. " + error.getMessage()));
            }
        });
    }

    private void finish(Compatibility.Result remaining, Modrinth.Plan found, String message) {
        if (client.currentScreen != this) return;
        rows = rowsFor(remaining, found);
        status = message;
        plan = found;
        checking = false;
        tick();
    }

    private static List<String> rowsFor(Compatibility.Result remaining, Modrinth.Plan plan) {
        var rows = new ArrayList<String>();
        if (plan == null) remaining.missing().forEach(mod -> rows.add("Missing: " + mod.label()));
        else {
            plan.downloads().forEach(file -> rows.add("Modrinth: " + file.file()));
            plan.manual().forEach(mod -> rows.add("Install manually: " + mod));
        }
        remaining.different().forEach(conflict -> rows.add("Replace manually: " + conflict.label()));
        return rows;
    }

    @Override
    protected void init() {
        pageSize = Math.max(1, (height - 131) / 12);
        int size = Math.min(100, (width - 24) / 2);
        addDrawableChild(ButtonWidget.builder(Text.literal("Back"), button -> close())
                .dimensions(width / 2 - size - 2, height - 26, size, 20).build());
        install = addDrawableChild(ButtonWidget.builder(Text.literal("Download"), button -> install())
                .dimensions(width / 2 + 2, height - 26, size, 20).build());
        previous = addDrawableChild(ButtonWidget.builder(Text.literal("Previous"), button -> { page--; tick(); })
                .dimensions(width / 2 - size - 2, height - 51, size, 20).build());
        next = addDrawableChild(ButtonWidget.builder(Text.literal("Next"), button -> { page++; tick(); })
                .dimensions(width / 2 + 2, height - 51, size, 20).build());
        int verifyWidth = Math.min(180, width - 24);
        verify = addDrawableChild(ButtonWidget.builder(Text.literal("Verify installed files"), button -> verifyInstalled())
                .dimensions((width - verifyWidth) / 2, height - 76, verifyWidth, 20).build());
        tick();
    }

    private void install() {
        installing = true;
        status = "Downloading and verifying files from Modrinth…";
        tick();
        var game = client;
        var approved = plan;
        CompletableFuture.runAsync(() -> {
            try {
                Modrinth.install(approved, FabricLoader.getInstance().getGameDir());
                game.execute(() -> {
                    installing = false;
                    if (game.currentScreen == this) verifyInstalled();
                });
            } catch (Exception error) {
                game.execute(() -> {
                    installing = false;
                    status = "Couldn't install the downloads. " + error.getMessage();
                    tick();
                });
            }
        });
    }

    @Override
    public void tick() {
        int last = Math.max(0, (rows.size() - 1) / pageSize);
        page = Math.clamp(page, 0, last);
        previous.active = page > 0;
        next.active = page < last;
        verify.active = !checking && !installing;
        install.active = !checking && !installing && plan != null && !plan.downloads().isEmpty();
    }

    @Override public void close() { if (!installing) client.setScreen(back); }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, getTitle(), width / 2, 8, 0xffffff);
        int y = 22;
        var lines = textRenderer.wrapLines(Text.literal(status), width - 20);
        for (var line : lines.subList(0, Math.min(lines.size(), 3))) {
            context.drawCenteredTextWithShadow(textRenderer, line, width / 2, y, 0xd0d0d0);
            y += 9;
        }
        y = 53;
        int first = page * pageSize;
        for (var row : rows.subList(first, Math.min(first + pageSize, rows.size()))) {
            context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(row, width - 20), 10, y, 0xffffff);
            y += 12;
        }
    }
}
