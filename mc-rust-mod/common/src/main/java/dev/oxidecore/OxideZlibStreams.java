package dev.oxidecore;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Accelerated zlib stream helpers for Minecraft Anvil region chunk reads/writes
 * ({@code RegionFileVersion.VERSION_DEFLATE}, id == 2).
 *
 * <p>Uses bounded buffering (falling back to streaming {@link InflaterInputStream} /
 * {@link DeflaterOutputStream} for abnormally large chunks) and strictly avoids closing the
 * underlying {@code RegionFile.ChunkBuffer} if compression fails so a broken chunk is never
 * committed to disk.
 */
public final class OxideZlibStreams {
    private static final int INITIAL_INFLATE_MIN = 4096;
    private static final int INITIAL_INFLATE_MAX = 1 << 20;        // 1 MiB initial guess cap
    private static final int MAX_COMPRESSED_BUFFER = 16 << 20;     // 16 MiB bounded read cap
    private static final int MAX_INFLATE_CAPACITY = 64 << 20;      // 64 MiB hard cap before fallback
    private static final int MAX_BUFFERED_UNCOMPRESSED = 16 << 20; // 16 MiB spill threshold to streaming
    private static final int INITIAL_OUTPUT_BUFFER = 16384;

    private OxideZlibStreams() {
    }

