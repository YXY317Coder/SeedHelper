package com.seedhelp.client;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.seedhelp.crack.CrackSource;
import com.seedhelp.crack.CrackSource.BedrockPosition;
import com.seedhelp.crack.CrackSource.GameVersion;
import com.seedhelp.crack.CrackSource.OutputMode;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/**
 * 客户端破种主流程：采样本地下界基岩 -> 后台线程破解 -> 主线程输出结果。
 *
 * <p>
 * 与 MC 26.2 版（服务端 {@code ServerPlayer}/{@code ServerLevel}）的差别：
 * 这里改用 {@code LocalPlayer}/{@code ClientLevel}，只读取客户端已加载区块中的方块状态，
 * 不依赖服务端权限，也不需要在服务端安装模组。
 * </p>
 */
public final class SeedHelpCracker {

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final AtomicInteger REPORTED = new AtomicInteger(-1);
    private static final int MAX_CHAT_SEEDS = 20;
    private static final int THREAD_RESERVE = 2;
    private static final int MAX_SAMPLE_POINTS = 64;
    private static final int MIN_RANGE = 8;
    private static final int MAX_RANGE = 32;

    private SeedHelpCracker() {
    }

    /** 由客户端命令 {@code /seedhelp crack <range> [vanilla|paper]} 调用（Forge 客户端命令，服务端收不到）。 */
    static int crack(int range, GameVersion version) {
        Minecraft mc = Minecraft.getInstance();
        range = Math.max(MIN_RANGE, Math.min(MAX_RANGE, range));
        start(mc, range, version);
        return 1;
    }

    /** {@code /seedhelp} 无参时打印用法。 */
    static int printUsage() {
        usage(Minecraft.getInstance());
        return 1;
    }

    private static void start(Minecraft mc, int range, GameVersion version) {
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) {
            msg(mc, "当前不在任何世界内");
            return;
        }
        if (level.dimension() != Level.NETHER) {
            msg(mc, "你当前不在下界");
            return;
        }
        if (!RUNNING.compareAndSet(false, true)) {
            msg(mc, "上一个破解任务还没结束，等它跑完再试");
            return;
        }

        int centerX = player.blockPosition().getX();
        int centerZ = player.blockPosition().getZ();
        List<BedrockPosition> blocks;
        try {
            blocks = collectBedrock(level, centerX, centerZ, range);
        } catch (Throwable t) {
            RUNNING.set(false);
            msg(mc, "读取基岩失败：" + t);
            return;
        }
        if (blocks.isEmpty()) {
            RUNNING.set(false);
            msg(mc, "附近没有读到基岩：请站到下界地板或顶棚附近（已加载区块内）再执行，或换更大的范围");
            return;
        }

        REPORTED.set(-1);
        msg(mc, "破解中……可能需要 1-5 分钟……");

        final List<BedrockPosition> points = blocks;
        final GameVersion gameVersion = version;
        final int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - THREAD_RESERVE);
        Thread worker = new Thread(() -> {
            try {
                List<Long> seeds = new CrackSource().Crack(points, gameVersion, OutputMode.WORLD_SEED, threads,
                        fraction -> reportProgress(mc, fraction));
                mc.execute(() -> showResult(mc, seeds, gameVersion));
            } catch (Throwable t) {
                mc.execute(() -> msg(mc, "破解失败：" + t));
            } finally {
                RUNNING.set(false);
            }
        }, "seedhelp-client-crack");
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();

        msg(mc, "采样 " + points.size() + " 个基岩点，启动 " + threads + " 个破解线程");
    }

    /** 只读取客户端已加载区块，未加载的位置直接跳过。 */
    private static List<BedrockPosition> collectBedrock(ClientLevel level, int centerX, int centerZ, int range) {
        List<BedrockPosition> all = new ArrayList<>();
        for (int x = centerX - range; x <= centerX + range; x++) {
            for (int z = centerZ - range; z <= centerZ + range; z++) {
                for (int y = 4; y >= 1; y--) {
                    if (isBedrock(level, x, y, z)) {
                        all.add(BedrockPosition.bedrock(x, y, z));
                    }
                }
                for (int y = 123; y <= 126; y++) {
                    if (isBedrock(level, x, y, z)) {
                        all.add(BedrockPosition.bedrock(x, y, z));
                    }
                }
            }
        }
        if (all.size() <= MAX_SAMPLE_POINTS) {
            return all;
        }
        // 点太多会让每个起点都要多走几十层检查，搜索时间线性上涨：这里均匀抽稀到上限，用精度换时间
        List<BedrockPosition> picked = new ArrayList<>(MAX_SAMPLE_POINTS);
        double step = (double) all.size() / (double) MAX_SAMPLE_POINTS;
        for (int m = 0; m < MAX_SAMPLE_POINTS; m++) {
            picked.add(all.get((int) (m * step)));
        }
        return picked;
    }

    private static boolean isBedrock(ClientLevel level, int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.hasChunkAt(pos)) {
            return false;
        }
        return level.getBlockState(pos).getBlock() == Blocks.BEDROCK;
    }

    private static void reportProgress(Minecraft mc, double fraction) {
        int bucket = (int) (Math.floor(fraction * 10.0D) * 10.0D);
        while (true) {
            int current = REPORTED.get();
            if (bucket <= current) {
                return;
            }
            if (REPORTED.compareAndSet(current, bucket)) {
                break;
            }
        }
        final int shown = bucket;
        mc.execute(() -> msg(mc, shown + "%"));
    }

    private static void showResult(Minecraft mc, List<Long> seeds, GameVersion version) {
        if (seeds == null || seeds.isEmpty()) {
            msg(mc, "没有找到匹配的种子：换个地方采样，或扩大范围再试");
            if (version == GameVersion.V1_18_PLUS) {
                msg(mc, "提示：若服务端是 Paper 1.19.2-213 之前的版本，请改用 /seedhelp crack <范围> paper");
            }
            return;
        }
        msg(mc, "共找到 " + seeds.size() + " 个可能的种子（点击种子可复制）：");
        int limit = Math.min(seeds.size(), MAX_CHAT_SEEDS);
        for (int i = 0; i < limit; i++) {
            sendSeed(mc, seeds.get(i));
        }
        if (seeds.size() > limit) {
            msg(mc, "（另有 " + (seeds.size() - limit) + " 个未显示）");
        }
    }

    private static void sendSeed(Minecraft mc, long seed) {
        LocalPlayer player = mc.player;
        if (player == null) {
            return;
        }
        String text = Long.toString(seed);
        player.displayClientMessage(new TextComponent(text)
                .withStyle(Style.EMPTY.withColor(ChatFormatting.GREEN)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, text))),
                false);
    }

    private static void usage(Minecraft mc) {
        msg(mc, "用法：/seedhelp crack [范围] [vanilla|paper] —— 仅客户端运行，服务端无需安装");
        msg(mc, "范围 8-32（默认 16）；vanilla=原版/Spigot，paper=Paper 1.19.2-213 之前的版本");
    }

    /** 统一发客户端聊天消息；玩家退出世界时忽略。 */
    private static void msg(Minecraft mc, String text) {
        LocalPlayer player = mc.player;
        if (player == null) {
            return;
        }
        try {
            player.displayClientMessage(new TextComponent("[seedhelp] " + text), false);
        } catch (Throwable ignored) {
        }
    }
}
