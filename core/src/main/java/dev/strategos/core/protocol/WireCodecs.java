package dev.strategos.core.protocol;

import dev.strategos.core.shared.AbilityId;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import org.jspecify.annotations.Nullable;

/** Wire codecs of the shared value types the command and payload codecs are built from. */
public final class WireCodecs {
    /** Two raw doubles; a non-finite coordinate does not decode. */
    public static final WireCodec<Vec2d> VEC2D = new WireCodec<>() {
        @Override
        public void write(WireWriter out, Vec2d value) {
            out.writeDouble(value.x()).writeDouble(value.z());
        }

        @Override
        public Vec2d read(WireReader in) {
            double x = in.readDouble();
            double z = in.readDouble();
            if (!Double.isFinite(x) || !Double.isFinite(z)) {
                throw new WireException("non-finite position " + x + ", " + z);
            }
            return new Vec2d(x, z);
        }

        @Override
        public int maxSize() {
            return 16;
        }
    };

    /**
     * A count, the first handle as a zigzag varint, then each later handle as its distance from the one before (the set
     * is sorted and distinct, so every distance is at least 1): consecutive handles cost a byte each.
     */
    public static final WireCodec<UnitSet> UNIT_SET = new WireCodec<>() {
        @Override
        public void write(WireWriter out, UnitSet value) {
            out.writeVarInt(value.size());
            for (int i = 0; i < value.size(); i++) {
                if (i == 0) {
                    out.writeZigZag(value.get(0));
                } else {
                    out.writeVarLong((long) value.get(i) - value.get(i - 1));
                }
            }
        }

        @Override
        public UnitSet read(WireReader in) {
            int count = in.readVarInt(Limits.UNITS_PER_COMMAND);
            int[] handles = new int[count];
            long previous = 0;
            for (int i = 0; i < count; i++) {
                long handle;
                if (i == 0) {
                    handle = in.readZigZagInt();
                } else {
                    long step = in.readVarLong();
                    if (step < 1) {
                        throw new WireException("unit handles out of order or repeated");
                    }
                    handle = previous + step;
                    if (handle > Integer.MAX_VALUE) {
                        throw new WireException("unit handle beyond the int range");
                    }
                }
                handles[i] = (int) handle;
                previous = handle;
            }
            return UnitSet.of(handles);
        }

        @Override
        public int maxSize() {
            return 2 + 5 + (Limits.UNITS_PER_COMMAND - 1) * 5;
        }
    };

