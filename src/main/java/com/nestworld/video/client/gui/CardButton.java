package com.nestworld.video.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/** A result card: poster on the left, the title (up to two lines) and a muted line with season/year/type next to it. */
final class CardButton extends Button {
    private String title = "", meta = "", poster = "";
    /** Compact cards (voices) have no poster; {@code ratio} >= 0 draws an availability bar along the bottom. */
    boolean compact;
    /** Compact cards with a square logo (dubbing teams); without an image the team's initials on a colour of its own. */
    boolean logo;
    /** A small label in the top-right corner ("Озвучка", "Субтитри"). */
    String badge = "";
    /** Episode cards: the number shown in the square instead of a logo; {@code current} is the episode on the screen now. */
    String tile = "";
    boolean current;
    /** A grid tile: the poster across the top (cropped to fill it), title and details under it. */
    boolean tileMode;
    /** A wide picture on the left (cropped to fill it) instead of a 2:3 poster: the "continue watching" cards. */
    boolean wideThumb;
    float ratio = -1f;

    CardButton(int x, int y, int w, int h, OnPress action) {
        super(x, y, w, h, Component.empty(), action, DEFAULT_NARRATION);
    }

    void set(String title, String meta, String poster, float ratio) {
        this.ratio = ratio;
        set(title, meta, poster);
    }

    void set(String title, String meta, String poster) {
        this.title = title == null ? "" : title;
        this.meta = meta == null ? "" : meta;
        this.poster = poster == null ? "" : poster;
        setMessage(Component.literal(this.title));
    }

