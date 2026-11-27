package com.seedhelp;

import com.mojang.logging.LogUtils;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

/**
 * SeedHelper —— 仅客户端的下界基岩破种模组（Forge 1.18.2）。
 *
 * <p>
 * 设计约束：所有逻辑都在客户端完成，服务端不需要安装本模组。
 * </p>
 */
@Mod(SeedHelpMod.MODID)
public class SeedHelpMod {

    public static final String MODID = "seedhelp";
    public static final Logger LOGGER = LogUtils.getLogger();

    public SeedHelpMod() {
        LOGGER.info("SeedHelper (client-only) loaded");
    }
}
