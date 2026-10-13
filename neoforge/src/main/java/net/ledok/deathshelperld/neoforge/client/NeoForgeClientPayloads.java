package net.ledok.deathshelperld.neoforge.client;

import net.ledok.deathshelperld.client.DeathsHelperLdClient;
import net.ledok.deathshelperld.network.DeathLogPackets;

/** Client-bound payload handlers; only ever loaded on the physical client (see {@code DeathsHelperLdNeoForge}). */
public final class NeoForgeClientPayloads {
    private NeoForgeClientPayloads() {}

    public static void openScreen(DeathLogPackets.OpenScreen p) { DeathsHelperLdClient.handleOpenScreen(p); }
    public static void deathInfo(DeathLogPackets.DeathInfoData p) { DeathsHelperLdClient.handleDeathInfoData(p); }
}