    /** One byte: 0 replace, 1 queue, 2 push front. */
    public static final WireCodec<QueueMode> QUEUE_MODE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, QueueMode value) {
            out.writeByte(
                    switch (value) {
                        case REPLACE -> 0;
                        case QUEUE -> 1;
                        case PUSH_FRONT -> 2;
                    });
        }

        @Override
        public QueueMode read(WireReader in) {
            int code = in.readUnsignedByte();
            return switch (code) {
                case 0 -> QueueMode.REPLACE;
                case 1 -> QueueMode.QUEUE;
                case 2 -> QueueMode.PUSH_FRONT;
                default -> throw new WireException("unknown queue mode " + code);
            };
        }

        @Override
        public int maxSize() {
            return 1;
        }
    };

    public static final WireCodec<TechId> TECH_ID = new WireCodec<>() {
        @Override
        public void write(WireWriter out, TechId value) {
            out.writeString(value.value(), Limits.ID_BYTES);
        }

        @Override
        public TechId read(WireReader in) {
            String id = in.readString(Limits.ID_BYTES);
            try {
                return new TechId(id);
            } catch (IllegalArgumentException e) {
                throw new WireException(String.valueOf(e.getMessage()));
            }
        }

        @Override
        public int maxSize() {
            return 2 + Limits.ID_BYTES;
        }
    };

    /** An ability's id, as a bounded string. */
    public static final WireCodec<AbilityId> ABILITY_ID = new WireCodec<>() {
        @Override
        public void write(WireWriter out, AbilityId value) {
            out.writeString(value.value(), Limits.ID_BYTES);
        }

        @Override
        public AbilityId read(WireReader in) {
            String id = in.readString(Limits.ID_BYTES);
            try {
                return new AbilityId(id);
            } catch (IllegalArgumentException e) {
                throw new WireException(String.valueOf(e.getMessage()));
            }
        }

        @Override
        public int maxSize() {
            return 2 + Limits.ID_BYTES;
        }
    };

    public static final WireCodec<TemplateId> TEMPLATE_ID = new WireCodec<>() {
        @Override
        public void write(WireWriter out, TemplateId value) {
            out.writeString(value.value(), Limits.ID_BYTES);
        }

        @Override
        public TemplateId read(WireReader in) {
            String id = in.readString(Limits.ID_BYTES);
            try {
                return new TemplateId(id);
            } catch (IllegalArgumentException e) {
                throw new WireException(String.valueOf(e.getMessage()));
            }
        }

        @Override
        public int maxSize() {
            return 2 + Limits.ID_BYTES;
        }
    };

    public static final WireCodec<FactionSlot> FACTION_SLOT = new WireCodec<>() {
        @Override
        public void write(WireWriter out, FactionSlot value) {
            out.writeByte(value.value());
        }

        @Override
        public FactionSlot read(WireReader in) {
            int slot = in.readUnsignedByte();
            if (slot > FactionSlot.MAX) {
                throw new WireException("faction slot " + slot + " above " + FactionSlot.MAX);
            }
            return new FactionSlot(slot);
        }

        @Override
        public int maxSize() {
            return 1;
        }
    };

    /** A player slot, -1 (the administrator) to {@link FactionSlot#MAX}, as a zigzag varint. */
    public static final WireCodec<PlayerSlot> PLAYER_SLOT = new WireCodec<>() {
        @Override
        public void write(WireWriter out, PlayerSlot value) {
            out.writeZigZag(value.value());
        }

        @Override
        public PlayerSlot read(WireReader in) {
            int slot = in.readZigZagInt();
            if (slot < -1 || slot > FactionSlot.MAX) {
                throw new WireException("player slot " + slot + " outside -1.." + FactionSlot.MAX);
            }
            return new PlayerSlot(slot);
        }

        @Override
        public int maxSize() {
            return 1;
        }
    };

    public static final WireCodec<CommandOutcome> COMMAND_OUTCOME = new WireCodec<>() {
        @Override
        public void write(WireWriter out, CommandOutcome value) {
            out.writeByte(
                    switch (value) {
                        case ACCEPTED -> 0;
                        case PARTIAL -> 1;
                        case REJECTED -> 2;
                    });
        }

        @Override
        public CommandOutcome read(WireReader in) {
            int code = in.readUnsignedByte();
            return switch (code) {
                case 0 -> CommandOutcome.ACCEPTED;
                case 1 -> CommandOutcome.PARTIAL;
                case 2 -> CommandOutcome.REJECTED;
                default -> throw new WireException("unknown command outcome " + code);
            };
        }

        @Override
        public int maxSize() {
            return 1;
        }
    };

    /** A refusal's reason as one byte, or 0 for none. */
    public static void writeReason(WireWriter out, @Nullable RejectReason value) {
        out.writeByte(
                value == null
                        ? 0
                        : switch (value) {
                            case UNKNOWN_TARGET -> 1;
                            case NOT_OWNER -> 2;
                            case OUT_OF_BOUNDS -> 3;
                            case UNSUPPORTED -> 4;
                            case UNKNOWN_TEMPLATE -> 5;
                            case UNIT_CAP -> 6;
                            case NOT_PERMITTED -> 7;
                            case INVALID_ARGUMENT -> 8;
                            case QUEUE_FULL -> 9;
                            case NOT_ENOUGH_RESOURCES -> 10;
                            case BLOCKED -> 11;
                            case NOT_ON_LAND -> 12;
                            case NOT_EXPLORED -> 13;
                            case NOT_FLAT -> 14;
                            case TOO_CLOSE -> 15;
                            case OUT_OF_REACH -> 16;
                            case LIMIT -> 17;
                            case REQUIREMENTS -> 18;
                            case OUTSIDE_TERRITORY -> 19;
                            case ON_COOLDOWN -> 20;
                            case BELOW_MIN_RANGE -> 21;
                            case HERO_ALIVE -> 22;
                            case HERO_USED -> 23;
                            case HERO_QUEUED -> 24;
                            case NOT_HOSTILE -> 25;
                        });
    }

    public static @Nullable RejectReason readReason(WireReader in) {
        int code = in.readUnsignedByte();
        return switch (code) {
            case 0 -> null;
            case 1 -> RejectReason.UNKNOWN_TARGET;
            case 2 -> RejectReason.NOT_OWNER;
            case 3 -> RejectReason.OUT_OF_BOUNDS;
            case 4 -> RejectReason.UNSUPPORTED;
            case 5 -> RejectReason.UNKNOWN_TEMPLATE;
            case 6 -> RejectReason.UNIT_CAP;
            case 7 -> RejectReason.NOT_PERMITTED;
            case 8 -> RejectReason.INVALID_ARGUMENT;
            case 9 -> RejectReason.QUEUE_FULL;
            case 10 -> RejectReason.NOT_ENOUGH_RESOURCES;
            case 11 -> RejectReason.BLOCKED;
            case 12 -> RejectReason.NOT_ON_LAND;
            case 13 -> RejectReason.NOT_EXPLORED;
            case 14 -> RejectReason.NOT_FLAT;
            case 15 -> RejectReason.TOO_CLOSE;
            case 16 -> RejectReason.OUT_OF_REACH;
            case 17 -> RejectReason.LIMIT;
            case 18 -> RejectReason.REQUIREMENTS;
            case 19 -> RejectReason.OUTSIDE_TERRITORY;
            case 20 -> RejectReason.ON_COOLDOWN;
            case 21 -> RejectReason.BELOW_MIN_RANGE;
            case 22 -> RejectReason.HERO_ALIVE;
            case 23 -> RejectReason.HERO_USED;
            case 24 -> RejectReason.HERO_QUEUED;
            case 25 -> RejectReason.NOT_HOSTILE;
            default -> throw new WireException("unknown reject reason " + code);
        };
    }

    public static final WireCodec<NoticeKind> NOTICE_KIND = new WireCodec<>() {
        @Override
        public void write(WireWriter out, NoticeKind value) {
            out.writeByte(
                    switch (value) {
                        case ORDER_FAILED -> 0;
                        case STUCK -> 1;
                        case UNIT_LOST -> 2;
                        case IDLE_WORKER -> 3;
                        case HOUSING_NEEDED -> 4;
                        case TRAINED -> 5;
                        case BUILT -> 6;
                        case RESEARCHED -> 7;
                        case POPULATION_CAP -> 8;
                        case RELATION -> 9;
                        case TRIBUTE -> 10;
                    });
        }

        @Override
        public NoticeKind read(WireReader in) {
            int code = in.readUnsignedByte();
            return switch (code) {
                case 0 -> NoticeKind.ORDER_FAILED;
                case 1 -> NoticeKind.STUCK;
                case 2 -> NoticeKind.UNIT_LOST;
                case 3 -> NoticeKind.IDLE_WORKER;
                case 4 -> NoticeKind.HOUSING_NEEDED;
                case 5 -> NoticeKind.TRAINED;
                case 6 -> NoticeKind.BUILT;
                case 7 -> NoticeKind.RESEARCHED;
                case 8 -> NoticeKind.POPULATION_CAP;
                case 9 -> NoticeKind.RELATION;
                case 10 -> NoticeKind.TRIBUTE;
                default -> throw new WireException("unknown notice kind " + code);
            };
        }

        @Override
        public int maxSize() {
            return 1;
        }
    };

    public static final WireCodec<FxKind> FX_KIND = new WireCodec<>() {
        @Override
        public void write(WireWriter out, FxKind value) {
            out.writeByte(
                    switch (value) {
                        case UNIT_HIT -> 0;
                        case UNIT_DIED -> 1;
                        case BLOCK_CRACK -> 2;
                        case BLOCK_BREAK -> 3;
                        case BLOCK_PLACE -> 4;
                        case FLAME -> 5;
                        case SHOT_LAUNCH -> 6;
                        case SHOT_IMPACT -> 7;
                        case BELL -> 8;
                    });
        }

        @Override
        public FxKind read(WireReader in) {
            int code = in.readUnsignedByte();
            return switch (code) {
                case 0 -> FxKind.UNIT_HIT;
                case 1 -> FxKind.UNIT_DIED;
                case 2 -> FxKind.BLOCK_CRACK;
                case 3 -> FxKind.BLOCK_BREAK;
                case 4 -> FxKind.BLOCK_PLACE;
                case 5 -> FxKind.FLAME;
                case 6 -> FxKind.SHOT_LAUNCH;
                case 7 -> FxKind.SHOT_IMPACT;
                case 8 -> FxKind.BELL;
                default -> throw new WireException("unknown fx kind " + code);
            };
        }

        @Override
        public int maxSize() {
            return 1;
        }
    };

    private WireCodecs() {}
}
