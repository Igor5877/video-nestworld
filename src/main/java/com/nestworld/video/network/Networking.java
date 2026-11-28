package com.nestworld.video.network;

import com.nestworld.video.CinemaMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

public class Networking {

    private static final String PROTOCOL_VERSION = "14";
    public static final SimpleChannel INSTANCE = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(CinemaMod.MOD_ID, "main"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals
    );

    public static void registerMessages() {
        INSTANCE.registerMessage(3, PacketBrowseRequest.class, PacketBrowseRequest::encode, PacketBrowseRequest::decode,
                PacketBrowseRequest::handle, java.util.Optional.of(net.minecraftforge.network.NetworkDirection.PLAY_TO_SERVER));
        INSTANCE.registerMessage(4, PacketBrowseResult.class, PacketBrowseResult::encode, PacketBrowseResult::decode,
                PacketBrowseResult::handle, java.util.Optional.of(net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT));
        INSTANCE.registerMessage(0,
                PacketSyncVideos.class,
                PacketSyncVideos::encode,
                PacketSyncVideos::decode,
                PacketSyncVideos::handle
        );
        
        INSTANCE.registerMessage(1,
                PacketControlVideo.class,
                PacketControlVideo::encode,
                PacketControlVideo::decode,
                PacketControlVideo::handle
        );
        
        INSTANCE.registerMessage(2,
                PacketUpdateVideoScreen.class,
                PacketUpdateVideoScreen::encode,
                PacketUpdateVideoScreen::decode,
                PacketUpdateVideoScreen::handle
        );
        INSTANCE.registerMessage(5,
                PacketScreenWatch.class,
                PacketScreenWatch::encode,
                PacketScreenWatch::decode,
                PacketScreenWatch::handle,
                java.util.Optional.of(net.minecraftforge.network.NetworkDirection.PLAY_TO_SERVER)
        );
        INSTANCE.registerMessage(7,
                PacketVideoEnded.class,
                PacketVideoEnded::encode,
                PacketVideoEnded::decode,
                PacketVideoEnded::handle,
                java.util.Optional.of(net.minecraftforge.network.NetworkDirection.PLAY_TO_SERVER)
        );
        INSTANCE.registerMessage(11, PacketSourceUnavailable.class,
                PacketSourceUnavailable::encode, PacketSourceUnavailable::decode,
                PacketSourceUnavailable::handle,
                java.util.Optional.of(net.minecraftforge.network.NetworkDirection.PLAY_TO_SERVER));
        INSTANCE.registerMessage(13, PacketFrameRequest.class,
                PacketFrameRequest::encode, PacketFrameRequest::decode, PacketFrameRequest::handle,
                java.util.Optional.of(net.minecraftforge.network.NetworkDirection.PLAY_TO_SERVER));
        INSTANCE.registerMessage(14, PacketEpisodeFrame.class,
                PacketEpisodeFrame::encode, PacketEpisodeFrame::decode, PacketEpisodeFrame::handle,
                java.util.Optional.of(net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT));
        INSTANCE.registerMessage(12, PacketScreenHotkey.class,
                PacketScreenHotkey::encode, PacketScreenHotkey::decode,
                PacketScreenHotkey::handle,
                java.util.Optional.of(net.minecraftforge.network.NetworkDirection.PLAY_TO_SERVER));
        INSTANCE.registerMessage(8,
                PacketCancelNext.class,
                PacketCancelNext::encode,
                PacketCancelNext::decode,
                PacketCancelNext::handle,
                java.util.Optional.of(net.minecraftforge.network.NetworkDirection.PLAY_TO_SERVER)
        );
        INSTANCE.registerMessage(9,
                PacketAdultAccess.class,
                PacketAdultAccess::encode,
                PacketAdultAccess::decode,
                PacketAdultAccess::handle,
                java.util.Optional.of(net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT)
        );
        INSTANCE.registerMessage(10,
                PacketScreenClock.class,
                PacketScreenClock::encode,
                PacketScreenClock::decode,
                PacketScreenClock::handle,
                java.util.Optional.of(net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT)
        );
        INSTANCE.registerMessage(6,
                PacketScreenViewers.class,
                PacketScreenViewers::encode,
                PacketScreenViewers::decode,
                PacketScreenViewers::handle,
                java.util.Optional.of(net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT)
        );
    }
}
