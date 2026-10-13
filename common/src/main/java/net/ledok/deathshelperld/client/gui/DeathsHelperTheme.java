package net.ledok.deathshelperld.client.gui;

import net.ledok.vectorlib.client.canvas.Theme;
import net.ledok.vectorlib.client.canvas.widget.WidgetStyle;
import net.ledok.vectorlib.client.canvas.widget.WidgetStyle.Skin;

/**
 * The look: dark translucent ({@code #77000000}) panels over the world, flat borderless buttons, and the teal of
 * the mod icon as the accent.
 */
final class DeathsHelperTheme {

    static final int ACCENT = 0xFF2BD9B0;

    static final WidgetStyle WIDGETS = new WidgetStyle(
            flat(0x77000000), flat(0x77AFAFAF), flat(0x99000000), flat(0x44000000),
            new Skin.Flat(0x66000000, 0x40FFFFFF, 1, 0), new Skin.Flat(0x88000000, ACCENT, 1, 0),
            new Skin.Flat(0xF0141414, 0xFF3C3C3C, 1, 0),
            0xFFFFFFFF, 0xFFFFFFA0, 0xFF8A8A8A, 0xFF8A8A8A, ACCENT, 0x802BD9B0,
            20, 20, 4, true);

    static final Theme THEME = new Theme(
            0x77000000, 0x66000000, 0x40FFFFFF,
            0xFFFFFFFF, 0xFFB4B4B4, 0xFF8A8A8A,
            ACCENT, 0xFF55FF55, 0xFFFFAA00, 0xFFFF5555,
            0x00000000, 0x14FFFFFF, 0x88000000,
            WIDGETS);

    /** Buttons that delete something. */
    static final WidgetStyle DANGER = new WidgetStyle(
            flat(0x88601414), flat(0xAA9A2020), flat(0xCC501010), WIDGETS.buttonDisabled(),
            WIDGETS.field(), WIDGETS.fieldFocused(), WIDGETS.popup(),
            0xFFFFFFFF, 0xFFFFFFFF, WIDGETS.textDisabled(), WIDGETS.hint(), 0xFFFF7070, WIDGETS.selection(),
            20, 20, 4, true);

    private DeathsHelperTheme() {}

    private static Skin flat(int fill) {
        return new Skin.Flat(fill, 0, 0, 0);
    }
}
