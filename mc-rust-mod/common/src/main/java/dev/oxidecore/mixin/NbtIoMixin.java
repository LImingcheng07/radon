package dev.oxidecore.mixin;

import dev.oxidecore.OxideConfig;
import dev.oxidecore.OxideGzipStreams;
import dev.oxidecore.OxideNative;
import net.minecraft.nbt.NbtIo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Accelerates compressed NBT file decompression and compression ({@code level.dat},
 * {@code playerdata/*.dat}, structures, and maps) via OxideCore's native Gzip engine.
 */
@Mixin(NbtIo.class)
public abstract class NbtIoMixin {
    @Inject(method = "createDecompressorStream", at = @At("HEAD"), cancellable = true)
    private static void oxidecore$createDecompressorStream(
            InputStream zippedStream, CallbackInfoReturnable<DataInputStream> cir) throws IOException {
        if (OxideConfig.get().enableNbtGzipAcceleration && OxideNative.isV02Available()) {
            cir.setReturnValue(OxideGzipStreams.wrapInput(zippedStream));
        }
    }

    @Inject(method = "createCompressorStream", at = @At("HEAD"), cancellable = true)
    private static void oxidecore$createCompressorStream(
            OutputStream outputStream, CallbackInfoReturnable<DataOutputStream> cir) {
        OxideConfig cfg = OxideConfig.get();
        if (cfg.enableNbtGzipAcceleration && OxideNative.isV02Available()) {
            cir.setReturnValue(OxideGzipStreams.wrapOutput(outputStream, cfg.compressionLevel));
        }
    }
}
