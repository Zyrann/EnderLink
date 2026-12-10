package dev.enderlink.client;

import dev.enderlink.world.BackupSettings;
import dev.enderlink.world.WorldBackups;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

final class BackupSettingsScreen extends PartyScreen {
    private final Screen back;
    private final Path world;
    private final BackupSettings initial;
    private String message = "";
    private TextFieldWidget interval;
    private TextFieldWidget retention;
    private int left, top, panelWidth;

    BackupSettingsScreen(Screen back, Path world) {
        super(Text.literal("World backups"));
        this.back = back;
        this.world = world;
        BackupSettings settings;
        try {
            settings = BackupSettings.load(world);
        } catch (IOException | RuntimeException error) {
            LoggerFactory.getLogger("EnderLink").warn("Couldn't read world backup settings", error);
            settings = BackupSettings.DEFAULT;
            message = "Couldn't read saved settings. Save to replace them.";
        }
        initial = settings;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(310, width - 16);
        int panelHeight = 151;
        left = (width - panelWidth) / 2;
        top = Math.max(4, (height - panelHeight) / 2);
        usePanel(left, top, panelWidth, panelHeight);
        addDrawableChild(new PartyUi.IconButton(PartyUi.Icon.BACK, "Back", left + 10, top + 8, false, this::close));
        Path directory = WorldBackups.directory(world);
        var folder = addDrawableChild(new PartyUi.IconButton(PartyUi.Icon.FOLDER, "Open backup folder",
                left + panelWidth - 34, top + 8, false, () -> Util.getOperatingSystem().open(directory)));
        folder.active = Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS);

        String intervalText = interval == null ? Integer.toString(initial.intervalMinutes()) : interval.getText();
        String retentionText = retention == null ? Integer.toString(initial.retention()) : retention.getText();
        int entryX = left + panelWidth - 65;
        interval = numberField("Backup interval (minutes)", entryX, top + 40, 3, intervalText);
        retention = numberField("Backups to keep", entryX, top + 70, 2, retentionText);
        addDrawableChild(PartyUi.socialButton("Save", left + panelWidth - 86, top + 122, 74, true, this::save));
    }

    private TextFieldWidget numberField(String label, int x, int y, int maxLength, String value) {
        var field = addDrawableChild(new TextFieldWidget(textRenderer, x, y, 53, 20, Text.literal(label)));
        field.setMaxLength(maxLength);
        field.setTextPredicate(text -> text.chars().allMatch(ch -> ch >= '0' && ch <= '9'));
        field.setEditableColor(PartyUi.ACCENT);
        field.setText(value);
        field.setChangedListener(ignored -> message = "");
        return field;
    }

    private void save() {
        if (interval.getText().isEmpty() || retention.getText().isEmpty()) {
            message = "Enter both an interval and a backup count.";
            return;
        }
        try {
            new BackupSettings(Integer.parseInt(interval.getText()), Integer.parseInt(retention.getText())).save(world);
            close();
        } catch (IllegalArgumentException invalid) {
            message = invalid.getMessage();
        } catch (IOException | SecurityException error) {
            LoggerFactory.getLogger("EnderLink").warn("Couldn't save world backup settings", error);
            message = "Couldn't save backup settings. Check the world folder.";
        }
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);
        context.fill(left + 1, top + 2, left + panelWidth - 1, top + 35, PartyUi.CARD);
        context.fill(left + 1, top + 34, left + panelWidth - 1, top + 35, PartyUi.RULE);
        label(context, "World backups", left + 42, top + 14, panelWidth - 82, PartyUi.ACCENT);
        label(context, "Interval in minutes", left + 12, top + 47, panelWidth - 84, PartyUi.ACCENT);
        label(context, "Backups to keep", left + 12, top + 77, panelWidth - 84, PartyUi.ACCENT);
        label(context, "Enter 0 to turn off scheduled backups.", left + 12, top + 96, panelWidth - 24, PartyUi.MUTED);
        label(context, message, left + 12, top + 109, panelWidth - 24, PartyUi.MUTED);
    }

    private void label(DrawContext context, String text, int x, int y, int maxWidth, int color) {
        if (maxWidth > 0) context.drawText(textRenderer, textRenderer.trimToWidth(text, maxWidth), x, y, color, false);
    }

    @Override public void close() { client.setScreen(back); }
}