    @Override public void renderWidget(GuiGraphics g, int mx, int my, float partial) {
        if (tileMode) { renderTile(g, Minecraft.getInstance().font, isHoveredOrFocused()); return; }
        boolean focus = isHoveredOrFocused();
        var font = Minecraft.getInstance().font;
        boolean outline = active && (focus || current);
        if (outline) StarMenuPaint.round(g, getX(), getY(), width, height, 3, Theme.ACCENT);
        StarMenuPaint.round(g, getX() + (outline ? 1 : 0), getY() + (outline ? 1 : 0), width - (outline ? 2 : 0),
                height - (outline ? 2 : 0), 3, !active ? Theme.DISABLED : focus ? Theme.CARD_HOVER : Theme.CARD);

        // Poster, fitted into a 2:3 slot with a darker well behind it (compact cards have none, logo cards a square).
        int slotH = compact && !logo ? 0 : height - 8, slotW = compact && !logo ? 0 : logo ? slotH : wideThumb ? slotH * 3 / 2 : slotH * 2 / 3, px = getX() + (compact && !logo ? 3 : 6), py = getY() + 4;
        if (wideThumb) { slotH = height - 2; slotW = slotH * 3 / 2; px = getX() + 1; py = getY() + 1; }   // the picture reaches the card's edges
        if (logo) drawLogo(g, font, px, py, slotH);
        else if (!compact) {
            StarMenuPaint.round(g, px, py, slotW, slotH, 3, Theme.WELL);
            var image = PosterCache.get(poster);
            if (image != null && image.width() > 0 && image.height() > 0 && wideThumb) {
                float scale = Math.max(slotW / (float) image.width(), slotH / (float) image.height());
                int uw = Math.max(1, Math.round(slotW / scale)), vh = Math.max(1, Math.round(slotH / scale));
                g.blit(image.location(), px, py, slotW, slotH, (image.width() - uw) / 2f, (image.height() - vh) / 4f, uw, vh, image.width(), image.height());
                StarMenuPaint.maskCorners(g, px, py, slotW, slotH, 3, isHoveredOrFocused() && active ? Theme.CARD_HOVER : Theme.CARD);
                if (!tile.isBlank()) {   // the episode's number in the picture's corner
                    int bw = font.width(tile) + 6;
                    StarMenuPaint.round(g, px + 2, py + 2, bw, 11, 2, current ? Theme.ACCENT : 0xC0000000);
                    g.drawString(font, tile, px + 5, py + 4, 0xFFFFFFFF, false);
                }
            } else if (image != null && image.width() > 0 && image.height() > 0) {
                float scale = Math.min(slotW / (float) image.width(), slotH / (float) image.height());
                int w = Math.max(1, Math.round(image.width() * scale)), h = Math.max(1, Math.round(image.height() * scale));
                g.blit(image.location(), px + (slotW - w) / 2, py + (slotH - h) / 2, w, h, 0, 0,
                        image.width(), image.height(), image.width(), image.height());
                StarMenuPaint.maskCorners(g, px + (slotW - w) / 2, py + (slotH - h) / 2, w, h, 3, Theme.WELL);
            } else if (!tile.isBlank()) {   // no picture: the episode's number, large
                g.pose().pushPose();
                g.pose().translate(px + slotW / 2f, py + slotH / 2f - 8, 0);
                g.pose().scale(2f, 2f, 1f);
                g.drawCenteredString(font, tile, 0, 0, current ? Theme.ACCENT_TEXT : Theme.DIM);
                g.pose().popPose();
            } else {
                String initial = title.isBlank() ? "?" : title.substring(0, 1).toUpperCase();
                g.drawString(font, initial, px + (slotW - font.width(initial)) / 2, py + (slotH - 8) / 2, Theme.DIM, false);
            }
        }

        int textX = compact && !logo ? getX() + 12 : px + slotW + 8, maxWidth = getX() + width - 8 - textX;
        if (!badge.isBlank()) {
            int bw = font.width(badge) + 8, bx = getX() + width - 6 - bw;
            StarMenuPaint.round(g, bx, getY() + 4, bw, 12, 2, badge.equals("Субтитри") ? Theme.LINE : badge.equals("Нова") ? Theme.ACCENT : Theme.ACCENT_SOFT);
            g.drawString(font, badge, bx + 4, getY() + 6, badge.equals("Субтитри") ? Theme.MUTED : badge.equals("Нова") ? 0xFFFFFFFF : Theme.ACCENT_TEXT, false);
            maxWidth = Math.min(maxWidth, bx - 4 - textX);
        }
        int titleColor = active ? Theme.TEXT : Theme.DIM;
        List<FormattedCharSequence> lines = font.split(Component.literal(title), maxWidth);
        boolean slim = compact && height < 36;
        int shown = Math.min(slim || !compact && height < 50 ? 1 : 2, lines.size());
        int y = getY() + (slim ? (height - 8) / 2 - (ratio >= 0f ? 1 : 0) : 7);
        for (int i = 0; i < shown; i++) {
            if (i == 1 && lines.size() > 2) {
                String text = font.plainSubstrByWidth(title, maxWidth * 2);
                String second = text.length() > 0 ? font.plainSubstrByWidth(text.substring(Math.min(text.length(), cutAt(font, text, maxWidth))), maxWidth - 8) + "…" : "…";
                g.drawString(font, second, textX, y, titleColor, false);
            } else g.drawString(font, lines.get(i), textX, y, titleColor, false);
            y += 10;
        }
        if (!meta.isBlank() && !slim) g.drawString(font, font.plainSubstrByWidth(meta, maxWidth), textX, getY() + (compact ? 19 : ratio >= 0f ? height - 22 : height - 14), Theme.MUTED, false);
        if (ratio >= 0f) {
            int barX = compact && !logo ? getX() + 12 : textX, barW = compact && !logo ? width - 24 : getX() + width - 8 - textX, barY = getY() + height - (compact ? 8 : 10);
            StarMenuPaint.round(g, barX, barY, barW, 3, 1, Theme.LINE);
            int filled = Math.round(barW * Math.max(0f, Math.min(1f, ratio)));
            if (filled > 0) StarMenuPaint.round(g, barX, barY, Math.max(2, filled), 3, 1, !active ? Theme.DIM : ratio >= 0.999f ? Theme.DONE : Theme.ACCENT);
        }
    }

