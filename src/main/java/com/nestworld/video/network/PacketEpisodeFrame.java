package com.nestworld.video.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** The server's picture of one episode: a small JPEG taken from the episode itself. */
public class PacketEpisodeFrame {
    private final String slug, number;
    private final byte[] jpeg;

    public PacketEpisodeFrame(String slug, String number, byte[] jpeg) { this.slug = slug; this.number = number; this.jpeg = jpeg; }

    public static void encode(PacketEpisodeFrame packet, FriendlyByteBuf buf) {
        buf.writeUtf(packet.slug, 300); buf.writeUtf(packet.number, 8); buf.writeByteArray(packet.jpeg);
    }

    public static PacketEpisodeFrame decode(FriendlyByteBuf buf) {
        return new PacketEpisodeFrame(buf.readUtf(300), buf.readUtf(8), buf.readByteArray(com.nestworld.video.frames.EpisodeFrames.MAX_BYTES));
    }

    public static void handle(PacketEpisodeFrame packet, Supplier<NetworkEvent.Context> supplier) {
        var context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                com.nestworld.video.client.gui.EpisodeFrameStore.accept(packet.slug, packet.number, packet.jpeg)));
        context.setPacketHandled(true);
    }
}
