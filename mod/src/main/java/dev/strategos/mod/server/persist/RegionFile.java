package dev.strategos.mod.server.persist;

import dev.strategos.core.protocol.WireException;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PageSummary;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import org.jspecify.annotations.Nullable;

/**
 * Canonical binary codec for one 32 × 32 page region ({@code r.<rx>.<rz>.bin}) of an {@link AreaTerrainStore}
 * (M13 §2.3): fixed header ({@link #MAGIC}, {@link #FORMAT_VERSION}, region coordinates, entry count), entries in
 * strictly ascending page index order, and a trailing CRC32 over the entire body.
 *
 * <p>Format 3 (PATH-14) adds a third summary, the water grid's, to a summary entry whose flags carry {@link
 * #FLAG_WATER}. A file with no water summary is written as format 2, byte for byte as before, so a dry area's files do
 * not change; format 3 appears only when a page has one, and both versions are read.
 */
public final class RegionFile {
    public static final int REGION_SHIFT = 5;
    public static final int REGION_SIDE = 32;
    public static final int MAX_ENTRIES = REGION_SIDE * REGION_SIDE;
    public static final int MAGIC = 0x53415247; // "SARG"
    /** The version of a file with no water summary. */
    public static final int FORMAT_VERSION = 2;
    /** The version of a file with at least one water summary. */
    public static final int FORMAT_WATER_VERSION = 3;

    public static final byte FLAG_RESIDENT = 1;
    public static final byte FLAG_SUMMARY = 2;
    /** Set beside {@link #FLAG_SUMMARY}: a water summary follows the large one (format 3 only). */
    public static final byte FLAG_WATER = 4;

    private static final int HEADER_BYTES = 20; // magic + version + rx + rz + count
    private static final int ENTRY_FIXED_BYTES = 13; // pageIndex(4) + sliceHash(8) + flags(1)
    private static final int TRAILER_BYTES = 4; // crc32

    private RegionFile() {}

    public static String fileName(int rx, int rz) {
        return "r." + rx + "." + rz + ".bin";
    }

    /** One present page in a region: either a {@link #FLAG_RESIDENT} slice or {@link #FLAG_SUMMARY} summaries. */
    public static final class Entry {
        private final int pageIndex;
        private final long sliceHash;
        private final byte flags;
        private final byte @Nullable [] sliceBytes;
        private final @Nullable PageSummary infantry;
        private final @Nullable PageSummary large;
        private final @Nullable PageSummary water;

        private Entry(
                int pageIndex,
                long sliceHash,
                byte flags,
                byte @Nullable [] sliceBytes,
                @Nullable PageSummary infantry,
                @Nullable PageSummary large,
                @Nullable PageSummary water) {
            this.pageIndex = pageIndex;
            this.sliceHash = sliceHash;
            this.flags = flags;
            this.sliceBytes = sliceBytes;
            this.infantry = infantry;
            this.large = large;
            this.water = water;
        }

        public static Entry resident(int pageIndex, long sliceHash, byte[] sliceBytes) {
            if (sliceBytes.length == 0) {
                throw new IllegalArgumentException("resident slice bytes must be non-empty");
            }
            return new Entry(pageIndex, sliceHash, FLAG_RESIDENT, sliceBytes, null, null, null);
        }

        public static Entry summary(int pageIndex, PageSummary infantry, PageSummary large) {
            return summary(pageIndex, infantry, large, null);
        }

        /** A summary entry, with the water grid's summary when the page has one. */
        public static Entry summary(
                int pageIndex, PageSummary infantry, PageSummary large, @Nullable PageSummary water) {
            byte flags = water == null ? FLAG_SUMMARY : (byte) (FLAG_SUMMARY | FLAG_WATER);
            return new Entry(pageIndex, 0L, flags, null, infantry, large, water);
        }

        public int pageIndex() {
            return pageIndex;
        }

        public long sliceHash() {
            return sliceHash;
        }

        public byte flags() {
            return flags;
        }

        public byte @Nullable [] sliceBytes() {
            return sliceBytes;
        }

        public @Nullable PageSummary infantry() {
            return infantry;
        }

        public @Nullable PageSummary large() {
            return large;
        }

        public @Nullable PageSummary water() {
            return water;
        }

        public boolean isResident() {
            return flags == FLAG_RESIDENT;
        }

        public boolean isSummary() {
            return (flags & FLAG_SUMMARY) != 0;
        }
    }

