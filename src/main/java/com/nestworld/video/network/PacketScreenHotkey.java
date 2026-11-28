package com.nestworld.video.network;

import com.nestworld.video.CinemaMod;
import com.nestworld.video.NextEpisode;
import com.nestworld.video.block.VideoScreenBlockEntity;
import com.nestworld.video.session.SessionGuard;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraftforge.network.NetworkEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * A playback key pressed in the world (Controls → Nestworld Video), without opening the screen's menu: play/pause,
 * seeking, skipping the intro, the next episode. The same access and session rules as the menu; a key repeats slowly.
 */
public class PacketScreenHotkey {
    public static final int TOGGLE = 0, BACK = 1, FORWARD = 2, INTRO = 3, NEXT = 4;
    private static final long SEEK_MS = 10_000, INTRO_MS = 85_000, MIN_GAP_MS = 150;
    private static final Map<UUID, Long> LAST = new ConcurrentHashMap<>();
    private final BlockPos pos;
    private final int action;

    public PacketScreenHotkey(BlockPos pos, int action) { this.pos = pos.immutable(); this.action = action; }

    public static void encode(PacketScreenHotkey packet, FriendlyByteBuf buf) { buf.writeBlockPos(packet.pos); buf.writeByte(packet.action); }

    public static PacketScreenHotkey decode(FriendlyByteBuf buf) { return new PacketScreenHotkey(buf.readBlockPos(), buf.readByte()); }

    public static void handle(PacketScreenHotkey packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            var player = context.getSender();
            if (player == null || player.isSpectator() || !player.level().hasChunkAt(packet.pos)) return;
            long now = System.currentTimeMillis();
            Long last = LAST.put(player.getUUID(), now);
            if (last != null && now - last < MIN_GAP_MS) return;
            if (player.distanceToSqr(packet.pos.getX() + .5, packet.pos.getY() + .5, packet.pos.getZ() + .5) > 64 * 64) return;
            if (!(player.level().getBlockEntity(packet.pos) instanceof VideoScreenBlockEntity raw) || !player.level().mayInteract(player, packet.pos)) return;
            var screen = raw.controller();
            if (screen == null || screen.getCurrentVideoUrl().isBlank()) return;
            if (!SessionGuard.canControl(player, screen)) { SessionGuard.deny(player, screen); return; }
            switch (packet.action) {
                case TOGGLE -> {
                    if (screen.isPlaying()) { screen.pause(); return; }
                    if (com.nestworld.video.content.AdultAccess.isAdultUrl(screen.getCurrentVideoUrl()) && !com.nestworld.video.content.AdultAccess.canView(player)) {
                        player.displayClientMessage(Component.literal("Це відео 18+: у вас немає права його запускати."), true);
                        return;
                    }
                    screen.play();
                    SessionGuard.claim(player, screen);
                }
                case BACK -> screen.seekBy(-SEEK_MS, null);
                case FORWARD -> screen.seekBy(SEEK_MS, null);
                case INTRO -> screen.seekBy(INTRO_MS, null);
                case NEXT -> {
                    if (CinemaMod.videoConfig == null) return;
                    var next = NextEpisode.find(CinemaMod.videoConfig.getCategories(), screen.getCurrentVideoUrl());
                    if (next == null) { player.displayClientMessage(Component.literal("Наступної серії немає."), true); return; }
                    screen.setVideo(next);
                    screen.play();
                    SessionGuard.claim(player, screen);
                }
                default -> { }
            }
        });
        context.setPacketHandled(true);
    }
}
