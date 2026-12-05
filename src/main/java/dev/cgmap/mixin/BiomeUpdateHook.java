package dev.cgmap.mixin;

import dev.cgmap.CgMapClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.LightLayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientChunkCache.class)
abstract class BiomeUpdateHook {
    @Shadow @Final ClientLevel level;

    @Inject(method = "replaceBiomes", at = @At("RETURN"))
    private void cgmap$biomesChanged(int x, int z, FriendlyByteBuf data, CallbackInfo callback) {
        if (Minecraft.getInstance().isSameThread()) {
            CgMapClient.onTerrainBiomesChanged(level, x, z);
        }
    }

    @Inject(method = "onLightUpdate", at = @At("RETURN"))
    private void cgmap$lightChanged(LightLayer layer, SectionPos section, CallbackInfo callback) {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> CgMapClient.onTerrainLightChanged(level, section));
    }
}
