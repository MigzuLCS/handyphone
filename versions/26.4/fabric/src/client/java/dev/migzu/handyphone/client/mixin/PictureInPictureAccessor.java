package dev.migzu.handyphone.client.mixin;

import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A textura do retrato fora da tela (o boneco da câmera da frente da videochamada, 1.8, é lido dela). */
@Mixin(PictureInPictureRenderer.class)
public interface PictureInPictureAccessor {
	@Accessor("texture")
	GpuTexture handyphone$texture();
}
