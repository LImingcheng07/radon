package dev.rattlecore;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Bulk native wire codecs for {@link FriendlyByteBuf} {@code long[]} and {@code VarInt[]} arrays.
 * Every failure/overflow/underflow/limit path leaves {@code readerIndex} untouched and returns
 * {@code false}/{@code null} so vanilla raises the exact expected exception type and message.
 */
public final class WireCodecOperations {
    private static final int MIN_BULK_COUNT = 16;
    private static final int CHUNK_BYTES = 4096;
    private static final int CHUNK_LONGS = CHUNK_BYTES / 8;
    private static final int CHUNK_VARINTS = CHUNK_BYTES / 5;
    private static final int MAX_COMPOSITE_DECODE_BYTES = 65536;

    // A null slot means re-entrant use on this thread; allocate an isolated buffer.
    private static final ThreadLocal<byte[]> CHUNK_BUF = ThreadLocal.withInitial(() -> new byte[CHUNK_BYTES]);

    private WireCodecOperations() {
    }

    @SuppressWarnings("deprecation")
    public static boolean writeLongArray(FriendlyByteBuf buf, long[] array) {
        if (buf == null || array == null || array.length < MIN_BULK_COUNT || !RattleNative.isAvailable()) {
            return false;
        }
        int count = array.length;
        if (count > (Integer.MAX_VALUE >>> 3)) {
            return false;
        }
        if (buf.order() != ByteOrder.BIG_ENDIAN || buf.isReadOnly()) {
            return false;
        }
        int byteLen = count * 8;
        if (buf.maxWritableBytes() < byteLen + 5) {
            return false;
        }

        buf.writeVarInt(count);
        buf.ensureWritable(byteLen);

        if (buf.hasArray()) {
            int wIdx = buf.writerIndex();
            int rc = RattleNative.bswapLongsToBytes(array, 0, count, buf.array(), buf.arrayOffset() + wIdx);
            if (rc == 0) {
                buf.writerIndex(wIdx + byteLen);
                RattleNative.STAT_WIRE_OPS.incrementAndGet();
                return true;
            }
        } else if (buf.isDirect() && buf.nioBufferCount() == 1) {
            int wIdx = buf.writerIndex();
            ByteBuffer nio = buf.internalNioBuffer(wIdx, byteLen);
            int rc = RattleNative.bswapLongsToDirectBytes(array, 0, count, nio, nio.position());
            if (rc == 0) {
                buf.writerIndex(wIdx + byteLen);
                RattleNative.STAT_WIRE_OPS.incrementAndGet();
                return true;
            }
        }

        byte[] cached = CHUNK_BUF.get();
        if (cached != null) CHUNK_BUF.set(null);
        try {
            byte[] tmp = cached != null ? cached : new byte[CHUNK_BYTES];
            int off = 0;
            while (off < count) {
                int take = Math.min(CHUNK_LONGS, count - off);
                int rc = RattleNative.bswapLongsToBytes(array, off, take, tmp, 0);
                if (rc != 0) {
                    for (int i = off; i < count; i++) {
                        buf.writeLong(array[i]);
                    }
                    return true;
                }
                buf.writeBytes(tmp, 0, take * 8);
                off += take;
            }
            RattleNative.STAT_WIRE_OPS.incrementAndGet();
            return true;
        } finally {
            if (cached != null) CHUNK_BUF.set(cached);
        }
    }

    @SuppressWarnings("deprecation")
    public static long[] readLongArray(FriendlyByteBuf buf, long[] buffer, int maxSize) {
        if (buf == null || !RattleNative.isAvailable() || buf.order() != ByteOrder.BIG_ENDIAN) {
            return null;
        }
        int startIdx = buf.readerIndex();
        long packed = peekVarInt(buf, startIdx);
        if (packed < 0L) {
            return null;
        }
        int varIntBytes = (int) (packed >>> 32);
        int count = (int) packed;
        if (count < MIN_BULK_COUNT || count > (Integer.MAX_VALUE >>> 3)) {
            return null;
        }
        boolean reuse = buffer != null && buffer.length == count;
        if (!reuse && count > maxSize) {
            return null;
        }
        int byteLen = count * 8;
        if (buf.readableBytes() - varIntBytes < byteLen) {
            return null;
        }

        long[] out = reuse ? buffer : new long[count];
        int dataStart = startIdx + varIntBytes;

        if (buf.hasArray()) {
            int rc = RattleNative.bswapBytesToLongs(buf.array(), buf.arrayOffset() + dataStart, out, 0, count);
            if (rc == 0) {
                buf.readerIndex(dataStart + byteLen);
                RattleNative.STAT_WIRE_OPS.incrementAndGet();
                return out;
            }
            return null;
        }

        if (buf.isDirect() && buf.nioBufferCount() == 1) {
            ByteBuffer nio = buf.internalNioBuffer(dataStart, byteLen);
            int rc = RattleNative.bswapDirectBytesToLongs(nio, nio.position(), out, 0, count);
            if (rc == 0) {
                buf.readerIndex(dataStart + byteLen);
                RattleNative.STAT_WIRE_OPS.incrementAndGet();
                return out;
            }
            return null;
        }

        byte[] cached = CHUNK_BUF.get();
        if (cached != null) CHUNK_BUF.set(null);
        try {
            byte[] tmp = cached != null ? cached : new byte[CHUNK_BYTES];
            int off = 0;
            int pos = dataStart;
            while (off < count) {
                int take = Math.min(CHUNK_LONGS, count - off);
                int bytes = take * 8;
                buf.getBytes(pos, tmp, 0, bytes);
                int rc = RattleNative.bswapBytesToLongs(tmp, 0, out, off, take);
                if (rc != 0) {
                    return null;
                }
                pos += bytes;
                off += take;
            }
            buf.readerIndex(pos);
            RattleNative.STAT_WIRE_OPS.incrementAndGet();
            return out;
        } finally {
            if (cached != null) CHUNK_BUF.set(cached);
        }
    }

