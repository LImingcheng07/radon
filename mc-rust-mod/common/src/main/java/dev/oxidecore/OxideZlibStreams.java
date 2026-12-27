package dev.oxidecore;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Accelerated zlib stream helpers for Minecraft Anvil region chunk reads/writes
 * ({@code RegionFileVersion.VERSION_DEFLATE}, id == 2).
 *
 * <p>Transparently falls back to standard {@link InflaterInputStream} / {@link DeflaterOutputStream}
 * whenever the native library is unavailable or reports any unexpected error.
 */
public final class OxideZlibStreams {
    private static final int INITIAL_INFLATE_MIN = 4096;
    private static final int INITIAL_INFLATE_MAX = 1 << 20;      // 1 MiB initial guess cap
    private static final int MAX_INFLATE_CAPACITY = 64 << 20;    // 64 MiB hard cap before fallback
    private static final int INITIAL_OUTPUT_BUFFER = 16384;

    private OxideZlibStreams() {
    }

    /**
     * Reads a bounded zlib-compressed Anvil chunk stream and inflates it in one native call.
     * Falls back cleanly to {@link InflaterInputStream} if native inflate cannot handle it.
     */
    public static InputStream wrapInput(InputStream in) throws IOException {
        byte[] compressed;
        try (InputStream src = in) {
            compressed = src.readAllBytes();
        }

        if (compressed.length > 0 && OxideNative.isAvailable()) {
            long initialGuess = Math.max(INITIAL_INFLATE_MIN, Math.min((long) compressed.length * 4L, INITIAL_INFLATE_MAX));
            int cap = (int) initialGuess;
            while (true) {
                byte[] out = new byte[cap];
                int written = OxideNative.zlibInflateArray(compressed, 0, compressed.length, out, 0, out.length);
                if (written >= 0) {
                    OxideNative.STAT_REGION_INFLATE_CALLS.incrementAndGet();
                    return new ByteArrayInputStream(out, 0, written);
                }
                if (written == OxideNative.ERR_BUFFER_TOO_SMALL && cap < MAX_INFLATE_CAPACITY) {
                    long doubled = (long) cap * 2L;
                    cap = (int) Math.min(doubled, MAX_INFLATE_CAPACITY);
                    continue;
                }
                break;
            }
        }

        return new BufferedInputStream(new InflaterInputStream(new ByteArrayInputStream(compressed)));
    }

    /**
     * Wraps an Anvil chunk output stream so the complete chunk payload is compressed in one
     * native zlib deflate call on {@link OutputStream#close()}.
     */
    public static OutputStream wrapOutput(OutputStream out, int compressionLevel) {
        return new OxideZlibOutputStream(out, compressionLevel);
    }

    public static final class OxideZlibOutputStream extends OutputStream {
        private final OutputStream delegate;
        private final int level;
        private final DirectByteArrayOutputStream buffer;
        private boolean closed = false;

        OxideZlibOutputStream(OutputStream delegate, int compressionLevel) {
            this.delegate = delegate;
            this.level = clampLevel(compressionLevel);
            this.buffer = new DirectByteArrayOutputStream(INITIAL_OUTPUT_BUFFER);
        }

        @Override
        public void write(int b) throws IOException {
            ensureOpen();
            this.buffer.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            ensureOpen();
            this.buffer.write(b, off, len);
        }

        @Override
        public void flush() throws IOException {
            ensureOpen();
            // Deferred until close() so the entire chunk is compressed in one shot.
        }

        @Override
        public void close() throws IOException {
            if (this.closed) {
                return;
            }
            this.closed = true;

            byte[] raw = this.buffer.internalBuffer();
            int rawLen = this.buffer.size();

            try {
                if (OxideNative.isAvailable()) {
                    int bound = OxideNative.zlibCompressBound(rawLen);
                    if (bound > 0) {
                        byte[] compressed = new byte[bound];
                        int written = OxideNative.zlibDeflateArray(raw, 0, rawLen, compressed, 0, bound, this.level);
                        if (written >= 0) {
                            this.delegate.write(compressed, 0, written);
                            this.delegate.flush();
                            OxideNative.STAT_REGION_DEFLATE_CALLS.incrementAndGet();
                            return;
                        }
                    }
                }

                Deflater deflater = new Deflater(this.level);
                try {
                    DeflaterOutputStream dos = new DeflaterOutputStream(this.delegate, deflater);
                    dos.write(raw, 0, rawLen);
                    dos.finish();
                    dos.flush();
                } finally {
                    deflater.end();
                }
            } finally {
                this.delegate.close();
            }
        }

        private void ensureOpen() throws IOException {
            if (this.closed) {
                throw new IOException("Stream closed");
            }
        }

        private static int clampLevel(int level) {
            if (level < OxideConfig.MIN_COMPRESSION_LEVEL) {
                return OxideConfig.MIN_COMPRESSION_LEVEL;
            }
            if (level > OxideConfig.MAX_COMPRESSION_LEVEL) {
                return OxideConfig.MAX_COMPRESSION_LEVEL;
            }
            return level;
        }
    }

    private static final class DirectByteArrayOutputStream extends ByteArrayOutputStream {
        DirectByteArrayOutputStream(int size) {
            super(size);
        }

        byte[] internalBuffer() {
            return this.buf;
        }
    }
}
