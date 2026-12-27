package dev.oxidecore;

import javax.crypto.Cipher;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Weakly associates {@link Cipher} instances created by {@code Crypt.getCipher} with their
 * 16-byte AES-128 key and encrypt/decrypt direction so {@code CipherBase} can instantiate
 * a native AES-128-CFB8 accelerator without retaining keys past the {@link Cipher}'s lifetime.
 */
public final class OxideCipherRegistry {
    private static final Map<Cipher, CipherKeyInfo> REGISTRY =
            Collections.synchronizedMap(new WeakHashMap<>());

    private OxideCipherRegistry() {
    }

    public static void register(Cipher cipher, byte[] keyEncoded, boolean encrypt) {
        if (cipher == null || keyEncoded == null || keyEncoded.length != 16) {
            return;
        }
        REGISTRY.put(cipher, new CipherKeyInfo(keyEncoded.clone(), encrypt));
    }

    public static CipherKeyInfo lookup(Cipher cipher) {
        if (cipher == null) {
            return null;
        }
        return REGISTRY.get(cipher);
    }

    public static CipherKeyInfo remove(Cipher cipher) {
        if (cipher == null) {
            return null;
        }
        return REGISTRY.remove(cipher);
    }

    public static int size() {
        return REGISTRY.size();
    }

    public static final class CipherKeyInfo {
        private final byte[] key16;
        private final boolean encrypt;

        CipherKeyInfo(byte[] key16, boolean encrypt) {
            this.key16 = key16;
            this.encrypt = encrypt;
        }

        public byte[] key16() {
            return this.key16.clone();
        }

        public boolean encrypt() {
            return this.encrypt;
        }
    }
}
