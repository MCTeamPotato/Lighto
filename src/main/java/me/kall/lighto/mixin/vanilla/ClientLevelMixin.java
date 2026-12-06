package me.kall.lighto.mixin.vanilla;

import me.kall.lighto.client.LightoRuntime;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
    @Inject(method = "setBlocksDirty", at = @At("HEAD"))
    private void lighto$onBlocksDirty(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo callback) {
        LightoRuntime.onBlockChanged(pos, oldState, newState);
    }
}
