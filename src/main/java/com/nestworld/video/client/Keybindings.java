package com.nestworld.video.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.client.settings.KeyConflictContext;

public class Keybindings {
    public static final KeyMapping OPEN_MENU_KEY = new KeyMapping(
            "key.nestworldvideo.open_menu", // Унікальний ключ для перекладу
            KeyConflictContext.IN_GAME, // Кнопка буде працювати тільки в грі
            InputConstants.getKey(InputConstants.KEY_V, -1), // За замовчуванням - клавіша 'V'
            "key.category.nestworldvideo" // Назва категорії в налаштуваннях управління
    );

    public static final KeyMapping CANCEL_NEXT_KEY = new KeyMapping(
            "key.nestworldvideo.cancel_next",
            KeyConflictContext.IN_GAME,
            InputConstants.getKey(InputConstants.KEY_N, -1),
            "key.category.nestworldvideo"
    );

    // Playback keys that work without opening the menu; unbound until the player picks keys in Controls.
    public static final KeyMapping PLAY_PAUSE_KEY = playbackKey("play_pause");
    public static final KeyMapping SEEK_BACK_KEY = playbackKey("seek_back");
    public static final KeyMapping SEEK_FORWARD_KEY = playbackKey("seek_forward");
    public static final KeyMapping SKIP_INTRO_KEY = playbackKey("skip_intro");
    public static final KeyMapping NEXT_EPISODE_KEY = playbackKey("next_episode");
    public static final KeyMapping VOLUME_DOWN_KEY = playbackKey("volume_down");
    public static final KeyMapping VOLUME_UP_KEY = playbackKey("volume_up");

    private static KeyMapping playbackKey(String name) {
        return new KeyMapping("key.nestworldvideo." + name, KeyConflictContext.IN_GAME, InputConstants.UNKNOWN, "key.category.nestworldvideo");
    }
}
