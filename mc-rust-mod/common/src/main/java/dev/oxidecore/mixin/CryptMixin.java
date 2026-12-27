package dev.oxidecore.mixin;

import dev.oxidecore.OxideCipherRegistry;
import net.minecraft.util.Crypt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.crypto.Cipher;
import java.security.Key;

/**
 * Records the 16-byte AES key and direction for {@link Cipher} instances created by
 * {@link Crypt#getCipher(int, Key)} into a weak registry so {@link CipherBaseMixin}
 * can accelerate them natively without altering vanilla method signatures.
 */
@Mixin(Crypt.class)
public abstract class CryptMixin {
    @Inject(method = "getCipher", at = @At("RETURN"))
    private static void oxidecore$registerCipher(int opMode, Key key, CallbackInfoReturnable<Cipher> cir) {
        Cipher cipher = cir.getReturnValue();
        if (cipher != null && key != null && (opMode == Cipher.ENCRYPT_MODE || opMode == Cipher.DECRYPT_MODE)) {
            byte[] encoded = key.getEncoded();
            if (encoded != null && encoded.length == 16) {
                OxideCipherRegistry.register(cipher, encoded, opMode == Cipher.ENCRYPT_MODE);
            }
        }
    }
}