    public static boolean writeVarIntArray(FriendlyByteBuf buf, int[] array) {
        if (buf == null || array == null || array.length < MIN_BULK_COUNT || !RattleNative.isAvailable()) {
            return false;
        }
        int count = array.length;
        if (count > (Integer.MAX_VALUE / 5) || buf.isReadOnly()) {
            return false;
        }
        int maxBytes = count * 5;
        if (buf.maxWritableBytes() < maxBytes + 5) {
            return false;
        }

        buf.writeVarInt(count);

        if (buf.hasArray()) {
            buf.ensureWritable(maxBytes);
            if (buf.hasArray()) {
                int wIdx = buf.writerIndex();
                int written = RattleNative.encodeVarIntSlice(array, 0, count,
                        buf.array(), buf.arrayOffset() + wIdx, buf.writableBytes());
                if (written >= 0) {
                    buf.writerIndex(wIdx + written);
                    RattleNative.STAT_WIRE_OPS.incrementAndGet();
                    return true;
                }
                for (int v : array) {
                    buf.writeVarInt(v);
                }
                return true;
            }
        }

        if (buf.isDirect() && buf.nioBufferCount() == 1) {
            buf.ensureWritable(maxBytes);
            if (buf.isDirect() && buf.nioBufferCount() == 1) {
                int wIdx = buf.writerIndex();
                ByteBuffer nio = buf.internalNioBuffer(wIdx, maxBytes);
                int written = RattleNative.encodeVarIntSliceDirect(array, 0, count, nio, nio.position(), maxBytes);
                if (written >= 0) {
                    buf.writerIndex(wIdx + written);
                    RattleNative.STAT_WIRE_OPS.incrementAndGet();
                    return true;
                }
                for (int v : array) {
                    buf.writeVarInt(v);
                }
                return true;
            }
        }

        byte[] cached = CHUNK_BUF.get();
        if (cached != null) CHUNK_BUF.set(null);
        try {
            byte[] tmp = cached != null ? cached : new byte[CHUNK_BYTES];
            int off = 0;
            while (off < count) {
                int take = Math.min(CHUNK_VARINTS, count - off);
                int written = RattleNative.encodeVarIntSlice(array, off, take, tmp, 0, tmp.length);
                if (written < 0) {
                    for (int i = off; i < count; i++) {
                        buf.writeVarInt(array[i]);
                    }
                    return true;
                }
                buf.writeBytes(tmp, 0, written);
                off += take;
            }
            RattleNative.STAT_WIRE_OPS.incrementAndGet();
            return true;
        } finally {
            if (cached != null) CHUNK_BUF.set(cached);
        }
    }

    public static int[] readVarIntArray(FriendlyByteBuf buf, int maxSize) {
        if (buf == null || !RattleNative.isAvailable()) {
            return null;
        }
        int startIdx = buf.readerIndex();
        long packed = peekVarInt(buf, startIdx);
        if (packed < 0L) {
            return null;
        }
        int varIntBytes = (int) (packed >>> 32);
        int count = (int) packed;
        int avail = buf.readableBytes() - varIntBytes;
        if (count < MIN_BULK_COUNT || count > maxSize || avail < count) {
            return null;
        }

        int scanLen = (int) Math.min((long) avail, (long) count * 5L);
        int dataStart = startIdx + varIntBytes;
        int[] out = new int[count];
        int consumed;

        if (buf.hasArray()) {
            consumed = RattleNative.decodeVarIntSlice(buf.array(), buf.arrayOffset() + dataStart, scanLen, out, 0, count);
        } else if (buf.isDirect() && buf.nioBufferCount() == 1) {
            ByteBuffer nio = buf.internalNioBuffer(dataStart, scanLen);
            consumed = RattleNative.decodeVarIntSliceDirect(nio, nio.position(), scanLen, out, 0, count);
        } else {
            if (scanLen > MAX_COMPOSITE_DECODE_BYTES) {
                return null;
            }
            byte[] cached = scanLen <= CHUNK_BYTES ? CHUNK_BUF.get() : null;
            if (cached != null) CHUNK_BUF.set(null);
            try {
                byte[] tmp = cached != null ? cached : new byte[scanLen];
                buf.getBytes(dataStart, tmp, 0, scanLen);
                consumed = RattleNative.decodeVarIntSlice(tmp, 0, scanLen, out, 0, count);
            } finally {
                if (cached != null) CHUNK_BUF.set(cached);
            }
        }

        if (consumed < 0) {
            return null;
        }
        buf.readerIndex(dataStart + consumed);
        RattleNative.STAT_WIRE_OPS.incrementAndGet();
        return out;
    }

    /**
     * Reads a Minecraft VarInt at {@code startIdx} without mutating {@code readerIndex}.
     * Returns {@code ((long) byteCount << 32) | (value & 0xFFFFFFFFL)} or {@code -1L} on truncation/overflow.
     */
    private static long peekVarInt(ByteBuf buf, int startIdx) {
        int limit = buf.writerIndex();
        int value = 0;
        for (int i = 0; i < 5; i++) {
            int pos = startIdx + i;
            if (pos >= limit) {
                return -1L;
            }
            byte b = buf.getByte(pos);
            value |= (b & 0x7F) << (i * 7);
            if ((b & 0x80) == 0) {
                return (((long) (i + 1)) << 32) | (value & 0xFFFFFFFFL);
            }
        }
        return -1L;
    }
}
