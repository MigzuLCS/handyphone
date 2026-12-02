package dev.migzu.handyphone.client.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** O endereço dos pixels de uma imagem nativa: a tela do celular copia o quadro inteiro de uma vez, sem um {@code setPixelRGBA} por pixel. */
@Mixin(NativeImage.class)
public interface NativeImageAccessor {
	@Accessor("pixels")
	long handyphone$pixels();
}
