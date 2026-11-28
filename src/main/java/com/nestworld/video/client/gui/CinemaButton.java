package com.nestworld.video.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * Flat, left-aligned rows keep long release names and episode numbers easy to scan.
 * {@code selected} marks the current tab/episode (red outline), {@code primary} the main action (red fill).
 */
public final class CinemaButton extends Button {
    /** {@code nav}: a sidebar entry, flat until hovered; selected shows a red bar on its left. */
    public boolean selected, primary, centered, nav;
    /** A pixel icon before the label ({@link Icons}); {@code iconOnly} hides the label (it still names the button), {@code iconOutline} draws only its edge. */
    public String[] icon;
    public boolean iconOnly, iconOutline;

    public CinemaButton(Component label, int x, int y, int w, OnPress action) {
        super(x,y,w,20,label,action,DEFAULT_NARRATION);
    }
    @Override public void renderWidget(GuiGraphics g, int mx, int my, float partial) {
        boolean focus = isHoveredOrFocused();
        int fill = !active ? Theme.DISABLED
                : primary ? (focus ? Theme.ACCENT_HOVER : Theme.ACCENT)
                : selected ? Theme.ACCENT_SOFT
                : nav ? (focus ? Theme.BUTTON : 0)
                : focus ? Theme.BUTTON_HOVER : Theme.BUTTON;
        if (selected && active && !primary) StarMenuPaint.round(g,getX(),getY(),width,height,2,Theme.ACCENT);
        StarMenuPaint.round(g,getX()+(selected && active && !primary ? 1 : 0),getY()+(selected && active && !primary ? 1 : 0),
                width-(selected && active && !primary ? 2 : 0),height-(selected && active && !primary ? 2 : 0),2,fill);
        if (nav && selected && active) StarMenuPaint.round(g,getX(),getY()+3,3,height-6,1,Theme.ACCENT);
        var font = Minecraft.getInstance().font;
        String label = iconOnly ? "" : getMessage().getString();
        int color = !active ? Theme.DIM : primary ? 0xFFFFFFFF : selected ? Theme.TEXT : nav ? Theme.MUTED : Theme.TEXT;
        if (nav && focus && active) color = Theme.TEXT;
        int iconColor = nav && selected && active ? Theme.ACCENT_TEXT : color;
        int iw = icon == null ? 0 : Icons.SIZE + (label.isEmpty() ? 0 : 5);
        int ty = getY() + (height - 8) / 2, iy = getY() + (height - Icons.SIZE) / 2;
        if (centered || width <= 30 || label.isEmpty()) {
            int x = getX() + (width - iw - font.width(label)) / 2;
            if (icon != null) Icons.draw(g, icon, x, iy, iconColor, iconOutline);
            g.drawString(font, label, x + iw, ty, color, false);
            return;
        }
        int x = getX() + (nav ? 9 : 7);
        if (icon != null) { Icons.draw(g, icon, x, iy, iconColor, iconOutline); x += iw; }
        int room = getX() + width - 7 - x;
        if (font.width(label) > room) label = font.plainSubstrByWidth(label, Math.max(1, room - 8)) + "…";
        g.drawString(font, label, x, ty, color, false);
    }
}
