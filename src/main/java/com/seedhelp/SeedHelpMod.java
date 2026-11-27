package com.seedhelp;

import com.mojang.logging.LogUtils;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

@Mod(SeedHelpMod.MODID)
public class SeedHelpMod {

    public static final String MODID = "seedhelp";
    public static final Logger LOGGER = LogUtils.getLogger();

    public SeedHelpMod() {
        LOGGER.info("SeedHelper (client-only) loaded");
    }
}
