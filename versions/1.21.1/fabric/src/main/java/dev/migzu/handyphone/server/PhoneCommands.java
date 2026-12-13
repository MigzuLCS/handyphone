package dev.migzu.handyphone.server;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.fabric1211.FabricText;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.Collection;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;


/**
 * Os comandos do {@code PhoneCommands} do Fabric 26.3, no Fabric 1.21.1 (cópia do {@code NeoCommands}: mesmas regras e textos). Comandos de administração do celular, só para quem tem permissão de administrador no servidor (nível 3, o mesmo
 * de {@code /kick} e {@code /ban}):
 *
 * <ul>
 *   <li>{@code /handyphone mute <player> [minutes]}: o jogador não envia mais nada pelo celular (sem prazo se não
 *       disser os minutos);</li>
 *   <li>{@code /handyphone unmute <player>};</li>
 *   <li>{@code /handyphone number <player> <number|random>}: troca o número de telefone (1.8; o antigo fica aposentado);</li>
 *   <li>{@code /handyphone wipe <player>}: apaga as mensagens, os grupos criados, as fotos e os locais dele, depois de
 *       arquivar tudo em {@code <mundo>/handyphone/moderacao/};</li>
 *   <li>{@code /handyphone info <player>}: um resumo do que a conta tem;</li>
 *   <li>{@code /handyphone post remove <id>}: tira uma publicação do scroll.in (arquiva a prova antes);</li>
 *   <li>{@code /handyphone clip remove <id>}: tira um clipe de vídeo de todo lugar (1.6; arquiva a prova antes);</li>
 *   <li>{@code /handyphone reports} e {@code reports dismiss <id>}: a fila de denúncias do scroll.in.</li>
 * </ul>
 *
 * O jogador pode ser um nome ou um seletor; se não estiver ligado, vale o nome que o servidor já conhece.
 */
public final class PhoneCommands {
	private PhoneCommands() {
	}

	/** Quem pode usar: administradores do servidor. */
	static boolean allowed(CommandSourceStack source) {
		return source.hasPermission(Commands.LEVEL_ADMINS);
	}

	/** O jogador tem a permissão dos comandos (o scroll.in mostra a ele o id das publicações). */
	public static boolean isAdmin(net.minecraft.server.level.ServerPlayer player) {
		return allowed(player.createCommandSourceStack());
	}

	public static void register() {
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> dispatcher.register(
			Commands.literal("handyphone")
				.requires(PhoneCommands::allowed)
				.then(Commands.literal("mute")
					.then(Commands.argument("player", GameProfileArgument.gameProfile())
						.executes(ctx -> mute(ctx, 0))
						.then(Commands.argument("minutes", IntegerArgumentType.integer(1, 5 * 365 * 24 * 60))
							.executes(ctx -> mute(ctx, IntegerArgumentType.getInteger(ctx, "minutes"))))))
				.then(Commands.literal("unmute")
					.then(Commands.argument("player", GameProfileArgument.gameProfile())
						.executes(ctx -> run(ctx, PhoneService::adminUnmute))))
				.then(Commands.literal("number")
					.then(Commands.argument("player", GameProfileArgument.gameProfile())
						.then(Commands.argument("number", StringArgumentType.word())
							.executes(ctx -> run(ctx, target -> PhoneService.adminNumber(target, StringArgumentType.getString(ctx, "number")))))))
				.then(Commands.literal("wipe")
					.then(Commands.argument("player", GameProfileArgument.gameProfile())
						.executes(ctx -> run(ctx, PhoneService::adminWipe))))
				.then(Commands.literal("info")
					.then(Commands.argument("player", GameProfileArgument.gameProfile())
						.executes(ctx -> run(ctx, PhoneService::adminInfo))))
				.then(Commands.literal("post")
					.then(Commands.literal("remove")
						.then(Commands.argument("id", LongArgumentType.longArg(1))
							.executes(ctx -> show(ctx, PhoneService.adminPostRemove(LongArgumentType.getLong(ctx, "id")))))))
				.then(Commands.literal("clip")
					.then(Commands.literal("remove")
						.then(Commands.argument("id", LongArgumentType.longArg(1))
							.executes(ctx -> show(ctx, new Msg("handyphone.command.clip.subject"), PhoneService.adminClipRemove(LongArgumentType.getLong(ctx, "id")))))))
				.then(Commands.literal("avatar")
					.then(Commands.literal("remove")
						.then(Commands.argument("player", GameProfileArgument.gameProfile())
							.executes(ctx -> run(ctx, PhoneService::adminAvatarRemove))))
					.then(Commands.literal("remove-group")
						.then(Commands.argument("id", LongArgumentType.longArg(1))
							.executes(ctx -> show(ctx, PhoneService.adminGroupAvatarRemove(LongArgumentType.getLong(ctx, "id")))))))
				.then(Commands.literal("reports")
					.executes(ctx -> show(ctx, PhoneService.adminReports()))
					.then(Commands.literal("dismiss")
						.then(Commands.argument("id", LongArgumentType.longArg(1))
							.executes(ctx -> show(ctx, PhoneService.adminReportsDismiss(LongArgumentType.getLong(ctx, "id")))))))
		));
	}

	/** Resultado de um comando do scroll.in (sem jogador): a linha principal e, na fila de denúncias, uma linha por publicação. */
	private static int show(CommandContext<CommandSourceStack> ctx, PhoneService.AdminResult result) {
		return show(ctx, "scroll.in", result);
	}

	/** Igual, com o assunto entre colchetes ("scroll.in", ou "Clipes" no {@code clip remove} da 1.6). */
	private static int show(CommandContext<CommandSourceStack> ctx, Object subject, PhoneService.AdminResult result) {
		Component text = FabricText.component(new Msg("handyphone.command.result", HandyPhoneCore.DISPLAY_NAME, subject, result.msg()));
		if (!result.ok()) {
			ctx.getSource().sendFailure(text);
			return 0;
		}
		// Só remover deixa rastro para os outros administradores; listar não.
		boolean broadcast = result.lines().isEmpty() && (result.msg().key().equals("handyphone.command.post.removed") || result.msg().key().equals("handyphone.command.clip.removed"));
		ctx.getSource().sendSuccess(() -> text, broadcast);
		for (Msg line : result.lines()) {
			ctx.getSource().sendSuccess(() -> FabricText.component(line), false);
		}
		return 1;
	}

	private static int mute(CommandContext<CommandSourceStack> ctx, int minutes) throws CommandSyntaxException {
		return run(ctx, target -> PhoneService.adminMute(target, minutes));
	}

	private interface Action {
		PhoneService.AdminResult apply(java.util.UUID target);
	}

	private static int run(CommandContext<CommandSourceStack> ctx, Action action) throws CommandSyntaxException {
		Collection<GameProfile> profiles = GameProfileArgument.getGameProfiles(ctx, "player");
		if (profiles.size() != 1) {
			ctx.getSource().sendFailure(FabricText.component(new Msg("handyphone.command.one_player")));
			return 0;
		}
		GameProfile who = profiles.iterator().next();
		PhoneService.AdminResult result = action.apply(who.getId());
		Component text = FabricText.component(new Msg("handyphone.command.result", HandyPhoneCore.DISPLAY_NAME, who.getName(), result.msg()));
		if (result.ok()) {
			// Avisa os outros administradores também: moderação precisa deixar rastro.
			ctx.getSource().sendSuccess(() -> text, true);
			return 1;
		}
		ctx.getSource().sendFailure(text);
		return 0;
	}
}
