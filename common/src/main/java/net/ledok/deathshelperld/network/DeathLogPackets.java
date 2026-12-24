package net.ledok.deathshelperld.network;

import net.ledok.deathshelperld.DeathsHelperLd;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;
import java.util.UUID;

/**
 * The mod's payloads. Entries travel as NBT (the storage format), so registry references are re-resolved
 * on the receiving side; client-bound tags come from the (trusted) server and skip the NBT size accounting, the
 * server bounds them instead. Every request names an entry by its server index plus {@code fingerprint}
 * ({@link net.ledok.deathshelperld.death_info.DeathInfo#fingerprint()}), so a log that changed meanwhile is
 * noticed instead of acting on the wrong death. Loader glue registers these (both directions, both sides);
 * handlers are {@link net.ledok.deathshelperld.server.DeathsHelperLdServer} and {@code DeathsHelperLdClient}.
 */
public final class DeathLogPackets {

    private DeathLogPackets() {}

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> payloadType(String path) {
        return new CustomPacketPayload.Type<>(DeathsHelperLd.id(path));
    }

    // -- client → server (only an operator's client viewing a server log sends these)

    public record InfoRequest(UUID profile, int index, int fingerprint) implements CustomPacketPayload {
        public static final Type<InfoRequest> TYPE = payloadType("info_request");
        public static final StreamCodec<ByteBuf, InfoRequest> STREAM_CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, InfoRequest::profile,
                ByteBufCodecs.VAR_INT, InfoRequest::index,
                ByteBufCodecs.INT, InfoRequest::fingerprint,
                InfoRequest::new
        );

        @Override
        public Type<InfoRequest> type() {
            return TYPE;
        }
    }

    public record RestoreRequest(UUID profile, int index, int fingerprint) implements CustomPacketPayload {
        public static final Type<RestoreRequest> TYPE = payloadType("restore_request");
        public static final StreamCodec<ByteBuf, RestoreRequest> STREAM_CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, RestoreRequest::profile,
                ByteBufCodecs.VAR_INT, RestoreRequest::index,
                ByteBufCodecs.INT, RestoreRequest::fingerprint,
                RestoreRequest::new
        );

        @Override
        public Type<RestoreRequest> type() {
            return TYPE;
        }
    }

    /** 1.0.7: like {@link RestoreRequest}, on top of what the player carries. A payload of its own, so older clients and servers still fit. */
    public record AddRequest(UUID profile, int index, int fingerprint) implements CustomPacketPayload {
        public static final Type<AddRequest> TYPE = payloadType("add_request");
        public static final StreamCodec<ByteBuf, AddRequest> STREAM_CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, AddRequest::profile,
                ByteBufCodecs.VAR_INT, AddRequest::index,
                ByteBufCodecs.INT, AddRequest::fingerprint,
                AddRequest::new
        );

        @Override
        public Type<AddRequest> type() {
            return TYPE;
        }
    }

    public record DeletionRequest(UUID profile, int index, int fingerprint) implements CustomPacketPayload {
        public static final Type<DeletionRequest> TYPE = payloadType("deletion_request");
        public static final StreamCodec<ByteBuf, DeletionRequest> STREAM_CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, DeletionRequest::profile,
                ByteBufCodecs.VAR_INT, DeletionRequest::index,
                ByteBufCodecs.INT, DeletionRequest::fingerprint,
                DeletionRequest::new
        );

        @Override
        public Type<DeletionRequest> type() {
            return TYPE;
        }
    }

    // -- server → client

    /**
     * Opens the log screen on an operator's client with entry summaries (no inventories). Only the newest
     * entries fit in one packet: {@code summaries} holds server indices {@code firstIndex} onward.
     */
    public record OpenScreen(UUID profile, String playerName, boolean canRestore, boolean canDelete,
                             int firstIndex, List<CompoundTag> summaries) implements CustomPacketPayload {
        public static final Type<OpenScreen> TYPE = payloadType("open_screen");
        public static final StreamCodec<ByteBuf, OpenScreen> STREAM_CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, OpenScreen::profile,
                ByteBufCodecs.STRING_UTF8, OpenScreen::playerName,
                ByteBufCodecs.BOOL, OpenScreen::canRestore,
                ByteBufCodecs.BOOL, OpenScreen::canDelete,
                ByteBufCodecs.VAR_INT, OpenScreen::firstIndex,
                ByteBufCodecs.TRUSTED_COMPOUND_TAG.apply(ByteBufCodecs.list()), OpenScreen::summaries,
                OpenScreen::new
        );

        @Override
        public Type<OpenScreen> type() {
            return TYPE;
        }
    }

    /** The complete entry answering an {@link InfoRequest}. */
    public record DeathInfoData(UUID profile, int index, CompoundTag info) implements CustomPacketPayload {
        public static final Type<DeathInfoData> TYPE = payloadType("death_info");
        public static final StreamCodec<ByteBuf, DeathInfoData> STREAM_CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, DeathInfoData::profile,
                ByteBufCodecs.VAR_INT, DeathInfoData::index,
                ByteBufCodecs.TRUSTED_COMPOUND_TAG, DeathInfoData::info,
                DeathInfoData::new
        );

        @Override
        public Type<DeathInfoData> type() {
            return TYPE;
        }
    }
}
