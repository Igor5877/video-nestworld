package com.nestworld.video.network;

import com.nestworld.video.block.VideoScreenBlockEntity;
import com.nestworld.video.integration.EpisodeSourceRefresh;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** A nearby viewer got HTTP 403/410 for the screen's exact current source. */
public record PacketSourceUnavailable(BlockPos pos, String url) {
    public void encode(FriendlyByteBuf buf) { buf.writeBlockPos(pos); buf.writeUtf(url, 4096); }
    public static PacketSourceUnavailable decode(FriendlyByteBuf buf) {
        return new PacketSourceUnavailable(buf.readBlockPos(), buf.readUtf(4096));
    }
    public static void handle(PacketSourceUnavailable packet, Supplier<NetworkEvent.Context> supplier) {
        var context = supplier.get();
        context.enqueueWork(() -> {
            var player = context.getSender();
            if (player == null || player.isSpectator() || !(player.level() instanceof ServerLevel level)
                    || !level.hasChunkAt(packet.pos)
                    || player.distanceToSqr(packet.pos.getX() + .5, packet.pos.getY() + .5, packet.pos.getZ() + .5)
                       > 512.0 * 512.0) return;
            if (level.getBlockEntity(packet.pos) instanceof VideoScreenBlockEntity screen
                    && screen.isMaster() && screen.isPlaying() && packet.url.equals(screen.getCurrentVideoUrl()))
                EpisodeSourceRefresh.request(level, packet.pos, packet.url);
        });
        context.setPacketHandled(true);
    }
}
