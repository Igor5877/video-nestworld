package com.nestworld.video.client.gui;

import net.minecraft.client.gui.GuiGraphics;

/** Pixel icons of the cinema menu, 9×9 masks drawn pixel by pixel so they stay sharp at any GUI scale. */
final class Icons {
    private Icons() {}
    static final int SIZE = 9;
    static final String[] HOME = {
            "....#....",
            "...###...",
            "..##.##..",
            ".##...##.",
            "##.....##",
            ".#.....#.",
            ".#.###.#.",
            ".#.#.#.#.",
            ".###.###."};
    static final String[] REFRESH = {
            "..####.#.",
            ".#....##.",
            "#....###.",
            "#........",
            "#.......#",
            "........#",
            ".###....#",
            ".##....#.",
            ".#.####.."};
    static final String[] SEARCH = {
            "..###....",
            ".#...#...",
            "#.....#..",
            "#.....#..",
            "#.....#..",
            ".#...#...",
            "..####...",
            "......##.",
            ".......##"};
    static final String[] LIBRARY = {
            "##.##.#..",
            "##.##.#..",
            "##.##..#.",
            "##.##..#.",
            "##.##..#.",
            "##.##...#",
            "##.##...#",
            "##.##...#",
            "#########"};
    static final String[] HEART = {
            ".........",
            ".##...##.",
            "####.####",
            "#########",
            "#########",
            ".#######.",
            "..#####..",
            "...###...",
            "....#...."};
    static final String[] SCREEN = {
            "#########",
            "#.......#",
            "#.......#",
            "#.......#",
            "#.......#",
            "#########",
            "....#....",
            "..#####..",
            "........."};
    static final String[] LOCK = {
            "..#####..",
            ".##...##.",
            ".#.....#.",
            ".#.....#.",
            "#########",
            "####.####",
            "####.####",
            "#########",
            "#########"};
    static final String[] GEAR = {
            "...#.#...",
            ".#.###.#.",
            "..#####..",
            ".##...##.",
            "###...###",
            ".##...##.",
            "..#####..",
            ".#.###.#.",
            "...#.#..."};
    static final String[] CLOSE = {
            "#.......#",
            ".#.....#.",
            "..#...#..",
            "...#.#...",
            "....#....",
            "...#.#...",
            "..#...#..",
            ".#.....#.",
            "#.......#"};
    static final String[] PLAY = {
            ".#.......",
            ".###.....",
            ".#####...",
            ".#######.",
            ".########",
            ".#######.",
            ".#####...",
            ".###.....",
            ".#......."};
    static final String[] PAUSE = {
            ".###.###.",
            ".###.###.",
            ".###.###.",
            ".###.###.",
            ".###.###.",
            ".###.###.",
            ".###.###.",
            ".###.###.",
            ".###.###."};
    static final String[] STOP = {
            ".........",
            ".#######.",
            ".#######.",
            ".#######.",
            ".#######.",
            ".#######.",
            ".#######.",
            ".#######.",
            "........."};
    static final String[] DICE = {
            ".#######.",
            "#.......#",
            "#.#...#.#",
            "#.......#",
            "#...#...#",
            "#.......#",
            "#.#...#.#",
            "#.......#",
            ".#######."};
    static final String[] STAR = {
            "....#....",
            "...###...",
            "...###...",
            "#########",
            ".#######.",
            "..#####..",
            "..#####..",
            ".###.###.",
            ".##...##."};
    static final String[] BACK = {
            ".....##..",
            "....##...",
            "...##....",
            "..##.....",
            ".##......",
            "..##.....",
            "...##....",
            "....##...",
            ".....##.."};
    static final String[] NEXT = {
            "..##.....",
            "...##....",
            "....##...",
            ".....##..",
            "......##.",
            ".....##..",
            "....##...",
            "...##....",
            "..##....."};
    static final String[] PERSON = {
            "...###...",
            "..#####..",
            "..#####..",
            "...###...",
            ".........",
            "..#####..",
            ".#######.",
            "#########",
            "#########"};
    static final String[] LIST = {
            ".........",
            "##.######",
            "##.######",
            ".........",
            "##.######",
            "##.######",
            ".........",
            "##.######",
            "##.######"};

    /** Draws the mask with its top-left corner at x,y; {@code outline} keeps only the edge pixels (an empty star). */
    static void draw(GuiGraphics g, String[] mask, int x, int y, int color, boolean outline) {
        for (int r = 0; r < mask.length; r++)
            for (int c = 0; c < mask[r].length(); c++) {
                if (!on(mask, r, c)) continue;
                if (outline && on(mask, r - 1, c) && on(mask, r + 1, c) && on(mask, r, c - 1) && on(mask, r, c + 1)) continue;
                g.fill(x + c, y + r, x + c + 1, y + r + 1, color);
            }
    }
    static void draw(GuiGraphics g, String[] mask, int x, int y, int color) { draw(g, mask, x, y, color, false); }
    private static boolean on(String[] mask, int r, int c) {
        return r >= 0 && r < mask.length && c >= 0 && c < mask[r].length() && mask[r].charAt(c) == '#';
    }
}
