package dev.oxidecore;

import net.minecraft.util.FastBufferedInputStream;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Accelerated Gzip stream helpers for Minecraft NBT file I/O ({@code level.dat},
 * {@code playerdata/*.dat}, map and structure {@code .dat}/{@code .nbt} files).
 *
 * <p>Mirrors the hardened safety design of {@link OxideZlibStreams}: bounded 16 MiB buffering
 * with transparent streaming fallback to {@link GZIPInputStream} / {@link GZIPOutputStream},
 * exact vanilla exception semantics on corrupt/truncated inputs, and fail-safe non-closing of
 * the underlying output stream if compression or writing throws so world data files are never
 * truncated or corrupted on failure.
 */
public final class OxideGzipStreams {
    public static final int MAX_BUFFERED_BYTES = 16 << 20; // 16 MiB
    private static final int INITIAL_INFLATE_MIN = 4096;
    private static final int INITIAL_INFLATE_MAX = 1 << 20; // 1 MiB
    private static final int INITIAL_OUTPUT_BUFFER = 16384;

    private OxideGzipStreams() {
    }

    /**
     * Reads up to {@value #MAX_BUFFERED_BYTES} bytes of a Gzip-compressed NBT stream and
     * inflates it in a single native call, matching vanilla {@code NbtIo.createDecompressorStream}.
     */
    public static DataInputStream wrapInput(InputStream in) throws IOException {
        if (!OxideNative.isV02Available()) {
            return new DataInputStream(new FastBufferedInputStream(new GZIPInputStream(in)));
        }

        DirectByteArrayOutputStream collected = new DirectByteArrayOutputStream(INITIAL_INFLATE_MIN);
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) != -1) {
            collected.write(chunk, 0, n);
            if (collected.size() > MAX_BUFFERED_BYTES) {
                InputStream combined = new SequenceInputStream(
                        new ByteArrayInputStream(collected.internalBuffer(), 0, collected.size()), in);
                return new DataInputStream(new FastBufferedInputStream(new GZIPInputStream(combined)));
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
                int written = OxideNative.gzipInflateArray(compressed, 0, compLen, out, 0, out.length);
                if (written >= 0) {
                    OxideNative.STAT_NBT_GZIP_OPS.incrementAndGet();
                    return new DataInputStream(new FastBufferedInputStream(new ByteArrayInputStream(out, 0, written)));
                }
                if (written == OxideNative.ERR_BUFFER_TOO_SMALL && cap < MAX_BUFFERED_BYTES) {
                    cap = (int) Math.min((long) cap * 2L, MAX_BUFFERED_BYTES);
                    continue;
                }
                break;
            }
        }

        return new DataInputStream(
                new FastBufferedInputStream(new GZIPInputStream(new ByteArrayInputStream(compressed, 0, compLen))));
    }

    /**
     * Wraps an NBT output stream matching vanilla {@code NbtIo.createCompressorStream}, using
     * single-shot native Gzip compression on close with transparent streaming spill above
     * {@value #MAX_BUFFERED_BYTES} bytes.
     */
    public static DataOutputStream wrapOutput(OutputStream out, int compressionLevel) {
        return new DataOutputStream(new BufferedOutputStream(new OxideGzipOutputStream(out, compressionLevel)));
    }

    public static final class OxideGzipOutputStream extends OutputStream {
        private final OutputStream delegate;
        private final int level;
        private DirectByteArrayOutputStream buffer;
        private NonClosingGzipOutputStream streamingOut;
        private boolean closed = false;
        private boolean failed = false;

        OxideGzipOutputStream(OutputStream delegate, int compressionLevel) {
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
                if (this.buffer.size() >= MAX_BUFFERED_BYTES) {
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
                // without an intermediate heap copy exceeding MAX_BUFFERED_BYTES.
                if (len > MAX_BUFFERED_BYTES - this.buffer.size()) {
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
            NonClosingGzipOutputStream gos = new NonClosingGzipOutputStream(this.delegate);
            try {
                if (this.buffer.size() > 0) {
                    gos.write(this.buffer.internalBuffer(), 0, this.buffer.size());
                }
            } catch (Throwable t) {
                gos.endDeflater();
                markFailed();
                throw t;
            }
            this.streamingOut = gos;
            this.buffer = null;
        }

        private void markFailed() {
            this.failed = true;
            this.buffer = null;
            if (this.streamingOut != null) {
                this.streamingOut.endDeflater();
                this.streamingOut = null;
            }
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
                    this.streamingOut.finishAndEnd();
                    finished = true;
                } catch (Throwable t) {
                    markFailed();
                    throw t;
                } finally {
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
            if (OxideNative.isV02Available()) {
                int bound = OxideNative.gzipCompressBound(rawLen);
                if (bound > 0) {
                    byte[] compressed = new byte[bound];
                    int written = OxideNative.gzipDeflateArray(raw, 0, rawLen, compressed, 0, bound, this.level);
                    if (written >= 0) {
                        this.delegate.write(compressed, 0, written);
                        this.delegate.flush();
                        OxideNative.STAT_NBT_GZIP_OPS.incrementAndGet();
                        wrotePayload = true;
                    }
                }
            }

            if (!wrotePayload) {
                NonClosingGzipOutputStream gos = new NonClosingGzipOutputStream(this.delegate);
                try {
                    gos.write(raw, 0, rawLen);
                    gos.finishAndEnd();
                    wrotePayload = true;
                } catch (Throwable t) {
                    gos.endDeflater();
                    markFailed();
                    throw t;
                }
            }

            // ONLY close delegate after full Gzip payload succeeded without throwing.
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

    /**
     * {@link GZIPOutputStream} subclass that releases its native {@link java.util.zip.Deflater}
     * deterministically without closing the wrapped delegate stream on failure.
     */
    private static final class NonClosingGzipOutputStream extends GZIPOutputStream {
        private boolean deflaterEnded = false;

        NonClosingGzipOutputStream(OutputStream out) throws IOException {
            super(out);
        }

        void finishAndEnd() throws IOException {
            try {
                finish();
                flush();
            } finally {
                endDeflater();
            }
        }

        void endDeflater() {
            if (!this.deflaterEnded) {
                this.deflaterEnded = true;
                this.def.end();
            }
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
