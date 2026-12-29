package dev.oxidecore;

import java.lang.ref.Cleaner;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Memory-safe RAII wrapper around an opaque native Perlin noise octave table handle.
 *
 * <p>Uses a shared {@link Cleaner} and {@link AtomicLong} so the native handle is
 * guaranteed to be freed exactly once when the owning noise object is garbage-collected
 * or when {@link #close()} is invoked explicitly.
 */
public final class OxideNoiseHandle implements AutoCloseable {
    private static final Cleaner CLEANER = Cleaner.create();

    private final AtomicLong handle;
    private final Cleaner.Cleanable cleanable;

    OxideNoiseHandle(long nativeHandle) {
        if (nativeHandle == 0L) {
            throw new IllegalArgumentException("Native noise handle must be non-zero");
        }
        this.handle = new AtomicLong(nativeHandle);
        this.cleanable = CLEANER.register(this, new FreeAction(this.handle));
    }

    public long rawHandle() {
        return this.handle.get();
    }

    public boolean isClosed() {
        return this.handle.get() == 0L;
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
            long h = this.handle.getAndSet(0L);
            if (h != 0L) {
                OxideNative.noiseFree(h);
            }
        }
    }
}
