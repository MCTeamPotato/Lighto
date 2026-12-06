package me.kall.lighto.mixin.cheaplighting;

import com.misanthropy.cheaplighting.CheapLighting;
import com.misanthropy.cheaplighting.DynamicLightSource;
import me.kall.lighto.config.LightoSettings;
import me.kall.lighto.table.ColorLightColors;
import me.kall.lighto.compat.cheaplighting.DynamicLights;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.NotNull;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CheapLighting.class, remap = false)
public abstract class CheapLightingMixin {
    @Shadow private DynamicLightSource[] lightSourcesView;

    @Inject(method = "updateAll", at = @At(value = "FIELD", target = "Lcom/misanthropy/cheaplighting/CheapLighting;lastUpdateCount:I", opcode = Opcodes.PUTFIELD, ordinal = 0))
    private void lighto$captureLightColors(LevelRenderer renderer, CallbackInfo callback) {
        if (!LightoSettings.enabled) {
            DynamicLights.reset();
            return;
        }

        DynamicLightSource[] sources = this.lightSourcesView;
        if (sources == null || sources.length == 0) {
            DynamicLights.clear();
            return;
        }

        int length = sources.length;
        double[] xs = new double[length];
        double[] ys = new double[length];
        double[] zs = new double[length];
        float[] levels = new float[length];
        int[] colors = new int[length];
        int count = 0;

        for (DynamicLightSource source : sources) {
            int luminance = source.cl$getLuminance();
            if (luminance <= 0) continue;

            xs[count] = source.cl$getDynamicLightX();
            ys[count] = source.cl$getDynamicLightY();
            zs[count] = source.cl$getDynamicLightZ();
            levels[count] = luminance;
            colors[count] = lighto$colorOf(source);
            count++;
        }

        DynamicLights.publish(xs, ys, zs, levels, colors, count);
    }

    @Inject(method = "updateAll", at = @At(value = "RETURN", ordinal = 0))
    private void lighto$clearWhenDisabled(CallbackInfo callback) {
        DynamicLights.clear();
    }

    @Unique
    private static int lighto$colorOf(DynamicLightSource source) {
        if (source instanceof BlockEntity blockEntity) return lighto$blockColor(blockEntity.getBlockState());
        if (source instanceof ItemEntity itemEntity) return lighto$itemColor(itemEntity.getItem());

        if (source instanceof LivingEntity living) {
            for (ItemStack stack : living.getAllSlots()) {
                int color = lighto$itemColor(stack);
                if (color != -1) return color;
            }
        }

        return DynamicLights.NEUTRAL;
    }

    @Unique
    private static int lighto$itemColor(@NotNull ItemStack stack) {
        return (stack.isEmpty() || !(stack.getItem() instanceof BlockItem blockItem)) ? -1 : lighto$blockColor(blockItem.getBlock().defaultBlockState());
    }

    @Unique
    private static int lighto$blockColor(BlockState state) {
        int color = ColorLightColors.get(state);
        return color == -1 ? DynamicLights.NEUTRAL : color;
    }
}
