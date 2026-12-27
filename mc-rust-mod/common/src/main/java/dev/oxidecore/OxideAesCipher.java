package dev.oxidecore;

import java.lang.ref.Cleaner;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Memory-safe RAII wrapper around an opaque native AES-128-CFB8 stream handle.
 *
 * <p>Uses a shared {@link Cleaner} and {@link AtomicLong} so the native handle is
 * guaranteed to be freed exactly once, even if {@link #close()} is never called explicitly.
 */
public final class OxideAesCipher implements AutoCloseable {
    private static final Cleaner CLEANER = Cleaner.create();

    private final AtomicLong handle;
    private final Cleaner.Cleanable cleanable;

    OxideAesCipher(long nativeHandle) {
        if (nativeHandle == 0L) {
            throw new IllegalArgumentException("Native AES cipher handle must be non-zero");
        }
        this.handle = new AtomicLong(nativeHandle);
        this.cleanable = CLEANER.register(this, new FreeAction(this.handle));
    }

    public boolean isClosed() {
        return this.handle.get() == 0L;
    }

    public int processDirect(ByteBuffer src, int srcOff, ByteBuffer dst, int dstOff, int len) {
        if (len == 0) {
            return 0;
        }
        synchronized (this.handle) {
            long h = this.handle.get();
            if (h == 0L) {
                return OxideNative.ERR_INVALID_ARGS;
            }
            return OxideNative.aesCfb8ProcessDirect(h, src, srcOff, dst, dstOff, len);
        }
    }

    public int processArray(byte[] src, int srcOff, byte[] dst, int dstOff, int len) {
        if (len == 0) {
            return 0;
        }
        synchronized (this.handle) {
            long h = this.handle.get();
            if (h == 0L) {
                return OxideNative.ERR_INVALID_ARGS;
            }
            return OxideNative.aesCfb8ProcessArray(h, src, srcOff, dst, dstOff, len);
        }
    }

    @Override
    public void close() {
        this.cleanable.clean();
    }

    private static final class FreeAction implements Runnable {
        private final AtomicLong handle;

        private FreeAction(AtomicLong handle) {
            this.handle = handle;
        }

        @Override
        public void run() {
            long h;
            synchronized (this.handle) {
                h = this.handle.getAndSet(0L);
            }
            if (h != 0L) {
                OxideNative.aesCfb8Free(h);
            }
        }
    }
}