    /** A grid tile like a streaming site's: a wide picture in a thin frame, then the title (two lines) and details, no card behind. */
    private void renderTile(GuiGraphics g, net.minecraft.client.gui.Font font, boolean focus) {
        int ph = Math.max(20, height - 36), x = getX(), y = getY();
        boolean lit = active && (focus || current);
        StarMenuPaint.round(g, x, y, width, ph, 3, lit ? Theme.ACCENT : Theme.LINE);
        int t = lit ? 2 : 1, px = x + t, py = y + t, pw = width - 2 * t, h = ph - 2 * t;
        StarMenuPaint.round(g, px, py, pw, h, 2, Theme.WELL);
        var image = PosterCache.get(poster);
        if (image != null && image.width() > 0 && image.height() > 0) {
            // Cover: scale to fill the slot, keep the middle across and the upper part down (faces sit there).
            float scale = Math.max(pw / (float) image.width(), h / (float) image.height());
            int uw = Math.max(1, Math.round(pw / scale)), vh = Math.max(1, Math.round(h / scale));
            g.blit(image.location(), px, py, pw, h, (image.width() - uw) / 2f, (image.height() - vh) / 4f, uw, vh, image.width(), image.height());
            StarMenuPaint.maskCorners(g, px, py, pw, h, 2, lit ? Theme.ACCENT : Theme.LINE);
        } else {
            String initial = title.isBlank() ? "?" : title.replace("★ ", "").replace("▶ ", "").substring(0, 1).toUpperCase();
            g.drawString(font, initial, px + (pw - font.width(initial)) / 2, py + (h - 8) / 2, Theme.DIM, false);
        }
        if (!badge.isBlank()) {   // a release with nothing to watch yet: picture dimmed, the reason in a pill
            g.fill(px, py, px + pw, py + h, 0x88000000);
            StarMenuPaint.maskCorners(g, px, py, pw, h, 2, lit ? Theme.ACCENT : Theme.LINE);
            String b = ellipsis(font, badge, pw - 16);
            int bw = font.width(b) + 8;
            StarMenuPaint.round(g, px + 4, py + 4, bw, 13, 2, Theme.ACCENT);
            g.drawString(font, b, px + 8, py + 7, 0xFFFFFFFF, false);
        }
        if (ratio >= 0f) {
            StarMenuPaint.round(g, px + 3, py + h - 6, pw - 6, 3, 1, 0xC0000000);
            int filled = Math.round((pw - 6) * Math.max(0f, Math.min(1f, ratio)));
            if (filled > 0) StarMenuPaint.round(g, px + 3, py + h - 6, Math.max(2, filled), 3, 1, ratio >= 0.999f ? Theme.DONE : Theme.ACCENT);
        }
        // Title in up to two lines, broken between words; the second line ends in "…" when the rest does not fit.
        var lines = font.getSplitter().splitLines(title, width, net.minecraft.network.chat.Style.EMPTY);
        int ty = y + ph + 4, color = !active ? Theme.DIM : focus ? 0xFFFFFFFF : Theme.TEXT;
        if (!lines.isEmpty()) g.drawString(font, lines.get(0).getString(), x, ty, color, false);
        if (lines.size() > 1) {
            String rest = title.substring(Math.min(title.length(), lines.get(0).getString().length())).stripLeading();
            g.drawString(font, ellipsis(font, rest, width), x, ty + 10, color, false);
        }
        g.drawString(font, ellipsis(font, meta, width), x, ty + (lines.size() > 1 ? 21 : 11), Theme.MUTED, false);
    }
    private static String ellipsis(net.minecraft.client.gui.Font font, String text, int width) {
        return font.width(text) <= width ? text : font.plainSubstrByWidth(text, Math.max(1, width - 6)) + "…";
    }

    private static final int[] SWATCHES = {0xFF7A2E2E, 0xFF2E5A7A, 0xFF4E7A2E, 0xFF6A2E7A, 0xFF7A5A2E, 0xFF2E7A6A, 0xFF5A5A66};
    private void drawLogo(GuiGraphics g, net.minecraft.client.gui.Font font, int x, int y, int size) {
        if (!tile.isBlank()) {   // episode number: red while it plays, green once watched
            int fill = !active ? Theme.DISABLED : current ? Theme.ACCENT : ratio >= 0.999f ? 0xFF2F5A36 : Theme.WELL;
            StarMenuPaint.round(g, x, y, size, size, 3, fill);
            String n = font.width(tile) > size - 4 ? font.plainSubstrByWidth(tile, size - 4) : tile;
            g.drawString(font, n, x + (size - font.width(n)) / 2, y + (size - 8) / 2, active ? 0xFFFFFFFF : Theme.DIM, false);
            return;
        }
        var image = PosterCache.get(poster);
        if (image != null && image.width() > 0 && image.height() > 0) {
            g.blit(image.location(), x, y, size, size, 0, 0, image.width(), image.height(), image.width(), image.height());
            StarMenuPaint.maskCorners(g, x, y, size, size, 3, isHoveredOrFocused() && active ? Theme.CARD_HOVER : Theme.CARD);
            return;
        }
        String name = title.replace("★ ", "").trim();
        StarMenuPaint.round(g, x, y, size, size, 3, active ? SWATCHES[Math.floorMod(name.hashCode(), SWATCHES.length)] : Theme.DISABLED);
        var words = name.split("[\\s|+]+");
        String initials = words.length == 0 || words[0].isEmpty() ? "?" : (words[0].substring(0, 1)
                + (words.length > 1 && !words[1].isEmpty() ? words[1].substring(0, 1) : words[0].length() > 1 ? words[0].substring(1, 2) : "")).toUpperCase();
        g.drawString(font, initials, x + (size - font.width(initials)) / 2, y + (size - 8) / 2, active ? 0xFFFFFFFF : Theme.DIM, false);
    }

    /** Number of leading characters of {@code text} that fit on one line of the given width. */
    private static int cutAt(net.minecraft.client.gui.Font font, String text, int width) {
        return font.plainSubstrByWidth(text, width).length();
    }
}
