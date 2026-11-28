package com.nestworld.video;

import com.nestworld.video.block.*;
import com.nestworld.video.client.ClientData;
import com.nestworld.video.client.gui.VideoScreenScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Opt-in (-Pguitest): opens the screen-control menu directly (no network) and takes screenshots of its views. */
@Mod.EventBusSubscriber(modid = CinemaMod.MOD_ID, value = Dist.CLIENT)
public class GuiSelfTest {
    static final BlockPos ORIGIN = new BlockPos(4, -60, 5);
    static boolean launched, scene, ready;
    static int ticks, capture, shots, waitUntil;
    static long start = System.nanoTime();
    static volatile Throwable failure;
    static final boolean PLAY = Boolean.getBoolean("nestworldvideo.guiplay");
    /** -Pguiview: the window stays visible and the game stays open after the screenshots, to try the menu by hand. */
    static final boolean VIEW = Boolean.getBoolean("nestworldvideo.guiview");
    static final boolean RELAY = Boolean.getBoolean("nestworldvideo.guirelay");
    static final String PLAY_URL = RELAY ? "http://127.0.0.1:18080/smpte.m3u8" : "file:///tmp/claude-0/spike/media/smpte.m3u8";
    static {
        if (RELAY) {
            try {   // a tiny "video host" for the relay test
                var origin = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 18080), 0);
                origin.createContext("/", ex -> {
                    var f = Path.of("/tmp/claude-0/spike/media").resolve(ex.getRequestURI().getPath().substring(1));
                    if (!Files.exists(f)) { ex.sendResponseHeaders(404, -1); ex.close(); return; }
                    byte[] b = Files.readAllBytes(f);
                    ex.sendResponseHeaders(200, b.length); ex.getResponseBody().write(b); ex.close();
                });
                origin.start();
            } catch (Exception e) { throw new RuntimeException(e); }
        }
    }
    static String[] hall(String block) {   // four walls, a back wall and a ceiling; the ground is the floor, the screen stays untouched
        return new String[]{"fill -6 -60 -4 -6 -54 6 " + block, "fill 10 -60 -4 10 -54 6 " + block, "fill -6 -60 -4 10 -54 -4 " + block,
                "fill -6 -60 6 10 -54 6 " + block, "fill -6 -54 -4 10 -54 6 " + block};
    }
    static String[] concat(String[] a, String[] b) { var all = new String[a.length + b.length]; System.arraycopy(a, 0, all, 0, a.length); System.arraycopy(b, 0, all, a.length, b.length); return all; }
    static int restartAt, stopStage, stopTick, relayAt, leakStart;
    static long stopTime;
    static final boolean STUB = Boolean.getBoolean("nestworldvideo.guistub");
    static final boolean ANIME = Boolean.getBoolean("nestworldvideo.guianime");
    static int animeStage, animeTick;
    static final boolean SHARP = Boolean.getBoolean("nestworldvideo.guisharp");
    static final String[] ANIME_MODES = SHARP ? new String[]{"0", "60", "100"} : new String[]{"bicubic", "edge", "anime4k"};
    static final boolean HISTORY = Boolean.getBoolean("nestworldvideo.guihistory");
    static String shotPrefix = System.getProperty("nestworldvideo.guishots", "gui");

    static Category catalogue() {
        List<Video> videos = new ArrayList<>();
        for (String dub : new String[]{"Двоголосий закадровий", "Шалене Чаювання", "Шалене чаювання"})
            for (int i = 1; i <= (dub.startsWith("Дво") ? 14 : 12); i++) {
                var v = new Video("Епізод " + i + " — Старша школа DxD — " + dub, "Епізод " + i, dub.equals("Шалене Чаювання") ? "" : "https://example.invalid/" + dub.hashCode() + "/" + i + ".m3u8", "", "");
                v.setEpisodeInfo(String.valueOf(i), dub, "Старша школа DxD", "ashdi");
                videos.add(v);
            }
        if (PLAY) videos.set(0, withUrl(videos.get(0), PLAY_URL));
        var c = new Category("AniUA:high-school-dxd", videos);
        c.setDetails("Старша школа DxD", "", "Окремий реліз");
        return c;
    }

    static int field(Object screen, String name) throws ReflectiveOperationException {
        for (Class<?> c = screen.getClass(); c != null; c = c.getSuperclass()) {
            try { var f = c.getDeclaredField(name); f.setAccessible(true); return f.getInt(screen); } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }

    static Video withUrl(Video v, String url) {
        var copy = new Video(v.getTitle(), "", url, "", "");
        copy.setEpisodeInfo(v.getEpisode(), v.getDub(), "Старша школа DxD", "ashdi");
        return copy;
    }

    static List<Category> library() {
        List<Category> all = new ArrayList<>();
        all.add(catalogue());
        {   // a real Hikka slug: the voices tab fetches these teams' logos from Mikai (needs the internet)
            List<Video> videos = new ArrayList<>();
            for (String team : new String[]{"Inari", "Amanogawa", "Glass Moon (GM)", "Glass Moon SUB", "Робота Голосом", "FanVoxUA", "TuTaZaSho"})
                for (int e = 1; e <= 4; e++) {
                    var v = new Video("Епізод " + e + " — " + team, "", "https://example.invalid/frieren/" + team.hashCode() + "/" + e + ".m3u8", "", "");
                    v.setEpisodeInfo(String.valueOf(e), team, "Проводжальниця Фрірен", "ashdi");
                    videos.add(v);
                }
            var frieren = new Category("AniUA:sousou-no-frieren-ad4e3e", videos);
            frieren.setDetails("Проводжальниця Фрірен", "", "Сезон 1");
            all.add(frieren);
        }
        String[][] shows = {
            {"Котяча вдячність", "Фільм", "1"}, {"Убивця демонів: До селища ковалів", "Сезон 3", "11"},
            {"Місто Демонів: Шінджюку", "Окремий реліз", "13"}, {"Демоничка з нашого району — 2 сезон", "Сезон 2", "12"},
            {"Дівчата і танки: Фінал — 4 частина", "Фільм", "1"}, {"Дуже довга назва тайтлу, яка точно не вміститься у два рядки картки", "Окремий реліз", "24"}};
        for (int i = 0; i < shows.length; i++) {
            List<Video> videos = new ArrayList<>();
            for (int e = 1; e <= Integer.parseInt(shows[i][2]); e++) {
                var v = new Video("Епізод " + e, "", "https://example.invalid/lib" + i + "/" + e + ".m3u8", "", "");
                v.setEpisodeInfo(String.valueOf(e), "Озвучка", shows[i][0], "ashdi");
                videos.add(v);
            }
            var c = new Category("AniUA:show-" + i, videos);
            c.setDetails(shows[i][0], "https://cdn.hikka.io/test/" + i + ".jpg", shows[i][1]);
            all.add(c);
        }
        return all;
    }

    static java.awt.image.BufferedImage poster(int index) {
        var img = new java.awt.image.BufferedImage(200, 300, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var g = img.createGraphics();
        g.setPaint(new java.awt.GradientPaint(0, 0, new java.awt.Color(40 + index * 30, 80, 200 - index * 20), 200, 300, new java.awt.Color(20, 20, 60)));
        g.fillRect(0, 0, 200, 300);
        g.setColor(new java.awt.Color(255, 255, 255, 200));
        g.setFont(new java.awt.Font("SansSerif", java.awt.Font.BOLD, 120));
        g.drawString(String.valueOf(index + 1), 55, 190);
        g.dispose();
        return img;
    }

    static void pause() { try { Thread.sleep(3); } catch (InterruptedException ignored) { } }

    static void click(String text) {
        var mc = Minecraft.getInstance();
        // The test client runs with the default (English) language: accept the English label of translated buttons too.
        String alias = switch (text) { case "Екран" -> "Screen"; case "Пауза" -> "Pause"; default -> text; };
        var b = mc.screen.children().stream().filter(e -> e instanceof Button bt && (bt.getMessage().getString().equals(text) || bt.getMessage().getString().trim().endsWith(text)
                || bt.getMessage().getString().trim().endsWith(alias))).map(e -> (Button) e).findFirst().orElseThrow(() -> new AssertionError("no button " + text));
        b.onPress();
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean("nestworldvideo.guitest") || event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        if (!VIEW) GLFW.glfwHideWindow(mc.getWindow().getWindow());
        mc.options.pauseOnLostFocus = false;
        if (failure != null) { failure.printStackTrace(); System.out.println("NESTWORLD GUI TEST FAIL"); mc.stop(); return; }
        if (!VIEW && System.nanoTime() - start > 900_000_000_000L) { System.out.println("NESTWORLD GUI TEST TIMEOUT"); mc.stop(); return; }
        if (!launched && mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
            launched = true;
            if (STUB) com.nestworld.video.content.ContentConfig.ADULT_DEFAULT.set("nobody");
            if (PLAY) com.nestworld.video.NestworldConfig.DEBUG_STATS.set(true);   // the playback statistics include the audio output latency
            if (RELAY) {   // config values only exist once the mod's config is loaded, i.e. now
                com.nestworld.video.relay.RelayConfig.ENABLED.set(true);
                com.nestworld.video.relay.RelayConfig.ALLOW_PRIVATE_ORIGINS.set(!Boolean.getBoolean("nestworldvideo.guirelaydeny"));   // the test origin is on 127.0.0.1; "deny" checks the SSRF guard
                com.nestworld.video.relay.RelayConfig.MIN_VIEWERS.set(1);
            }
            mc.options.renderDistance().set(4); mc.options.simulationDistance().set(5);
            mc.options.guiScale().set(2);
            boolean small = Integer.getInteger("nestworldvideo.guiscale", 2) > 2;
            mc.getWindow().setWindowed(small ? 870 : 1280, small ? 530 : 800);
            mc.createWorldOpenFlows().createFreshLevel("Gui-Test-" + System.currentTimeMillis(),
                new LevelSettings("gui test", GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                new WorldOptions(7L, false, false),
                reg -> reg.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        }
        if (mc.level == null || mc.player == null || mc.getSingleplayerServer() == null) return;
        mc.mouseHandler.releaseMouse();
        if (!scene) {
            scene = true;
            mc.getSingleplayerServer().execute(() -> {
                try {
                    var level = mc.getSingleplayerServer().overworld();
                    for (int x = -2; x <= 10; x++) for (int z = -2; z <= 10; z++) level.getChunk(x >> 4, z >> 4);
                    level.setBlock(ORIGIN, ModBlocks.VIDEO_SCREEN_BLOCK.get().defaultBlockState().setValue(VideoScreenBlock.FACING, Direction.NORTH), 2);
                    var be = (VideoScreenBlockEntity) level.getBlockEntity(ORIGIN);
                    be.setVideo(catalogue().getVideos().get(0));
                    if (STUB) {   // an 18+ video on a wall for a player without access
                        var adultCategory = new Category("AniUA:adult-test", new java.util.ArrayList<>(java.util.List.of(
                                new Video("toon", "", "file:///tmp/claude-0/toon/toon.m3u8", "", ""))));
                        adultCategory.setRating("rx");
                        CinemaMod.videoConfig = new VideoConfig(new java.util.ArrayList<>(java.util.List.of(adultCategory)));
                    }
                    if (ANIME || STUB) {   // a 6x3 wall in front of the player playing a small line-art video
                        for (int r = 0; r < 3; r++) for (int c = 0; c < 6; c++)
                            level.setBlock(ORIGIN.relative(Direction.NORTH.getCounterClockWise(), c).above(r),
                                    ModBlocks.VIDEO_SCREEN_BLOCK.get().defaultBlockState().setValue(VideoScreenBlock.FACING, Direction.NORTH), 2);
                        be.assemble();
                        boolean longVideo = Boolean.getBoolean("nestworldvideo.guiacoustics") || Boolean.getBoolean("nestworldvideo.guiglow") || Boolean.getBoolean("nestworldvideo.guidisplay");   // the acoustics test must keep playing for a while
                        be.setVideo(new Video("toon", "", System.getProperty("nestworldvideo.guiurl") != null ? System.getProperty("nestworldvideo.guiurl") : longVideo ? (Boolean.getBoolean("nestworldvideo.guidisplay") || Boolean.getBoolean("nestworldvideo.guiglow") ? "file:///tmp/claude-0/chart/chart.m3u8" : "file:///tmp/claude-0/spike/media/long.m3u8") : "file:///tmp/claude-0/toon/toon.m3u8", "", ""));
                        if (longVideo) be.setRepeat(true);
                        be.play();
                        if (Boolean.getBoolean("nestworldvideo.guimulti")) {   // two more 2x2 screens beside the wall: only two of the three may decode
                            for (int x : new int[]{-3, 7}) {
                                BlockPos origin = new BlockPos(x, ORIGIN.getY(), ORIGIN.getZ());
                                for (int r = 0; r < 2; r++) for (int c = 0; c < 2; c++)
                                    level.setBlock(origin.relative(Direction.NORTH.getCounterClockWise(), c).above(r),
                                            ModBlocks.VIDEO_SCREEN_BLOCK.get().defaultBlockState().setValue(VideoScreenBlock.FACING, Direction.NORTH), 2);
                                if (level.getBlockEntity(origin) instanceof VideoScreenBlockEntity extra) {
                                    extra.assemble();
                                    extra.setVideo(new Video("chart", "", "file:///tmp/claude-0/chart/chart.m3u8", "", ""));
                                    extra.setRepeat(true);
                                    extra.play();
                                }
                            }
                        }
                        var source = mc.getSingleplayerServer().createCommandSourceStack().withSuppressedOutput();
                        for (String cmd : new String[]{"time set day", "weather clear", ANIME ? (Boolean.getBoolean("nestworldvideo.guifar") ? "tp @a 1.5 -60 -3 0 -3" : "tp @a 1.5 -60 3.2 0 -4") : "tp @a 1.5 -60 -2 0 -3"})
                            mc.getSingleplayerServer().getCommands().performPrefixedCommand(source, cmd);
                    }
                    ready = true;
                } catch (Throwable t) { failure = t; }
            });
        }
        if (!ready) return;
        try {
            ticks++;
            if (ticks == 30) mc.resizeDisplay();
            if (Boolean.getBoolean("nestworldvideo.guidisplay")) {   // needs -Pguianime: grey ramp + colour chart at fixed exposure, day and night, camera motion, things in front of the screen
                java.util.function.Consumer<String[]> run = cmds -> mc.getSingleplayerServer().execute(() -> {
                    var server = mc.getSingleplayerServer();
                    var src = server.createCommandSourceStack().withSuppressedOutput();
                    for (String cmd : cmds) server.getCommands().performPrefixedCommand(src, cmd);
                });
                if (ticks == 5) {   // the screen's own picture only: no colour glow, no block light
                    com.nestworld.video.NestworldConfig.SCREEN_GLOW.set(0);
                    com.nestworld.video.content.ContentConfig.SCREEN_LIGHT.set(false);
                }
                if (ticks == 20) { mc.options.hideGui = true; run.accept(new String[]{"time set noon", "weather clear", "tp @a 1.5 -60 0.5 0 0"}); }
                if (ticks == 150) { shotPrefix = "disp-day"; capture = 1; }
                if (ticks == 160) run.accept(new String[]{"time set midnight"});
                if (ticks == 290) { shotPrefix = "disp-night"; capture = 1; }
                if (ticks == 300) run.accept(new String[]{"fill 1 -60 3 1 -59 3 minecraft:stone", "fill 3 -59 4 3 -58 4 minecraft:glass_pane", "summon minecraft:armor_stand 3.8 -60 3.5 {NoGravity:1b}"});
                if (ticks == 330) { shotPrefix = "disp-night-occluded"; capture = 1; }
                if (ticks == 340) run.accept(new String[]{"tp @a 1.5 -60 0.5 -30 0"});
                if (ticks >= 350 && ticks <= 390) run.accept(new String[]{"tp @a 1.5 -60 0.5 " + (-30 + (ticks - 350) * 1.5) + " 0"});   // sweep the view across the screen
                if (ticks == 391) { shotPrefix = "disp-night-move"; capture = 1; }
                if (ticks == 392) { shotPrefix = "disp-night-move2"; capture = 1; }
                if (ticks == 400) run.accept(new String[]{"tp @a 1.5 -60 0.5 0 0", "time set noon"});
                if (ticks == 530) { shotPrefix = "disp-day-occluded"; capture = 1; }
                if (ticks == 540) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                return;
            }
            if (Boolean.getBoolean("nestworldvideo.guimulti")) {   // needs -Pguianime: three playing screens, decode_screens = 2
                java.util.function.Consumer<String> run = cmd -> mc.getSingleplayerServer().execute(() -> mc.getSingleplayerServer().getCommands()
                        .performPrefixedCommand(mc.getSingleplayerServer().createCommandSourceStack().withSuppressedOutput(), cmd));
                if (ticks == 5) { com.nestworld.video.NestworldConfig.DECODE_SCREENS.set(2); com.nestworld.video.NestworldConfig.DEBUG_STATS.set(true); }
                if (ticks == 20) { mc.options.hideGui = true; run.accept("tp @a 1.5 -60 -2 0 0"); }   // the wall in the middle; the left screen is a little nearer than the right
                if (ticks == 220) { shotPrefix = "multi-a"; capture = 1; }
                if (ticks == 230) run.accept("tp @a 1.5 -60 -2 -36 0");   // turn to the right screen: it plays, the left one gives way
                if (ticks == 380) { shotPrefix = "multi-b"; capture = 1; }
                if (ticks == 390) { System.out.println("NESTWORLD GUI TEST PASS: decoders " + com.nestworld.video.client.ClientVideoManager.getInstance().displays().size()); mc.stop(); }
                return;
            }
            if (Boolean.getBoolean("nestworldvideo.guispatial")) {   // needs -Pguianime, a stream with sound and OpenAL's wave writer (see tools): where the sound comes from
                // Phases of 5 s (3 s of sound, then silence that also lets a reverb ring out), so the recording can be cut
                // apart: facing the screen in the open, screen on the left, on the right, a stone wall between, far away,
                // inside a closed stone hall (screen and player both in it).
                if (ticks == 5) com.nestworld.video.NestworldConfig.DEBUG_STATS.set(true);
                String[] spots = {"tp @a 2 -60 -1 0 0", "tp @a 2 -60 -1 90 0", "tp @a 2 -60 -1 -90 0",
                        "fill -4 -60 1 8 -55 1 stone|tp @a 2 -60 -1 0 0", "fill -4 -60 1 8 -55 1 air|tp @a 2 -60 -40 0 0",
                        "fill -7 -61 -7 10 -52 10 stone outline|tp @a 2 -60 -1 0 0", "fill -7 -61 -7 10 -52 10 air outline|tp @a 2 -60 -1 0 0",
                        "fill -7 -61 -7 10 -52 10 oak_planks outline|tp @a 2 -60 -1 0 0", "fill -7 -61 -7 10 -52 10 white_wool outline|tp @a 2 -60 -1 0 0",
                        "say end"};
                if (Boolean.getBoolean("nestworldvideo.guihall"))   // a long stone hall: 4, 12 and 24 blocks from the screen, then the same outdoors
                    spots = new String[]{"fill -9 -61 -40 12 -50 8 stone outline|tp @a 2 -60 1 0 0", "tp @a 2 -60 -7 0 0", "tp @a 2 -60 -19 0 0",
                            "fill -9 -61 -40 12 -50 8 air outline|fill -9 -61 -40 12 -61 8 grass_block|tp @a 2 -60 1 0 0", "tp @a 2 -60 -7 0 0",
                            "tp @a 2 -60 -19 0 0", "say end"};
                var display = com.nestworld.video.client.ClientVideoManager.getInstance().getDisplay(ORIGIN);
                Object audio = display == null ? null : audioOrNull(display);
                boolean sounding = audio != null && (boolean) call(audio, "isAvailable") && (boolean) call(audio, "isPlaying");
                if (soundStep == 0 && sounding) {
                    soundStep = 1; soundTick = ticks; display.setVolume(0);
                    for (var source : net.minecraft.sounds.SoundSource.values())   // only the screen in the recording
                        if (source != net.minecraft.sounds.SoundSource.MASTER && source != net.minecraft.sounds.SoundSource.RECORDS)
                            mc.options.getSoundSourceOptionInstance(source).set(0.0);
                }
                if (soundStep == 1) {
                    int t = ticks - soundTick, phase = t / 100, within = t % 100;
                    if (phase >= spots.length) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); return; }
                    if (within == 0) {
                        for (String cmd : spots[phase].split("\\|"))
                            mc.getSingleplayerServer().execute(() -> mc.getSingleplayerServer().getCommands().performPrefixedCommand(
                                    mc.getSingleplayerServer().createCommandSourceStack().withSuppressedOutput(), cmd));
                    }
                    if (within == 20 && phase < spots.length - 1) { display.setVolume(100); System.out.println("NESTWORLD SPATIAL phase " + phase + ": " + spots[phase]); }
                    if (within == 100 - 20) display.setVolume(0);
                }
                if (ticks == 1500 && soundStep == 0) throw new AssertionError("the sound never started");
                return;
            }
            if (Boolean.getBoolean("nestworldvideo.guisound")) {   // needs -Pguianime, a stream with sound (-Pguiurl) and ALSOFT_DRIVERS=null: volume above 100%, the sound engine restarted mid-video
                if (ticks == 5) com.nestworld.video.NestworldConfig.DEBUG_STATS.set(true);
                var display = com.nestworld.video.client.ClientVideoManager.getInstance().getDisplay(ORIGIN);
                Object audio = display == null ? null : audioOrNull(display);
                boolean sounding = audio != null && (boolean) call(audio, "isAvailable") && (boolean) call(audio, "isPlaying");
                if (soundStep == 0 && sounding) { display.setVolume(200); soundStep = 1; soundTick = ticks; }
                if (soundStep == 1 && ticks - soundTick == 40) {
                    float gain = (float) read(audio, "gain");
                    System.out.println("NESTWORLD SOUND: playing, gain at 200% = " + gain + ", clock " + call(audio, "clockUs"));
                    if (gain < 1.5f) throw new AssertionError("volume 200% gives gain " + gain);
                    display.setVolume(100);
                    mc.getSoundManager().reload();   // like choosing another output device
                    System.out.println("NESTWORLD SOUND: sound engine restarted");
                    soundStep = 2; soundTick = ticks;
                }
                if (soundStep == 2 && ticks - soundTick == 200) {
                    long clock = audio == null ? -1 : (long) call(audio, "clockUs");
                    System.out.println("NESTWORLD SOUND: after restart available=" + (audio != null && (boolean) call(audio, "isAvailable")) + " playing=" + sounding + " clock=" + clock);
                    if (!sounding || clock < 0) throw new AssertionError("the sound did not come back");
                    System.out.println("NESTWORLD GUI TEST PASS"); mc.stop();
                }
                if (ticks == 1500) throw new AssertionError("the sound never started (step " + soundStep + ")");
                return;
            }
            if (Boolean.getBoolean("nestworldvideo.guiglow")) {   // needs -Pguianime: night, a stone hall, the playing screen; screenshots with the glow off and on
                if (ticks == 5) com.nestworld.video.NestworldConfig.DEBUG_STATS.set(true);
                if (ticks == 20) { mc.options.hideGui = true; mc.getSingleplayerServer().execute(() -> {
                    var server = mc.getSingleplayerServer();
                    var src = server.createCommandSourceStack().withSuppressedOutput();
                    for (String cmd : concat(new String[]{"time set midnight", "weather clear", "tp @a 1.5 -60 -1 0 28", "setblock 2 -60 2 minecraft:soul_lantern", "setblock 0 -60 2 minecraft:redstone_torch"}, hall("minecraft:stone_bricks")))
                        server.getCommands().performPrefixedCommand(src, cmd);
                }); }
                if (ticks == 60) com.nestworld.video.NestworldConfig.SCREEN_GLOW.set(0);
                if (ticks == 200) { shotPrefix = "glow-off"; capture = 1; }
                if (ticks == 210) com.nestworld.video.NestworldConfig.SCREEN_GLOW.set(2);
                if (ticks == 320) { shotPrefix = "glow-mid"; capture = 1; }
                boolean external = System.getProperty("nestworldvideo.guiurl") != null;   // e.g. a slow connection: no jumps or pause
                boolean far = Boolean.getBoolean("nestworldvideo.guifarjumps");   // long jumps (+90 s, -60 s), e.g. on a playlist whose durations are off
                if ((!external || far) && (ticks == 250 || ticks == 290 || (far && ticks == 400))) mc.getSingleplayerServer().execute(() -> {   // jumps of +10 s and -10 s
                    if (mc.getSingleplayerServer().overworld().getBlockEntity(ORIGIN) instanceof com.nestworld.video.block.VideoScreenBlockEntity jump)
                        jump.seekBy(far ? (ticks == 250 ? 90_000 : ticks == 290 ? -60_000 : 45_000) : ticks == 250 ? 10_000 : -10_000, null);
                });
                if (!external && ticks == 330) mc.getSingleplayerServer().execute(() -> {   // paused on a frame: the light has to stay
                    if (mc.getSingleplayerServer().overworld().getBlockEntity(ORIGIN) instanceof com.nestworld.video.block.VideoScreenBlockEntity paused) paused.pause();
                });
                if (ticks == 440) { shotPrefix = "glow-high"; capture = 1; }
                if (ticks == 450) mc.getSingleplayerServer().execute(() -> mc.getSingleplayerServer().getCommands().performPrefixedCommand(
                        mc.getSingleplayerServer().createCommandSourceStack().withSuppressedOutput(), "tp @a 1.5 -60 1 180 15"));   // turn round: the back of the room
                if (ticks == 520) { shotPrefix = "glow-back"; capture = 1; }
                // A stream from outside (-Pguiurl) gets more time: e.g. a slow connection has to step down and recover.
                if (ticks == (System.getProperty("nestworldvideo.guiurl") != null ? 1800 : 530)) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                return;
            }
            if (Boolean.getBoolean("nestworldvideo.guilight")) {   // needs -Pguianime: a playing screen gives light, a stopped one does not
                var server = mc.getSingleplayerServer();
                java.util.function.Supplier<String> report = () -> {
                    var tile = mc.level.getBlockState(ORIGIN.relative(Direction.NORTH.getCounterClockWise(), 2));
                    int lit = 0, total = 0;
                    for (int r = 0; r < 3; r++) for (int c = 0; c < 6; c++) {
                        var st = mc.level.getBlockState(ORIGIN.relative(Direction.NORTH.getCounterClockWise(), c).above(r));
                        if (st.getBlock() instanceof VideoScreenBlock) { total++; if (st.getValue(VideoScreenBlock.LIT)) lit++; }
                    }
                    var front = ORIGIN.relative(Direction.NORTH, 3).relative(Direction.NORTH.getCounterClockWise(), 2);
                    return "lit tiles " + lit + "/" + total + ", client block light 3 blocks in front = " + mc.level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, front)
                            + ", light emission of a tile = " + tile.getLightEmission();
                };
                if (ticks == 100) System.out.println("LIGHT-TEST playing: " + report.get());
                if (ticks == 110) server.execute(() -> ((VideoScreenBlockEntity) server.overworld().getBlockEntity(ORIGIN)).stop());
                if (ticks == 160) System.out.println("LIGHT-TEST stopped: " + report.get());
                if (ticks == 170) server.execute(() -> ((VideoScreenBlockEntity) server.overworld().getBlockEntity(ORIGIN)).play());
                if (ticks == 220) { System.out.println("LIGHT-TEST playing again: " + report.get()); System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                return;
            }
            if (Boolean.getBoolean("nestworldvideo.guiacoustics")) {   // needs -Pguianime for the 6x3 screen; real world, real rays
                var acoustics = com.nestworld.video.client.ClientVideoManager.getInstance().getAcoustics();
                if (ticks == 20) mc.options.hideGui = true;
                // Stages every 100 ticks starting at 120: report, then change the world for the next stage.
                if (ticks >= 120 && (ticks - 120) % 100 == 60) {
                    var r = acoustics.lastResult(ORIGIN);
                    System.out.println("ACOUSTICS-TEST stage " + ((ticks - 120) / 100) + " -> " + r);
                }
                if (ticks >= 120 && (ticks - 120) % 100 == 99) {
                    int next = (ticks - 120) / 100 + 1;
                    var server = mc.getSingleplayerServer();
                    server.execute(() -> {
                        var src = server.createCommandSourceStack().withSuppressedOutput();
                        String[] cmds = switch (next) {
                            case 1 -> new String[]{"fill -3 -60 4 8 -57 4 minecraft:stone"};                                   // a stone wall in front of the screen
                            case 2 -> new String[]{"fill -1 -60 4 1 -58 4 minecraft:air"};                                      // an opening in front of the right half
                            case 3 -> concat(new String[]{"fill -3 -60 4 8 -57 4 minecraft:air"}, hall("minecraft:stone"));      // a stone hall around the viewer and the screen
                            case 4 -> hall("minecraft:white_wool");                                                              // the same hall in wool
                            default -> new String[0];
                        };
                        for (String cmd : cmds) server.getCommands().performPrefixedCommand(src, cmd);
                    });
                }
                if (ticks == 120 + 100 * 5 + 70) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                return;
            }
            if (STUB) {
                mc.options.hideGui = true;
                if (ticks == 150) { shotPrefix = "stub"; capture = 1; }
                if (ticks == 160) {
                    var be = (VideoScreenBlockEntity) mc.level.getBlockEntity(ORIGIN);
                    System.out.println("STUB-TEST adult=" + be.isAdult() + " allowed=" + com.nestworld.video.client.ClientData.isAdultAllowed()
                            + " display=" + com.nestworld.video.client.ClientVideoManager.getInstance().getDisplay(ORIGIN));
                    System.out.println("NESTWORLD GUI TEST PASS"); mc.stop();
                }
                return;
            }
            if (ANIME) {
                mc.options.hideGui = true;
                var display = com.nestworld.video.client.ClientVideoManager.getInstance().getDisplay(ORIGIN);
                if (animeStage == 0 && display != null && display.getPlaybackTime() > 3000) { animeStage = 1; animeTick = ticks; }
                if (animeStage >= 1 && animeStage <= ANIME_MODES.length) {
                    int i = animeStage - 1;
                    if (ticks == animeTick) { if (SHARP) { com.nestworld.video.NestworldConfig.UPSCALER.set("edge"); com.nestworld.video.NestworldConfig.SHARPNESS.set(Integer.parseInt(ANIME_MODES[i])); } else com.nestworld.video.NestworldConfig.UPSCALER.set(ANIME_MODES[i]); }
                    if (ticks == animeTick + 20) { shotPrefix = (SHARP ? "sharp-" : "anime-") + ANIME_MODES[i]; capture = 1; }
                    if (ticks == animeTick + 30) { animeStage++; animeTick = ticks; }
                }
                if (animeStage > ANIME_MODES.length) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                return;
            }
            if (ticks == 40) {
                for (int i = 0; i < 6; i++) com.nestworld.video.client.gui.PosterCache.put("https://cdn.hikka.io/test/" + i + ".jpg", poster(i));
                var lib = library();
                try {   // recommendations normally come from the server; the test menu has no server round trip
                    var field = VideoScreenScreen.class.getDeclaredField("RECOMMENDED");
                    field.setAccessible(true);
                    var recs = new ArrayList<com.nestworld.video.integration.HikkaCatalogClient.Title>();
                    String[] names = {"Проводжальниця Фрірен", "Магічна битва - 3 сезон", "Чіїкава", "Монолог травниці - 3 сезон", "Ван Піс", "Ґачіакута"};
                    for (int i = 0; i < names.length; i++) recs.add(new com.nestworld.video.integration.HikkaCatalogClient.Title("rec-" + i, names[i], "2025", "tv", "https://cdn.hikka.io/test/" + (i % 6) + ".jpg", "pg_13"));
                    ((java.util.Map<String, java.util.List<com.nestworld.video.integration.HikkaCatalogClient.Title>>) field.get(null)).put("ongoing", recs);
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                ClientData.setVideoConfig(new VideoConfig(lib));
                if (HISTORY) {
                    
                    com.nestworld.video.client.WatchHistory.useMemory();
                    var dxd = lib.get(0);
                    var firstDub = dxd.getVideos().get(0).getDub();
                    var dubVideos = dxd.getVideos().stream().filter(v -> v.getDub().equals(firstDub)).toList();
                    for (int i = 0; i < 3; i++) { com.nestworld.video.client.WatchHistory.record(dxd, dubVideos.get(i), 1_400_000, 1_440_000, 1080, true); pause(); }
                    com.nestworld.video.client.WatchHistory.record(dxd, dubVideos.get(3), 612_000, 1_440_000, 1080, false); pause();
                    var killer = lib.get(2);   // watched a whole episode: shelf offers the next one
                    com.nestworld.video.client.WatchHistory.record(killer, killer.getVideos().get(0), 1_400_000, 1_440_000, 720, true); pause();
                    var city = lib.get(3);     // barely started + favourite
                    com.nestworld.video.client.WatchHistory.record(city, city.getVideos().get(1), 300_000, 1_380_000, 720, false);
                    com.nestworld.video.client.WatchHistory.toggleFavorite(lib.get(1));
                    com.nestworld.video.client.WatchHistory.toggleFavorite(city);
                }
                var be = (VideoScreenBlockEntity) mc.level.getBlockEntity(ORIGIN);
                if (Boolean.getBoolean("nestworldvideo.guisession")) {   // pretend the local player owns an active protected session
                    try {
                        boolean foreign = Boolean.getBoolean("nestworldvideo.guilocked");   // somebody else owns it and is online
                        java.util.UUID ownerId = foreign ? java.util.UUID.nameUUIDFromBytes("friend".getBytes()) : mc.player.getUUID();
                        if (foreign) {
                            mc.player.setPermissionLevel(0);   // an ordinary player: operators are exempt from the protection
                            var map = net.minecraft.client.multiplayer.ClientPacketListener.class.getDeclaredField("playerInfoMap"); map.setAccessible(true);
                            @SuppressWarnings("unchecked") var infos = (java.util.Map<java.util.UUID, net.minecraft.client.multiplayer.PlayerInfo>) map.get(mc.getConnection());
                            infos.put(ownerId, new net.minecraft.client.multiplayer.PlayerInfo(new com.mojang.authlib.GameProfile(ownerId, "Друг"), false));
                        }
                        var owner = VideoScreenBlockEntity.class.getDeclaredField("sessionOwner"); owner.setAccessible(true); owner.set(be, ownerId);
                        var name = VideoScreenBlockEntity.class.getDeclaredField("sessionOwnerName"); name.setAccessible(true); name.set(be, foreign ? "Друг" : "Dev");
                        var stopped = VideoScreenBlockEntity.class.getDeclaredField("stopped"); stopped.setAccessible(true); stopped.set(be, false);
                    } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                }
                if (Boolean.getBoolean("nestworldvideo.guiaccess")) {   // the access tab: the local player owns the screen, two players on its list
                    try {
                        boolean foreign = Boolean.getBoolean("nestworldvideo.guilocked");   // somebody else owns it: "only the owner"
                        if (foreign) { mc.player.setPermissionLevel(0); ClientData.setControlAllowed(false); }   // the integrated server's host is an operator
                        java.util.UUID ownerId = foreign ? java.util.UUID.nameUUIDFromBytes("friend".getBytes()) : mc.player.getUUID();
                        set(be, "screenOwner", ownerId); set(be, "screenOwnerName", foreign ? "Друг" : "Dev");
                        set(be, "access", foreign ? com.nestworld.video.session.ScreenAccess.OWNER : com.nestworld.video.session.ScreenAccess.LIST);
                        var trusted = VideoScreenBlockEntity.class.getDeclaredField("trusted"); trusted.setAccessible(true);
                        @SuppressWarnings("unchecked") var list = (java.util.Map<java.util.UUID, String>) trusted.get(be);
                        list.put(java.util.UUID.nameUUIDFromBytes("a".getBytes()), "Oksana_UA"); list.put(java.util.UUID.nameUUIDFromBytes("b".getBytes()), "Taras2009");
                    } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                }
                mc.setScreen(new VideoScreenScreen(new VideoScreenMenu(0, mc.player.getInventory(), be), mc.player.getInventory(), Component.literal("Керування екраном")));
            }
            if (VIEW) {   // show the Frieren voices (team logos), then the person at the window drives the menu
                if (ticks == 60) click("Головна");
                if (ticks == 90) capture = 1;
                if (ticks == 95) mc.screen.keyPressed(264, 0, 0);    // keyboard: Down into the grid, Right, Down
                if (ticks == 97) mc.screen.keyPressed(262, 0, 0);
                if (ticks == 99) mc.screen.keyPressed(264, 0, 0);
                if (ticks == 115) capture = 4;
                if (ticks == 118) { mc.screen.setFocused(null); mc.screen.mouseScrolled(mc.getWindow().getGuiScaledWidth() / 2.0, mc.getWindow().getGuiScaledHeight() / 2.0, 10); }   // back to the top
                if (ticks == 122) mc.screen.mouseScrolled(mc.getWindow().getGuiScaledWidth() / 2.0, mc.getWindow().getGuiScaledHeight() / 2.0, -1.5);
                if (ticks == 128) capture = 5;   // the page scrolled a little: "continue" moves up with the grid
                if (ticks == 130) click("Бібліотека");
                if (ticks == 150) capture = 2;
                if (ticks == 160) click("Проводжальниця Фрірен");
                if (ticks == 230) capture = 3;
                return;
            }
            if (PLAY) {
                if (ticks == 45) mc.getSingleplayerServer().execute(() -> ((VideoScreenBlockEntity) mc.getSingleplayerServer().overworld().getBlockEntity(ORIGIN)).play());
                var display = com.nestworld.video.client.ClientVideoManager.getInstance().getDisplay(ORIGIN);
                if (Boolean.getBoolean("nestworldvideo.guileak")) {
                    // Restart the stream many times and watch threads, direct memory and heap for growth.
                    if (leakStart == 0 && display != null && display.getPlaybackTime() > 3000) leakStart = ticks;
                    if (leakStart > 0 && (ticks - leakStart) % 60 == 0) {
                        int cycle = (ticks - leakStart) / 60;
                        if (cycle % 5 == 0) System.gc();
                        long threads = Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().startsWith("nestworld")).count();
                        long direct = java.lang.management.ManagementFactory.getPlatformMXBeans(java.lang.management.BufferPoolMXBean.class).stream()
                                .filter(b -> b.getName().equals("direct")).mapToLong(java.lang.management.BufferPoolMXBean::getMemoryUsed).sum();
                        var rt = Runtime.getRuntime();
                        System.out.println("LEAK-TEST cycle=" + cycle + " nestworldThreads=" + threads + " directMB=" + direct / 1048576 + " heapMB=" + (rt.totalMemory() - rt.freeMemory()) / 1048576
                                + " displays=" + (com.nestworld.video.client.ClientVideoManager.getInstance().getDisplay(ORIGIN) == null ? 0 : 1));
                        if (cycle >= 40) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                        else com.nestworld.video.client.ClientVideoManager.getInstance().restartAll();
                    }
                    return;
                }
                if (RELAY) {
                    if (display != null && ticks % 100 == 0) System.out.println("RELAY-TEST t=" + ticks + " source=" + display.getSourceUrl() + " media=" + display.getPlaybackTime() + " playing=" + display.isPlaying());
                    if (display != null && display.getSourceUrl().contains(":25580/r/") && relayAt == 0) { relayAt = ticks; System.out.println("RELAY-TEST now on the relay at media " + display.getPlaybackTime()); }
                    if (relayAt > 0 && ticks == relayAt + 300) {
                        System.out.println("RELAY-TEST after 15 s on the relay: media=" + display.getPlaybackTime() + " source=" + display.getSourceUrl());
                        System.out.println(display.getPlaybackTime() > 12000 ? "NESTWORLD GUI TEST PASS" : "NESTWORLD GUI TEST FAIL");
                        mc.stop();
                    }
                    if (ticks > 1800 && relayAt == 0) { System.out.println("RELAY-TEST never switched to the relay"); System.out.println("NESTWORLD GUI TEST FAIL"); mc.stop(); }
                    return;
                }
                if (Boolean.getBoolean("nestworldvideo.guistop")) {
                    // The test menu is not opened through the server, so control packets would be refused: drive the block entity directly.
                    if (ticks == 120) mc.getSingleplayerServer().execute(() -> {
                        var server = (VideoScreenBlockEntity) mc.getSingleplayerServer().overworld().getBlockEntity(ORIGIN);
                        server.stopKeepingPosition(8000);
                        System.out.println("STOP-TEST after stop: stopped=" + server.isStopped() + " playing=" + server.isPlaying() + " pos=" + server.getPlaybackPositionMs());
                        server.play();
                        System.out.println("STOP-TEST after play: stopped=" + server.isStopped() + " playing=" + server.isPlaying() + " pos=" + server.getPlaybackPositionMs());
                        boolean ok = server.isPlaying() && Math.abs(server.getPlaybackPositionMs() - 8000) < 500;
                        System.out.println(ok ? "NESTWORLD GUI TEST PASS" : "NESTWORLD GUI TEST FAIL");
                        mc.stop();
                    });
                    return;
                }
                if (Boolean.getBoolean("nestworldvideo.guiend")) {
                    var be = (VideoScreenBlockEntity) mc.level.getBlockEntity(ORIGIN);
                    if (be == null || ticks < 60) return;
                    if (ticks % 200 == 0) System.out.println("END-TEST t=" + ticks + " url=" + be.getCurrentVideoUrl().substring(Math.max(0, be.getCurrentVideoUrl().length() - 14)) + " playing=" + be.isPlaying() + " stopped=" + be.isStopped()
                            + " display=" + (display == null ? "none" : display.getPlaybackTime() + "/" + display.getDuration()));
                    if (!be.getCurrentVideoUrl().equals(PLAY_URL)) { System.out.println("END HANDLED: moved to " + be.getCurrentVideoUrl() + " after " + ticks + " ticks"); System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                    else if (be.isStopped() && ticks > 100) { System.out.println("END HANDLED: stopped after " + ticks + " ticks"); System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                    return;
                }
                if (Boolean.getBoolean("nestworldvideo.guirestart")) {
                    var mgr = com.nestworld.video.client.ClientVideoManager.getInstance();
                    if (restartAt == 0 && display != null && display.getPlaybackTime() > 12000) restartAt = ticks;
                    if (restartAt > 0) {
                        int dt = ticks - restartAt;
                        if (dt < 50 && dt % 10 == 0) { System.out.println("RESTART #" + (dt / 10) + " at media " + (display == null ? -1 : display.getPlaybackTime())); mgr.restartAll(); }
                        if (dt % 20 == 0 && dt < 400) System.out.println("T+" + dt + " display=" + (display == null ? "none" : display.getPlaybackTime() + " playing=" + display.isPlaying() + " buf=" + display.isBuffering())
                                + " screen=" + ((VideoScreenBlockEntity) mc.level.getBlockEntity(ORIGIN)).getPlaybackPositionMs());
                        if (dt == 400) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                    }
                    return;
                }
                if (shots == 0 && display != null && display.getPlaybackTime() > 6000) { shots = 1; capture = 1; waitUntil = ticks + 10; }   // playing
                if (shots == 1 && ticks == waitUntil) { click("Пауза"); waitUntil = ticks + 40; shots = 2; }
                if (shots == 2 && ticks == waitUntil) { capture = 2; waitUntil = ticks + 20; shots = 3; }                                   // paused
                if (shots == 3 && ticks == waitUntil) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                return;
            }
            if (Boolean.getBoolean("nestworldvideo.guivanilla")) {
                if (ticks == 45) mc.setScreen(new net.minecraft.client.gui.screens.PauseScreen(true));
                if (ticks == 50) mc.setScreen(new net.minecraft.client.gui.screens.VideoSettingsScreen(mc.screen, mc.options));
                if (ticks == 80) capture = 1;
                if (ticks == 85) {
                    var open = mc.screen.children().stream().filter(e -> e instanceof Button b && b.getMessage().getString().contains("Nestworld")).findFirst().orElseThrow(() -> new AssertionError("no Nestworld button"));
                    ((Button) open).onPress();
                }
                if (ticks == 110) capture = 2;
                if (ticks == 115) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                return;
            }
            if (Boolean.getBoolean("nestworldvideo.guisodium")) {
                if (ticks == 50) {
                    try {
                        var cls = Class.forName("me.jellysquid.mods.sodium.client.gui.SodiumOptionsGUI");
                        mc.setScreen((net.minecraft.client.gui.screens.Screen) cls.getConstructor(net.minecraft.client.gui.screens.Screen.class).newInstance((Object) null));
                    } catch (Throwable t) { failure = t; }
                }
                if (ticks == 90) capture = 1;
                if (ticks == 100) {   // switch to our page by clicking its tab
                    var s = mc.screen;
                    try {
                        var field = s.getClass().getDeclaredField("pages");
                        field.setAccessible(true);
                        for (Object page : (java.util.List<?>) field.get(s)) {
                            var op = (me.jellysquid.mods.sodium.client.gui.options.OptionPage) page;
                            System.out.println("PAGE: " + op.getName().getString());
                            
                        }
                    } catch (Throwable t) { System.out.println("no pages field: " + t); }
                }
                if (ticks == 105) { mc.screen.mouseMoved(111, 166); mc.screen.mouseClicked(111, 166, 0); mc.screen.mouseReleased(111, 166, 0); }
                if (ticks == 125) capture = 2;
                if (ticks == 140) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                return;
            }
            if (Boolean.getBoolean("nestworldvideo.guisettings")) {
                if (ticks == 50) mc.setScreen(new com.nestworld.video.client.gui.NestworldSettingsScreen(null));
                if (ticks == 70) capture = 1;
                if (ticks == 75) mc.screen.mouseScrolled(100, 100, -5);
                if (ticks == 95) capture = 2;
                if (ticks == 100) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                return;
            }
            if (Boolean.getBoolean("nestworldvideo.guiaccess")) {
                if (ticks == 70) click("Доступ");
                if (ticks == 90) capture = 1;                   // access tab
                if (ticks == 100) click("Екран");
                if (ticks == 120) capture = 2;                  // build tab without the session buttons
                if (ticks == 130) click("Головна");
                if (ticks == 150) capture = 3;                  // browser: controls greyed out when locked
                if (ticks == 160) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                return;
            }
            if (HISTORY) {
                if (ticks == 70) capture = 1;                   // episode list with marks
                if (ticks == 90) click("Бібліотека");
                if (ticks == 110) capture = 2;                  // library with the resume shelf
                if (ticks == 120) click("Сорт.: Останні");
                if (ticks == 125) click("Сорт.: А–Я");
                if (ticks == 140) capture = 3;                  // A-Z
                if (ticks == 150) click("Сорт.: Не дивився");
                if (ticks == 170) capture = 4;                  // unwatched only
                if (ticks == 180) click("Сорт.: Останні");
                if (ticks == 185) click("☆");
                if (ticks == 205) capture = 5;                  // favourites only
                if (ticks == 215) click("★");
                if (ticks == 225) click("Старша школа DxD");     // opens the resume card (first) -> episodes
                if (ticks == 260) capture = 6;
                if (ticks == 270) { System.out.println("NESTWORLD GUI TEST PASS"); mc.stop(); }
                return;
            }
            if (ticks == 70) capture = 1;                       // episode list
            if (ticks == 90) click("Головна");
            if (ticks == 110) capture = 2;                      // search tab
            if (ticks == 120) {                                 // click "↩ До списку серій" on the now-playing card
                var scr = mc.screen;
                int left = field(scr, "leftPos"), top = field(scr, "topPos"), w = field(scr, "imageWidth"), h = field(scr, "imageHeight");
                double x = left + w - 8 - 8 - 15, y = top + h - 8 - 64 + 22;   // the right-hand link on the player bar
                if (!scr.mouseClicked(x, y, 0)) throw new AssertionError("link click not handled");
            }
            if (ticks == 140) {
                boolean back = mc.screen.children().stream().anyMatch(e -> e instanceof Button b && b.getMessage().getString().contains("Серія 1"));
                if (!back) throw new AssertionError("did not return to the episode list");
                capture = 3;                                    // back on the episode list
            }
            if (ticks == 160) click("Екран");
            if (ticks == 180) capture = 4;                      // build tab
            if (ticks == 200) click("Бібліотека");
            if (ticks == 220) capture = 5;                      // library as cards
            if (ticks == 230) click("Старша школа DxD");        // open the release: voices as cards
            if (ticks == 250) capture = 6;
            if (ticks == 270) { System.out.println("NESTWORLD GUI TEST PASS"); if (!VIEW) mc.stop(); }
        } catch (Throwable t) { failure = t; }
    }

    static int soundStep, soundTick;
    /** The AlAudio of a playing FFmpeg display (through AutoDisplay), or null. */
    private static Object audioOrNull(Object display) throws ReflectiveOperationException {
        if (display.getClass().getSimpleName().equals("AutoDisplay")) display = read(display, "delegate");
        return display == null || !display.getClass().getSimpleName().equals("FfmpegDisplay") ? null : read(display, "audio");
    }
    private static Object read(Object target, String name) throws ReflectiveOperationException {
        var field = target.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(target);
    }
    private static Object call(Object target, String name) throws ReflectiveOperationException {
        var method = target.getClass().getDeclaredMethod(name); method.setAccessible(true); return method.invoke(target);
    }

    private static void set(Object target, String name, Object value) throws ReflectiveOperationException {
        var field = target.getClass().getDeclaredField(name); field.setAccessible(true); field.set(target, value);
    }

    @SubscribeEvent public static void render(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END || capture == 0) return;
        try (var img = Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget())) {
            Files.createDirectories(Path.of("screenshots")); img.writeToFile(Path.of("screenshots", shotPrefix + "-" + capture + ".png"));
        } catch (Exception ex) { failure = ex; }
        capture = 0;
    }
}
