package com.glisco.deathlog.client.gui;

import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

public class DeathLogToast extends SystemToast {

    // 26.1 drives toast visibility off the id's display time instead of a
    // draw-time check, so the old ten second lifetime lives here now
    private static final SystemToastId DEATHLOG_ERROR = new SystemToastId(10000L);

    public DeathLogToast(Component title, @Nullable Component description) {
        super(DEATHLOG_ERROR, title, description);
    }
}
