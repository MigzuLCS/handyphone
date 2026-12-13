package dev.migzu.handyphone.client.mixin;

import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A textura do retrato (o boneco da câmera da frente da videochamada, 1.8): lida da placa, nunca desenhada na tela. */
@Mixin(PictureInPictureRenderer.class)
public interface PictureInPictureAccessor {
	@Accessor("textureView")
	GpuTextureView handyphone$textureView();
}