    /** Checked decode failure: bad magic/version, truncated bytes, bad CRC32, or non-canonical content. */
    public static final class DecodeException extends Exception {
        public DecodeException(String message) {
            super(message);
        }

        public DecodeException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Encodes {@code entries} (must be in strictly ascending {@code pageIndex} order) into its canonical byte form. */
    public static byte[] encode(int rx, int rz, List<Entry> entries) {
        int count = entries.size();
        if (count > MAX_ENTRIES) {
            throw new IllegalArgumentException("region (" + rx + ", " + rz + ") has " + count + " > " + MAX_ENTRIES);
        }
        byte[][] infEncoded = new byte[count][];
        byte[][] lrgEncoded = new byte[count][];
        byte[][] wtrEncoded = new byte[count][];
        boolean water = false;
        int totalBytes = HEADER_BYTES + TRAILER_BYTES;
        int prevPage = -1;
        for (int i = 0; i < count; i++) {
            Entry e = entries.get(i);
            if (e.pageIndex() <= prevPage) {
                throw new IllegalArgumentException(
                        "entries out of ascending order: " + e.pageIndex() + " after " + prevPage);
            }
            prevPage = e.pageIndex();
            totalBytes += ENTRY_FIXED_BYTES;
            if (e.flags() == FLAG_RESIDENT) {
                byte[] slice = e.sliceBytes();
                if (slice == null || slice.length == 0) {
                    throw new IllegalArgumentException("resident entry " + e.pageIndex() + " has no slice bytes");
                }
                totalBytes += 4 + slice.length;
            } else if (e.isSummary()) {
                if (e.sliceHash() != 0L) {
                    throw new IllegalArgumentException("summary entry " + e.pageIndex() + " has non-zero slice hash");
                }
                PageSummary inf = e.infantry();
                PageSummary lrg = e.large();
                if (inf == null || lrg == null) {
                    throw new IllegalArgumentException("summary entry " + e.pageIndex() + " missing summary");
                }
                byte[] infBytes = inf.encode();
                byte[] lrgBytes = lrg.encode();
                infEncoded[i] = infBytes;
                lrgEncoded[i] = lrgBytes;
                totalBytes += 8 + infBytes.length + lrgBytes.length;
                PageSummary wtr = e.water();
                if (wtr != null) {
                    byte[] wtrBytes = wtr.encode();
                    wtrEncoded[i] = wtrBytes;
                    totalBytes += 4 + wtrBytes.length;
                    water = true;
                }
            } else {
                throw new IllegalArgumentException("unknown entry flags " + e.flags());
            }
        }

        byte[] out = new byte[totalBytes];
        ByteBuffer buf = ByteBuffer.wrap(out);
        buf.putInt(MAGIC);
        buf.putInt(water ? FORMAT_WATER_VERSION : FORMAT_VERSION);
        buf.putInt(rx);
        buf.putInt(rz);
        buf.putInt(count);
        for (int i = 0; i < count; i++) {
            Entry e = entries.get(i);
            buf.putInt(e.pageIndex());
            buf.putLong(e.sliceHash());
            buf.put(e.flags());
            if (e.flags() == FLAG_RESIDENT) {
                byte[] slice = e.sliceBytes();
                if (slice == null) {
                    throw new IllegalStateException("missing slice bytes");
                }
                buf.putInt(slice.length);
                buf.put(slice);
            } else {
                byte[] infBytes = infEncoded[i];
                byte[] lrgBytes = lrgEncoded[i];
                buf.putInt(infBytes.length);
                buf.put(infBytes);
                buf.putInt(lrgBytes.length);
                buf.put(lrgBytes);
                byte[] wtrBytes = wtrEncoded[i];
                if (wtrBytes != null) {
                    buf.putInt(wtrBytes.length);
                    buf.put(wtrBytes);
                }
            }
        }
        CRC32 crc = new CRC32();
        crc.update(out, 0, totalBytes - TRAILER_BYTES);
        buf.putInt((int) crc.getValue());
        return out;
    }

