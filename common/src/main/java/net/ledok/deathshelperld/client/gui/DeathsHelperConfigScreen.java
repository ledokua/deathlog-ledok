package net.ledok.deathshelperld.client.gui;

import net.ledok.deathshelperld.client.DeathsHelperConfig;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.Theme;
import net.ledok.vectorlib.client.canvas.VectorCanvas;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.settings.Option;
import net.ledok.vectorlib.client.canvas.settings.Settings;
import net.ledok.vectorlib.client.canvas.settings.SettingsView;
import net.ledok.vectorlib.client.canvas.settings.ToggleOption;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.presentation.CanvasScreen;
import net.ledok.vectorlib.client.presentation.Placement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;
import java.util.function.Predicate;

/** The mod's options. Opens from the title screen (Mod Menu, the mods list) as well as in game. */
public final class DeathsHelperConfigScreen {

    private DeathsHelperConfigScreen() {}

    public static Screen create(@Nullable Screen parent) {
        return new ConfigScreen(parent);
    }

    private static Settings settings() {
        return new Settings()
                .add(toggle("screenshotsEnabled", true, false, config -> config.screenshotsEnabled, (config, value) -> config.screenshotsEnabled = value))
                .add(toggle("deathCoordinatesInChat", true, false, config -> config.deathCoordinatesInChat, (config, value) -> config.deathCoordinatesInChat = value))
                .add(toggle("newestFirst", true, true, config -> config.newestFirst, (config, value) -> config.newestFirst = value));
    }

    private static ToggleOption toggle(String name, boolean hint, boolean defaultValue, Predicate<DeathsHelperConfig> get, BiConsumer<DeathsHelperConfig, Boolean> set) {
        var key = "deathshelper_ld.config.option." + name;
        // DeathsHelperConfig.get() at change time: loading the config replaces the instance.
        var option = Option.toggle(Component.translatable(key), get.test(DeathsHelperConfig.get()), value -> {
            set.accept(DeathsHelperConfig.get(), value);
            DeathsHelperConfig.save();
        }).defaultValue(defaultValue);
        if (hint) option.hint(Component.translatable(key + ".tooltip"));
        return option;
    }

    private static final class ConfigScreen extends CanvasScreen {

        private static final float MAX_WIDTH = 400;

        private final @Nullable Screen parent;
        private final Flex root;
        private final Flex panel;
        private float partialTick;

        ConfigScreen(@Nullable Screen parent) {
            super(Component.translatable("deathshelper_ld.config.title"), VectorCanvas.create(MAX_WIDTH, 240), Placement.Screen.center());
            this.parent = parent;

            fillWindow();
            canvas.theme(DeathsHelperTheme.THEME);
            Theme t = canvas.theme();

            root = canvas.add(Flex.column().alignItems(Align.CENTER).padding(15));
            root.sizing(Sizing.fill(), Sizing.fill());

            panel = root.item(Flex.column().gap(6).padding(Insets.of(8)).backgroundFill(t.surface()));
            panel.sizing(Sizing.fixed(MAX_WIDTH), Sizing.expand());

            panel.item(TextNode.of(getTitle()).color(t.ink()).shadow(true)).alignSelf(Align.CENTER);

            var view = new SettingsView(settings(), MAX_WIDTH - 16).controlWidth(12).remember("deathshelper_ld:config");
            view.sizing(Sizing.fill(), Sizing.expand());
            panel.item(view);

            panel.item(new Button(120, 20, CommonComponents.GUI_DONE, this::onClose)).alignSelf(Align.CENTER);
        }

        @Override
        protected void init() {
            root.padding(width < 420 || height < 260 ? 4 : 15);
            super.init();
        }

        @Override
        protected void onCanvasResized(float width, float height) {
            panel.sizing(Sizing.fixed(Math.min(MAX_WIDTH, width - root.padding().horizontal())), Sizing.expand());
        }

        @Override
        public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            this.partialTick = partialTick;
            super.render(graphics, mouseX, mouseY, partialTick);
        }

        /** Vanilla's options backdrop: the panorama from the title screen, the blurred world in game. */
        @Override
        protected void drawBackground(GuiGraphics graphics) {
            if (Minecraft.getInstance().level == null) renderPanorama(graphics, partialTick);
            renderBlurredBackground(partialTick);
            renderMenuBackground(graphics);
        }

        @Override
        public boolean isPauseScreen() {
            return true;
        }

        @Override
        public void onClose() {
            Minecraft.getInstance().setScreen(parent);
        }
    }
}
