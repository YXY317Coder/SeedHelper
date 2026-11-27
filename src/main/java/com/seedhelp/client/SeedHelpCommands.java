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
