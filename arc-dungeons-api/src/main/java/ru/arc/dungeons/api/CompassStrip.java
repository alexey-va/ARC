package ru.arc.dungeons.api;

import java.util.List;
import java.util.Objects;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * ARC's compass projects one degree per cell, centered on the yaw.
 * The client pack selects the graphical strip, with a vanilla text fallback.
 */
public final class CompassStrip {
    /** Interior projection cells, excluding the text fallback's angle brackets. */
    public static final int WIDTH = 73;

    private static final int CENTER = WIDTH / 2;
    private static final double HALF_VIEW_DEGREES = CENTER;
    private static final TextColor ACCENT = TextColor.color(0xff6b6b);
    private static final TextColor SCALE = TextColor.color(0xe8dfd2);
    private static final Key FONT = Key.key("minecraft", "default");
    private static final List<Marker> CARDINALS = List.of(
            new Marker(0, "S", ACCENT.value()), new Marker(90, "W", ACCENT.value()),
            new Marker(180, "N", ACCENT.value()), new Marker(270, "E", ACCENT.value()));
    private static final Key COMPASS = Key.key("arc", "compass");
    // Bitmap rows in arc:compass. Each glyph has a matching negative advance at its code point + 0x10.
    private static final String ICONS = "◇←→↑↓↕☠⚔□!⚑○♧↔★";
    private static final String MARKS = "SWNE▲¤+×÷≡●";

    private CompassStrip() {}

    /**
     * A marker's absolute bearing, one Unicode code point, and 24-bit RGB color.
     * Later markers in a list render over earlier markers in the same cell.
     */
    public record Marker(double bearingDegrees, String glyph, int colorRgb) {
        public Marker {
            Objects.requireNonNull(glyph, "glyph");
            if (glyph.codePointCount(0, glyph.length()) != 1) {
                throw new IllegalArgumentException("A compass marker must be one Unicode code point");
            }
        }
    }

    /**
     * Renders one selected target, adding a turn arrow at the appropriate edge
     * when its bearing is outside the strip's 72-degree span. Yaw and bearing
     * use Bukkit's compass orientation: 0=south, 90=west, 180=north, 270=east.
     * The farm's ♧ shows a wheat ear with the pack and a diamond without it.
     */
    public static Component render(float yawDegrees, double targetBearingDegrees, String markerGlyph, int markerColorRgb) {
        return render(yawDegrees, List.of(new Marker(targetBearingDegrees, markerGlyph, markerColorRgb)), true);
    }

    /** Renders visible markers; each bearing is absolute in Bukkit's compass orientation. */
    public static Component render(float yawDegrees, List<Marker> markers) {
        return render(yawDegrees, Objects.requireNonNull(markers, "markers"), false);
    }

    /** Returns the visible cell for a bearing, or -1 when it is invalid or outside the view. */
    public static int cellIndex(float yawDegrees, double bearingDegrees) {
        double relative = relativeBearing(yawDegrees, bearingDegrees);
        if (!Double.isFinite(relative) || relative < -HALF_VIEW_DEGREES || relative > HALF_VIEW_DEGREES) return -1;
        return (int) Math.round(CENTER + relative);
    }

    private static Component render(float yawDegrees, List<Marker> markers, boolean selected) {
        Marker[] cells = new Marker[WIDTH];
        char[] icons = new char[WIDTH];
        // Reserve space for higher-priority targets before their neighbours and cardinals.
        for (Marker marker : markers.reversed()) {
            Objects.requireNonNull(marker, "marker");
            int cell = cellIndex(yawDegrees, marker.bearingDegrees());
            if (cell < 0) {
                if (!selected) continue;
                double relative = relativeBearing(yawDegrees, marker.bearingDegrees());
                if (!Double.isFinite(relative)) continue;
                cell = relative < -HALF_VIEW_DEGREES ? 0 : WIDTH - 1;
                marker = new Marker(marker.bearingDegrees(), cell == 0 ? "←" : "→", marker.colorRgb());
            }
            place(cells, icons, cell, marker, selected);
        }
        for (Marker cardinal : CARDINALS) {
            int cell = cellIndex(yawDegrees, cardinal.bearingDegrees());
            if (cell >= 0) place(cells, icons, cell, cardinal, false);
        }
        return Component.translatable("arc.ui.compass.strip", "%s", fallback(cells, selected), themed(icons));
    }

    private static void place(Marker[] cells, char[] icons, int cell, Marker marker, boolean selected) {
        if (cells[cell] != null) return;
        cells[cell] = marker;
        if (marker.glyph().equals(" ")) return;
        // Text occupies one cell, a 9 px bitmap occupies three. Keep the text projection intact.
        for (int i = Math.max(0, cell - 2); i <= Math.min(WIDTH - 1, cell + 2); i++) {
            if (icons[i] != 0) return;
        }
        int icon = !selected && marker.glyph().equals("♧") ? -1 : ICONS.indexOf(marker.glyph());
        int mark = MARKS.indexOf(marker.glyph());
        // Uncatalogued markers retain their exact glyph in the fallback and use a generic target here.
        icons[cell] = mark >= 0 ? (char) ('\uE230' + mark) : (char) ('\uE201' + Math.max(0, icon));
    }

    private static Component fallback(Marker[] cells, boolean selected) {
        var strip = Component.text().content("<").color(ACCENT).font(FONT);
        int spaces = 0;
        for (int cell = 0; cell < WIDTH; cell++) {
            Marker marker = cells[cell];
            if (marker == null || marker.glyph().equals(" ")) {
                // Reserve room for the selected target's range without dropping a marker or cardinal.
                if (!selected || cell % 6 != 3) spaces++;
                continue;
            }
            if (spaces > 0) strip.append(Component.text(" ".repeat(spaces), SCALE));
            spaces = 0;
            String glyph = selected && marker.glyph().equals("♧") ? "◇" : marker.glyph();
            strip.append(Component.text(glyph, TextColor.color(marker.colorRgb() & 0x00ffffff)));
        }
        if (spaces > 0) strip.append(Component.text(" ".repeat(spaces), SCALE));
        return strip.append(Component.text(">", ACCENT)).build();
    }

    private static Component themed(char[] icons) {
        // Draw the 239 px frame and return to its origin. Icon centres span x=11..227 in 3 px steps.
        var text = new StringBuilder("\uE200\uE210");
        int cursor = 0;
        for (int cell = 0; cell < WIDTH; cell++) {
            char icon = icons[cell];
            if (icon == 0) continue;
            int left = 7 + 3 * cell;
            advance(text, left - cursor);
            text.append(icon).append((char) (icon + 0x10));
            cursor = left;
        }
        advance(text, 240 - cursor);
        return Component.text(text.toString(), NamedTextColor.WHITE).font(COMPASS)
                .shadowColor(ShadowColor.none()).decoration(TextDecoration.BOLD, false);
    }

    /** The font's eight positive spaces advance by 1, 2, 4, …, 128 pixels. */
    private static void advance(StringBuilder text, int pixels) {
        for (char space = '\uE220'; pixels > 0; space++, pixels >>= 1) {
            if ((pixels & 1) != 0) text.append(space);
        }
    }

    private static double relativeBearing(float yawDegrees, double bearingDegrees) {
        if (!Double.isFinite(bearingDegrees)) return Double.NaN;
        double heading = Float.isFinite(yawDegrees) ? ((yawDegrees % 360.0 + 360.0) % 360.0) : 0.0;
        double degrees = bearingDegrees - heading;
        return ((degrees % 360.0 + 540.0) % 360.0) - 180.0;
    }
}
