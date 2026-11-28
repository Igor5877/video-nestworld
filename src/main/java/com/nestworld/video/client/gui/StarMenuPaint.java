package com.nestworld.video.client.gui;

import net.minecraft.client.gui.GuiGraphics;

/**
 * Panel and frame primitives for the cinema menu, with crisp 45° chamfered corners in the pixel style.
 * Started from Star Menu Standalone's MenuPaint (MIT, Copyright (c) 2026 Star Menu Standalone contributors).
 */
public final class StarMenuPaint {
    private StarMenuPaint() {}

    /** The window: a dark outline against the world, a thin frame and the fill; {@code accent} draws a strip along the top. */
    static void panel(GuiGraphics g, int x, int y, int w, int h, int fill, int accent) {
        round(g, x - 1, y - 1, w + 2, h + 2, 4, 0xFF000000);
        frame(g, x, y, w, h, 3, fill, Theme.LINE);
        if (accent != 0) round(g, x + 8, y, w - 16, 2, 1, accent);
    }

    /** A filled box with a one-pixel border; both have the same chamfered corners. */
    static void frame(GuiGraphics g, int x, int y, int w, int h, int radius, int fill, int border) {
        round(g, x, y, w, h, radius, border);
        round(g, x + 1, y + 1, w - 2, h - 2, Math.max(0, radius - 1), fill);
    }

    /** Cuts the corners of a picture to match the frames: paints the corner triangles in the colour behind it. */
    static void maskCorners(GuiGraphics g, int x, int y, int w, int h, int radius, int background) {
        int r = Math.max(0, Math.min(Math.min(radius, 3), Math.min(w, h) / 2));
        for (int row = 0; row < r; row++) {
            int inset = r - row;
            g.fill(x, y + row, x + inset, y + row + 1, background);
            g.fill(x + w - inset, y + row, x + w, y + row + 1, background);
            g.fill(x, y + h - row - 1, x + inset, y + h - row, background);
            g.fill(x + w - inset, y + h - row - 1, x + w, y + h - row, background);
        }
    }

    /**
     * A box with its corners cut at 45° ({@code radius} pixels, at most 3). Every pixel is filled once, so translucent
     * colours stay even right up to the corners.
     */
    public static void round(GuiGraphics g, int x, int y, int w, int h, int radius, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        int r = Math.max(0, Math.min(Math.min(radius, 3), Math.min(w, h) / 2));
        for (int row = 0; row < r; row++) {
            int inset = r - row;
            g.fill(x + inset, y + row, x + w - inset, y + row + 1, color);
            g.fill(x + inset, y + h - row - 1, x + w - inset, y + h - row, color);
        }
        g.fill(x, y + r, x + w, y + h - r, color);
    }
}
