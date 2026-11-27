package com.seedhelp.client;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;

import com.seedhelp.SeedHelpMod;
import com.seedhelp.crack.CrackSource.GameVersion;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 客户端命令注册。
 *
 * <p>
 * Forge 1.18.2 提供 {@code RegisterClientCommandsEvent}（在 {@code MinecraftForge.EVENT_BUS} 上触发）
 * 与 {@code ClientCommandHandler}：注册到这里的命令只存在于客户端 dispatcher，
 * 玩家输入时由 {@code ClientCommandHandler.sendMessage} 本地执行，不会发往服务端，
 * 同时 {@code ClientPacketListener} 会把本地命令并入服务端补全列表，因此 Tab 能补全出这些命令。
 * </p>
 *
 * <p>
 * 用法：{@code /seedhelp}、{@code /seedhelp crack [range] [vanilla|paper]}
 * </p>
 */
@Mod.EventBusSubscriber(modid = SeedHelpMod.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SeedHelpCommands {

    private static final int DEFAULT_RANGE = 16;
    private static final String ARG_RANGE = "range";

    private SeedHelpCommands() {
    }

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("seedhelp")
                .executes(ctx -> SeedHelpCracker.printUsage())
                .then(Commands.literal("crack")
                        .executes(ctx -> SeedHelpCracker.crack(DEFAULT_RANGE, GameVersion.V1_18_PLUS))
                        .then(Commands.argument(ARG_RANGE, IntegerArgumentType.integer(8, 32))
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                        new String[] { "8", "16", "24", "32" }, builder))
                                .executes(ctx -> SeedHelpCracker.crack(
                                        IntegerArgumentType.getInteger(ctx, ARG_RANGE), GameVersion.V1_18_PLUS))
                                .then(Commands.literal("vanilla")
                                        .executes(ctx -> SeedHelpCracker.crack(
                                                IntegerArgumentType.getInteger(ctx, ARG_RANGE), GameVersion.V1_18_PLUS)))
                                .then(Commands.literal("paper")
                                        .executes(ctx -> SeedHelpCracker.crack(
                                                IntegerArgumentType.getInteger(ctx, ARG_RANGE),
                                                GameVersion.PAPER_BELOW_1_19_2_213))))));
    }
}
