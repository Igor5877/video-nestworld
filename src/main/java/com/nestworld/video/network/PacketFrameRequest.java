package com.nestworld.video.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** A player opened a release's episode list: which episodes still have no picture (by release and number only). */
public class PacketFrameRequest {
    private final String slug;
    private final List<String> numbers;

    public PacketFrameRequest(String slug, List<String> numbers) { this.slug = slug; this.numbers = numbers; }

    public static void encode(PacketFrameRequest packet, FriendlyByteBuf buf) {
        buf.writeUtf(packet.slug, 300);
        int count = Math.min(100, packet.numbers.size());
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) buf.writeUtf(packet.numbers.get(i), 8);
    }

    public static PacketFrameRequest decode(FriendlyByteBuf buf) {
        String slug = buf.readUtf(300);
        int count = Math.min(100, buf.readVarInt());
        var numbers = new ArrayList<String>(count);
        for (int i = 0; i < count; i++) numbers.add(buf.readUtf(8));
        return new PacketFrameRequest(slug, numbers);
    }

    public static void handle(PacketFrameRequest packet, Supplier<NetworkEvent.Context> supplier) {
        var context = supplier.get();
        context.enqueueWork(() -> {
            var player = context.getSender();
            if (player != null) com.nestworld.video.frames.EpisodeFrames.request(player, packet.slug, packet.numbers);
        });
        context.setPacketHandled(true);
    }
}