    /**
     * Reads up to {@value #MAX_COMPRESSED_BUFFER} bytes of a zlib-compressed Anvil chunk stream
     * and inflates it in one native call. Streams exceeding the cap or triggering any unexpected
     * native error fall back transparently to {@link InflaterInputStream}.
     */
    public static InputStream wrapInput(InputStream in) throws IOException {
        if (!OxideNative.isAvailable()) {
            return new BufferedInputStream(new InflaterInputStream(in));
        }

        DirectByteArrayOutputStream collected = new DirectByteArrayOutputStream(INITIAL_INFLATE_MIN);
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) != -1) {
            collected.write(chunk, 0, n);
            if (collected.size() > MAX_COMPRESSED_BUFFER) {
                InputStream combined = new SequenceInputStream(
                        new ByteArrayInputStream(collected.internalBuffer(), 0, collected.size()), in);
                return new BufferedInputStream(new InflaterInputStream(combined));
            }
        }
        in.close();

        byte[] compressed = collected.internalBuffer();
        int compLen = collected.size();

        if (compLen > 0) {
            long initialGuess = Math.max(INITIAL_INFLATE_MIN, Math.min((long) compLen * 4L, INITIAL_INFLATE_MAX));
            int cap = (int) initialGuess;
            while (true) {
                byte[] out = new byte[cap];
                int written = OxideNative.zlibInflateArray(compressed, 0, compLen, out, 0, out.length);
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

        return new BufferedInputStream(new InflaterInputStream(new ByteArrayInputStream(compressed, 0, compLen)));
    }

    /**
     * Wraps an Anvil chunk output stream so normal chunks are compressed in one native zlib
     * deflate call on {@link OutputStream#close()}, spilling cleanly to streaming Java deflate
     * if a chunk exceeds {@value #MAX_BUFFERED_UNCOMPRESSED} bytes.
     */
    public static OutputStream wrapOutput(OutputStream out, int compressionLevel) {
        return new OxideZlibOutputStream(out, compressionLevel);
    }

    public static final class OxideZlibOutputStream extends OutputStream {
        private final OutputStream delegate;
        private final int level;
        private DirectByteArrayOutputStream buffer;
        private Deflater streamingDeflater;
        private DeflaterOutputStream streamingOut;
        private boolean closed = false;
        private boolean failed = false;

        OxideZlibOutputStream(OutputStream delegate, int compressionLevel) {
            this.delegate = delegate;
            this.level = clampLevel(compressionLevel);
            this.buffer = new DirectByteArrayOutputStream(INITIAL_OUTPUT_BUFFER);
        }

        @Override
        public void write(int b) throws IOException {
            ensureOpen();
            try {
                if (this.streamingOut != null) {
                    this.streamingOut.write(b);
                    return;
                }
                if (this.buffer.size() >= MAX_BUFFERED_UNCOMPRESSED) {
                    spillToStreaming();
                    this.streamingOut.write(b);
                    return;
                }
                this.buffer.write(b);
            } catch (Throwable t) {
                markFailed();
                throw t;
            }
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            ensureOpen();
            java.util.Objects.checkFromIndexSize(off, len, b.length);
            if (len == 0) {
                return;
            }
            try {
                if (this.streamingOut != null) {
                    this.streamingOut.write(b, off, len);
                    return;
                }
                // Check overflow BEFORE buffering so large writes (e.g. 20 MiB) spill directly
                // without an intermediate heap copy exceeding MAX_BUFFERED_UNCOMPRESSED.
                if (len > MAX_BUFFERED_UNCOMPRESSED - this.buffer.size()) {
                    spillToStreaming();
                    this.streamingOut.write(b, off, len);
                    return;
                }
                this.buffer.write(b, off, len);
            } catch (Throwable t) {
                markFailed();
                throw t;
            }
        }

        @Override
        public void flush() throws IOException {
            ensureOpen();
            try {
                if (this.streamingOut != null) {
                    this.streamingOut.flush();
                }
            } catch (Throwable t) {
                markFailed();
                throw t;
            }
        }

        private void spillToStreaming() throws IOException {
            Deflater deflater = new Deflater(this.level);
            DeflaterOutputStream dos = new DeflaterOutputStream(this.delegate, deflater);
            try {
                if (this.buffer.size() > 0) {
                    dos.write(this.buffer.internalBuffer(), 0, this.buffer.size());
                }
            } catch (Throwable t) {
                deflater.end();
                markFailed();
                throw t;
            }
            this.streamingDeflater = deflater;
            this.streamingOut = dos;
            this.buffer = null;
        }

        private void markFailed() {
            this.failed = true;
            this.buffer = null;
            if (this.streamingDeflater != null) {
                this.streamingDeflater.end();
                this.streamingDeflater = null;
            }
            this.streamingOut = null;
        }

        @Override
        public void close() throws IOException {
            if (this.closed) {
                return;
            }
            this.closed = true;
            if (this.failed) {
                markFailed();
                return;
            }

            if (this.streamingOut != null) {
                boolean finished = false;
                try {
                    this.streamingOut.finish();
                    this.streamingOut.flush();
                    finished = true;
                } catch (Throwable t) {
                    markFailed();
                    throw t;
                } finally {
                    if (this.streamingDeflater != null) {
                        this.streamingDeflater.end();
                        this.streamingDeflater = null;
                    }
                    this.streamingOut = null;
                }
                if (finished) {
                    this.delegate.close();
                }
                return;
            }

            byte[] raw = this.buffer.internalBuffer();
            int rawLen = this.buffer.size();
            this.buffer = null;

            boolean wrotePayload = false;
            if (OxideNative.isAvailable()) {
                int bound = OxideNative.zlibCompressBound(rawLen);
                if (bound > 0) {
                    byte[] compressed = new byte[bound];
                    int written = OxideNative.zlibDeflateArray(raw, 0, rawLen, compressed, 0, bound, this.level);
                    if (written >= 0) {
                        this.delegate.write(compressed, 0, written);
                        this.delegate.flush();
                        OxideNative.STAT_REGION_DEFLATE_CALLS.incrementAndGet();
                        wrotePayload = true;
                    }
                }
            }

            if (!wrotePayload) {
                Deflater deflater = new Deflater(this.level);
                try {
                    DeflaterOutputStream dos = new DeflaterOutputStream(this.delegate, deflater);
                    dos.write(raw, 0, rawLen);
                    dos.finish();
                    dos.flush();
                    wrotePayload = true;
                } catch (Throwable t) {
                    markFailed();
                    throw t;
                } finally {
                    deflater.end();
                }
            }

            // ONLY close delegate (which commits RegionFile.ChunkBuffer to disk!) when full payload succeeded.
            if (wrotePayload) {
                this.delegate.close();
            }
        }

        private void ensureOpen() throws IOException {
            if (this.closed || this.failed) {
                throw new IOException(this.failed ? "Stream failed" : "Stream closed");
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
