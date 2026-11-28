package com.nestworld.video.client;

import com.mojang.logging.LogUtils;
import com.nestworld.video.CinemaMod;
import com.nestworld.video.client.gui.VideoSelectionScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

@Mod.EventBusSubscriber(modid = CinemaMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public class ClientEvents {

    private static final Logger LOGGER = LogUtils.getLogger();

    @SubscribeEvent
    public static void onKeyRegister(RegisterKeyMappingsEvent event) {
        event.register(Keybindings.OPEN_MENU_KEY);
        event.register(Keybindings.CANCEL_NEXT_KEY);
        for (var key : new net.minecraft.client.KeyMapping[]{Keybindings.PLAY_PAUSE_KEY, Keybindings.SEEK_BACK_KEY, Keybindings.SEEK_FORWARD_KEY,
                Keybindings.SKIP_INTRO_KEY, Keybindings.NEXT_EPISODE_KEY, Keybindings.VOLUME_DOWN_KEY, Keybindings.VOLUME_UP_KEY}) event.register(key);
        LOGGER.info("Registered keybindings for Nestworld Video");
    }

    @Mod.EventBusSubscriber(modid = CinemaMod.MOD_ID, value = Dist.CLIENT)
    public static class ForgeEvents {
        /** The screen a playback key acts on: the one under the crosshair, else the nearest one with a video within 64 blocks. */
        private static net.minecraft.core.BlockPos targetScreen() {
            var mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) return null;
            if (mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit
                    && mc.level.getBlockEntity(hit.getBlockPos()) instanceof com.nestworld.video.block.VideoScreenBlockEntity tile && tile.controller() != null)
                return tile.controller().getBlockPos();
            net.minecraft.core.BlockPos best = null;
            double bestDistance = 64 * 64;
            for (var pos : ClientVideoManager.getInstance().screenPositions()) {
                double d = mc.player.distanceToSqr(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5);
                if (d < bestDistance) { bestDistance = d; best = pos; }
            }
            return best;
        }
        private static void hotkey(net.minecraft.client.KeyMapping key, int action, String feedback) {
            boolean pressed = false;
            while (key.consumeClick()) pressed = true;
            if (!pressed) return;
            var mc = Minecraft.getInstance();
            var pos = targetScreen();
            if (pos == null) { if (mc.player != null) mc.player.displayClientMessage(Component.literal("Поруч немає екрана з відео."), true); return; }
            com.nestworld.video.network.Networking.INSTANCE.sendToServer(new com.nestworld.video.network.PacketScreenHotkey(pos, action));
            if (action == com.nestworld.video.network.PacketScreenHotkey.TOGGLE && mc.level != null
                    && mc.level.getBlockEntity(pos) instanceof com.nestworld.video.block.VideoScreenBlockEntity screen)
                feedback = screen.isPlaying() ? "❚❚ Пауза" : "▶ Відтворення";
            // With several screens around, say which one the key went to.
            if (feedback != null && mc.player != null) {
                String title = mc.level != null && mc.level.getBlockEntity(pos) instanceof com.nestworld.video.block.VideoScreenBlockEntity screen
                        ? screen.getCurrentVideoTitle() : "";
                mc.player.displayClientMessage(Component.literal(feedback + (title == null || title.isBlank() ? "" : " · " + title)), true);
            }
        }
        /** Volume is per viewer: it only changes what this player hears. */
        private static void volume(net.minecraft.client.KeyMapping key, int delta) {
            boolean pressed = false;
            while (key.consumeClick()) pressed = true;
            if (!pressed) return;
            var mc = Minecraft.getInstance();
            var pos = targetScreen();
            var display = pos == null ? null : ClientVideoManager.getInstance().getDisplay(pos);
            if (display == null) return;
            int volume = Math.max(0, Math.min(200, display.getVolume() + delta));
            display.setVolume(volume);
            if (mc.player != null) mc.player.displayClientMessage(Component.literal("Гучність: " + volume + "%"), true);
        }

        /** Under a shader pack, new video frames are enlarged before the world (and the pack) draws anything. */
        @SubscribeEvent
        public static void onRenderTick(net.minecraftforge.event.TickEvent.RenderTickEvent event) {
            if (event.phase != net.minecraftforge.event.TickEvent.Phase.START || Minecraft.getInstance().level == null) return;
            try { ShaderUpscaler.prepare(ClientVideoManager.getInstance().displays()); }
            catch (RuntimeException e) { LOGGER.warn("Nestworld Video: the picture could not be enlarged for the shader pack: {}", e.toString()); }
        }

        /** The screens' light data for the shader pack is written once per frame, before the world is drawn. */
        @SubscribeEvent
        public static void onRenderLevel(net.minecraftforge.client.event.RenderLevelStageEvent event) {
            if (event.getStage() != net.minecraftforge.client.event.RenderLevelStageEvent.Stage.AFTER_SKY) return;
            try { ClientVideoManager.getInstance().getGlow().upload(event.getCamera().getPosition()); }
            catch (RuntimeException e) { LOGGER.warn("Nestworld Video: screen light data could not be written: {}", e.toString()); }
        }

        @SubscribeEvent
        public static void onKeyInput(InputEvent.Key event) {
            while (Keybindings.CANCEL_NEXT_KEY.consumeClick()) NextUpToast.cancel();
            if (Minecraft.getInstance().screen == null) {
                hotkey(Keybindings.PLAY_PAUSE_KEY, com.nestworld.video.network.PacketScreenHotkey.TOGGLE, null);
                hotkey(Keybindings.SEEK_BACK_KEY, com.nestworld.video.network.PacketScreenHotkey.BACK, "−10 с");
                hotkey(Keybindings.SEEK_FORWARD_KEY, com.nestworld.video.network.PacketScreenHotkey.FORWARD, "+10 с");
                hotkey(Keybindings.SKIP_INTRO_KEY, com.nestworld.video.network.PacketScreenHotkey.INTRO, "Заставку пропущено");
                hotkey(Keybindings.NEXT_EPISODE_KEY, com.nestworld.video.network.PacketScreenHotkey.NEXT, "Наступна серія");
                volume(Keybindings.VOLUME_DOWN_KEY, -10);
                volume(Keybindings.VOLUME_UP_KEY, 10);
            }
            if (Keybindings.OPEN_MENU_KEY.consumeClick()) {
                if (Minecraft.getInstance().screen == null) {
                    var mc = Minecraft.getInstance();
                    if (mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit
                            && mc.level != null && mc.level.getBlockEntity(hit.getBlockPos()) instanceof com.nestworld.video.block.VideoScreenBlockEntity) {
                        com.nestworld.video.network.Networking.INSTANCE.sendToServer(
                            new com.nestworld.video.network.PacketControlVideo(hit.getBlockPos(), "open"));
                    } else if (mc.player != null) {
                        mc.player.displayClientMessage(Component.translatable("gui.nestworldvideo.aim"), true);
                    }
                }
            }
        }
    }
}