    /** Decodes and validates a canonical region file for {@code (expectedRx, expectedRz)} in a {@code pagesX x pagesZ} grid. */
    public static List<Entry> decode(byte[] bytes, int expectedRx, int expectedRz, int pagesX, int pagesZ)
            throws DecodeException {
        if (bytes.length < HEADER_BYTES + TRAILER_BYTES) {
            throw new DecodeException("region file too short: " + bytes.length + " bytes");
        }
        ByteBuffer buf = ByteBuffer.wrap(bytes);
        int expectedCrc = buf.getInt(bytes.length - TRAILER_BYTES);
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, bytes.length - TRAILER_BYTES);
        if ((int) crc.getValue() != expectedCrc) {
            throw new DecodeException("CRC32 mismatch");
        }
        try {
            int magic = buf.getInt();
            if (magic != MAGIC) {
                throw new DecodeException("bad magic 0x" + Integer.toHexString(magic));
            }
            int version = buf.getInt();
            if (version != FORMAT_VERSION && version != FORMAT_WATER_VERSION) {
                throw new DecodeException("unsupported format version " + version);
            }
            int rx = buf.getInt();
            int rz = buf.getInt();
            if (rx != expectedRx || rz != expectedRz) {
                throw new DecodeException("region coords (" + rx + ", " + rz + ") do not match expected (" + expectedRx
                        + ", " + expectedRz + ")");
            }
            int count = buf.getInt();
            if (count < 0 || count > MAX_ENTRIES) {
                throw new DecodeException("entry count " + count + " outside 0.." + MAX_ENTRIES);
            }
            int totalPages = pagesX * pagesZ;
            List<Entry> entries = new ArrayList<>(count);
            int prevPage = -1;
            for (int i = 0; i < count; i++) {
                if (buf.remaining() < ENTRY_FIXED_BYTES + TRAILER_BYTES) {
                    throw new DecodeException("truncated entry " + i);
                }
                int pageIndex = buf.getInt();
                if (pageIndex <= prevPage || pageIndex < 0 || pageIndex >= totalPages) {
                    throw new DecodeException("invalid or out-of-order page index " + pageIndex);
                }
                int px = pageIndex % pagesX;
                int pz = pageIndex / pagesX;
                if ((px >> REGION_SHIFT) != expectedRx || (pz >> REGION_SHIFT) != expectedRz) {
                    throw new DecodeException(
                            "page (" + px + ", " + pz + ") outside region (" + expectedRx + ", " + expectedRz + ")");
                }
                prevPage = pageIndex;
                long sliceHash = buf.getLong();
                byte flags = buf.get();
                if (flags == FLAG_RESIDENT) {
                    if (buf.remaining() < 4 + TRAILER_BYTES) {
                        throw new DecodeException("truncated slice length at page " + pageIndex);
                    }
                    int len = buf.getInt();
                    if (len <= 0 || len > buf.remaining() - TRAILER_BYTES) {
                        throw new DecodeException("invalid slice length " + len + " at page " + pageIndex);
                    }
                    byte[] sliceBytes = new byte[len];
                    buf.get(sliceBytes);
                    entries.add(Entry.resident(pageIndex, sliceHash, sliceBytes));
                } else if (flags == FLAG_SUMMARY || (flags == (FLAG_SUMMARY | FLAG_WATER) && version >= 3)) {
                    if (sliceHash != 0L) {
                        throw new DecodeException("non-zero slice hash on summary page " + pageIndex);
                    }
                    PageSummary inf = readSummary(buf, pageIndex, px, pz);
                    PageSummary lrg = readSummary(buf, pageIndex, px, pz);
                    PageSummary wtr = (flags & FLAG_WATER) != 0 ? readSummary(buf, pageIndex, px, pz) : null;
                    entries.add(Entry.summary(pageIndex, inf, lrg, wtr));
                } else {
                    throw new DecodeException("invalid flags " + flags + " at page " + pageIndex);
                }
            }
            if (buf.remaining() != TRAILER_BYTES) {
                throw new DecodeException("unexpected trailing bytes before CRC: " + (buf.remaining() - TRAILER_BYTES));
            }
            return entries;
        } catch (BufferUnderflowException | WireException | IllegalArgumentException e) {
            throw new DecodeException("malformed region body: " + e.getMessage(), e);
        }
    }

    private static PageSummary readSummary(ByteBuffer buf, int pageIndex, int px, int pz) throws DecodeException {
        if (buf.remaining() < 4 + TRAILER_BYTES) {
            throw new DecodeException("truncated summary length at page " + pageIndex);
        }
        int len = buf.getInt();
        if (len <= 0 || len > buf.remaining() - TRAILER_BYTES) {
            throw new DecodeException("invalid summary length " + len + " at page " + pageIndex);
        }
        byte[] raw = new byte[len];
        buf.get(raw);
        PageSummary summary = PageSummary.decode(raw);
        PageCoord expected = new PageCoord(px, pz);
        if (!summary.coord().equals(expected)) {
            throw new DecodeException("summary coord " + summary.coord() + " does not match page " + expected);
        }
        return summary;
    }
}
