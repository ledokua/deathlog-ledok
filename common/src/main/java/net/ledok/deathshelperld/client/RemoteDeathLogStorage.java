package net.ledok.deathshelperld.client;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.network.DeathLogPackets;
import net.ledok.deathshelperld.platform.Network;
import net.ledok.deathshelperld.storage.DeathLogStorage;
import net.minecraft.client.Minecraft;
import net.minecraft.core.RegistryAccess;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A player's server-side log as an operator sees it through {@code /deaths view}. Entries arrive as summaries
 * (no inventory); {@link #fetchCompleteInfo} asks for the rest. Only the newest entries may have been sent:
 * list index {@code i} is server index {@code firstIndex() + i}.
 */
public class RemoteDeathLogStorage implements DeathLogStorage {

    private final RegistryAccess registries;
    private final List<DeathInfo> deathInfoList;
    private final UUID profileId;
    private final String playerName;
    private final int firstIndex;

    public RemoteDeathLogStorage(DeathLogPackets.OpenScreen payload) {
        this.registries = Minecraft.getInstance().getConnection().registryAccess();
        this.profileId = payload.profile();
        this.playerName = payload.playerName();
        this.firstIndex = payload.firstIndex();
        this.deathInfoList = new ArrayList<>();
        for (var summary : payload.summaries()) deathInfoList.add(DeathInfo.decode(summary, registries, true));
    }

    public UUID profileId() {
        return profileId;
    }

    public String playerName() {
        return playerName;
    }

    /** Server index of the first entry held here; older entries were not sent. */
    public int firstIndex() {
        return firstIndex;
    }

    /** All of the player's deaths on the server, including the ones not sent. */
    public int totalCount() {
        return firstIndex + deathInfoList.size();
    }

    @Override
    public RegistryAccess registries() {
        return registries;
    }

    @Override
    public List<DeathInfo> getDeathInfoList() {
        return deathInfoList;
    }

    @Override
    public void delete(DeathInfo info) {
        int index = deathInfoList.indexOf(info);
        if (index < 0) return;
        Network.INSTANCE.sendToServer(new DeathLogPackets.DeletionRequest(profileId, firstIndex + index, info.fingerprint()));
        deathInfoList.remove(index);
    }

    @Override
    public void restore(int index, boolean add) {
        if (index < 0 || index >= deathInfoList.size()) return;
        int fingerprint = deathInfoList.get(index).fingerprint();
        Network.INSTANCE.sendToServer(add
                ? new DeathLogPackets.AddRequest(profileId, firstIndex + index, fingerprint)
                : new DeathLogPackets.RestoreRequest(profileId, firstIndex + index, fingerprint));
    }

    @Override
    public boolean canAdd() {
        return Network.INSTANCE.canSendToServer(DeathLogPackets.AddRequest.TYPE);
    }

    public void fetchCompleteInfo(DeathInfo info) {
        if (!info.isPartial()) return;

        var index = deathInfoList.indexOf(info);
        if (index < 0) return;
        Network.INSTANCE.sendToServer(new DeathLogPackets.InfoRequest(profileId, firstIndex + index, info.fingerprint()));
    }

    /** Swaps in the complete entry the server sent; returns its list index, or -1 if it no longer matches. */
    public int acceptCompleteInfo(int serverIndex, DeathInfo info) {
        int index = serverIndex - firstIndex;
        if (index < 0 || index >= deathInfoList.size() || deathInfoList.get(index).fingerprint() != info.fingerprint()) return -1;
        deathInfoList.set(index, info);
        return index;
    }
}
