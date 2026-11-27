/*
 * The code of this mod element is always locked.
 *
 * You can register new events in this class too.
 *
 * If you want to make a plain independent class, create it using
 * Project Browser -> New... and make sure to make the class
 * outside net.mcreator.seedhelper as this package is managed by MCreator.
 *
 * If you change workspace package, modid or prefix, you will need
 * to manually adapt this file to these changes or remake it.
 *
 * This class will be added in the mod root package.
*/
package com.seedhelp.crack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Nether Bedrock Cracker —— 将 Rust 项目 Nether_Bedrock_Cracker（作者 19MisterX98）
 * 的 bedrock_cracker 库完整转译为 Java 的单个可复用类。
 *
 * <p>
 * 原理：自 MC 1.18 起，下界的基岩分布由世界种子决定。下界顶棚（y=123~126）与地板（y=1~4）的
 * 基岩分别由 {@code roof_seed = nextLong(rand ^ ROOF_HASH)} 与
 * {@code floor_seed = nextLong(rand ^ FLOOR_HASH)} 生成（rand =
 * nextLong(worldSeed)）。
 * 本类通过「13 层位级剪枝过滤树 + 另一侧面的交叉验证（CrossComparison）」，在 2^48 的
 * 48 位结构种子空间中反推出满足所有已观测基岩位置的结构种子，并进一步回溯出世界种子。
 * </p>
 *
 * <h3>典型用法</h3>
 * 
 * <pre>{@code
 * List<NetherBedrockCracker.BedrockPosition> blocks = new ArrayList<>();
 * blocks.add(NetherBedrockCracker.BedrockPosition.bedrock(19, 123, -117));
 * blocks.add(NetherBedrockCracker.BedrockPosition.other(18, 123, -117));
 * // ... 尽量同时采集顶棚(y=123~126)与地板(y=1~4)的数据
 *
 * NetherBedrockCracker cracker = new NetherBedrockCracker();
 * List<Long> seeds = cracker.Crack(blocks, NetherBedrockCracker.GameVersion.V1_18_PLUS);
 * }</pre>
 *
 * <p>
 * 版本说明：正常原版/Spigot 用 {@link GameVersion#V1_18_PLUS}；PaperMC 在
 * 1.19.2-213 之前存在基岩生成偏差（柱状基岩），此时用
 * {@link GameVersion#PAPER_BELOW_1_19_2_213}。
 * </p>
 *
 * <p>
 * 注意：搜索空间为 2^48，数据点越多越快；只采集单侧基岩会导致结果数暴增。
 * 建议同时采集顶棚与地板，并优先采集 y=4 / y=123 这类基岩稀疏的层。
 * </p>
 */
public class CrackSource {

    /** 48 位掩码。 */
    public static final long MASK48 = 0xFFFF_FFFF_FFFFL;
    /** java.util.Random 的 LCG 乘数。 */
    public static final long JAVA_MULTIPLIER = 0x5DEECE66DL;
    /** java.util.Random 的 LCG 加数。 */
    public static final long JAVA_ADDEND = 0xBL;
    /** minecraft:bedrock_roof 的位置哈希。 */
    public static final long ROOF_HASH = 343340730L;
    /** minecraft:bedrock_floor 的位置哈希。 */
    public static final long FLOOR_HASH = 2042456806L;

    /** 基岩生成模式（对应 Rust 的 BedrockGeneration）。 */
    public enum BedrockGeneration {
        /** 原版 / Spigot 生成。 */
        NORMAL,
        /** PaperMC < 1.19.2-213 的偏差生成。 */
        PAPER_1_18
    }

    /** 输出模式。 */
    public enum OutputMode {
        /** 输出世界种子（64 位，可能为负数，与原版 GUI 展示一致）。 */
        WORLD_SEED,
        /** 只输出 48 位结构种子。 */
        STRUCTURE_SEED
    }

    /** 该位置是基岩还是非基岩（任何非基岩方块）。 */
    public enum BlockType {
        /** 是基岩。 */
        BEDROCK,
        /** 不是基岩。 */
        OTHER
    }

    /** 对外暴露的「游戏版本」参数，内部映射到基岩生成模式。 */
    public enum GameVersion {
        /** 1.18 及以上原版 / Spigot。 */
        V1_18_PLUS(BedrockGeneration.NORMAL),
        /** PaperMC 1.19.2-213 之前。 */
        PAPER_BELOW_1_19_2_213(BedrockGeneration.PAPER_1_18);

        private final BedrockGeneration generation;

        GameVersion(BedrockGeneration generation) {
            this.generation = generation;
        }

        public BedrockGeneration generation() {
            return generation;
        }

        /** 宽松解析版本字符串，含 "paper" 即按 Paper 模式处理，否则按原版处理。 */
        public static GameVersion fromString(String version) {
            if (version == null) {
                return V1_18_PLUS;
            }
            String v = version.trim().toLowerCase();
            if (v.isEmpty()) {
                return V1_18_PLUS;
            }
            if (v.contains("paper")) {
                return PAPER_BELOW_1_19_2_213;
            }
            return V1_18_PLUS;
        }
    }

    /** 进度回调（可选）。 */
    public interface ProgressListener {
        /** 单个工作线程在其区间内的完成比例，取值 [0,1]。 */
        void onProgress(double fraction);

        /** 每发现一个种子时回调（默认空实现，因此可用 lambda 只关心进度）。 */
        default void onSeed(long seed) {
        }
    }

    /** 一个基岩/非基岩观测点。 */
    public static final class BedrockPosition {
        public final int x;
        public final int y;
        public final int z;
        public final BlockType type;

        public BedrockPosition(int x, int y, int z, BlockType type) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.type = type == null ? BlockType.BEDROCK : type;
        }

        public static BedrockPosition bedrock(int x, int y, int z) {
            return new BedrockPosition(x, y, z, BlockType.BEDROCK);
        }

        public static BedrockPosition other(int x, int y, int z) {
            return new BedrockPosition(x, y, z, BlockType.OTHER);
        }

        @Override
        public String toString() {
            return x + " " + y + " " + z + " " + (type == BlockType.BEDROCK ? "Bedrock" : "Other");
        }
    }

    // ======================================================================
    // 对外 API
    // ======================================================================

    /**
     * 破解种子：使用默认线程数（CPU 核心数），输出世界种子。
     *
     * @param bedrockPositions 已观测到的基岩/非基岩位置（建议顶棚与地板都采集）
     * @param gameVersion      游戏版本
     * @return 可能的世界种子列表（去重升序）
     */
    public List<Long> Crack(List<BedrockPosition> bedrockPositions, GameVersion gameVersion) {
        return Crack(bedrockPositions, gameVersion, OutputMode.WORLD_SEED);
    }

    /** 破解种子，指定输出模式。 */
    public List<Long> Crack(List<BedrockPosition> bedrockPositions, GameVersion gameVersion, OutputMode outputMode) {
        return Crack(bedrockPositions, gameVersion, outputMode, 0);
    }

    /**
     * 破解种子。
     *
     * @param threadCount 工作线程数，<=0 表示使用 CPU 核心数
     */
    public List<Long> Crack(List<BedrockPosition> bedrockPositions, GameVersion gameVersion,
            OutputMode outputMode, int threadCount) {
        return Crack(bedrockPositions, gameVersion, outputMode, threadCount, null);
    }

    /** 破解种子，带进度回调。 */
    public List<Long> Crack(List<BedrockPosition> bedrockPositions, GameVersion gameVersion,
            OutputMode outputMode, int threadCount, ProgressListener listener) {
        if (gameVersion == null) {
            gameVersion = GameVersion.V1_18_PLUS;
        }
        return Crack(bedrockPositions, gameVersion.generation(),
                outputMode == null ? OutputMode.WORLD_SEED : outputMode, threadCount, listener);
    }

    /** 语义化版本字符串重载，如 "1.20" / "Paper < 1.19.2-213"。 */
    public List<Long> Crack(List<BedrockPosition> bedrockPositions, String gameVersion) {
        return Crack(bedrockPositions, GameVersion.fromString(gameVersion));
    }

    /**
     * 最底层入口：显式指定基岩生成模式。
     *
     * <p>
     * 该方法是完整的 2^48 空间搜索，与 Rust 的 {@code search_bedrock_pattern} 等价。
     * </p>
     */
    public List<Long> Crack(List<BedrockPosition> bedrockPositions, BedrockGeneration generation,
            OutputMode outputMode, int threadCount, ProgressListener listener) {
        if (bedrockPositions == null || bedrockPositions.isEmpty()) {
            throw new IllegalArgumentException("bedrockPositions must not be null or empty");
        }
        if (generation == null) {
            generation = BedrockGeneration.NORMAL;
        }
        if (outputMode == null) {
            outputMode = OutputMode.WORLD_SEED;
        }
        List<BedrockPosition> valid = validate(bedrockPositions);
        final int threads = threadCount > 0 ? threadCount : Math.max(1, Runtime.getRuntime().availableProcessors());

        final SearchContext ctx = buildContext(valid, generation, outputMode, listener);
        final List<Long> found = Collections.synchronizedList(new ArrayList<Long>());

        ExecutorService pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "nether-bedrock-cracker");
            t.setDaemon(true);
            return t;
        });
        List<Future<?>> futures = new ArrayList<>(threads);
        try {
            final long totalUpper = 1L << 36; // 2^36 个 12 位对齐的起点
            final long chunkSize = (1L << 12) * (1L << 25);
            for (int i = 0; i < threads; i++) {
                final long startBits = (i * totalUpper) / threads;
                final long endBits = ((i + 1L) * totalUpper) / threads;
                final long start = startBits << 12;
                final long end = endBits << 12;
                futures.add(pool.submit(() -> {
                    SeedSink sink = new SeedSink();
                    long pos = start;
                    while (pos < end) {
                        long chunkEnd = Math.min(pos + chunkSize, end);
                        for (long upper = pos; upper < chunkEnd; upper += (1L << 12)) {
                            sink.clear();
                            runChecks(ctx, 0, upper, sink);
                            if (sink.size > 0) {
                                synchronized (found) {
                                    for (int k = 0; k < sink.size; k++) {
                                        found.add(sink.values[k]);
                                    }
                                }
                            }
                        }
                        if (listener != null) {
                            listener.onProgress((double) (chunkEnd - start) / (double) (end - start));
                        }
                        pos = chunkEnd;
                    }
                }));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("crack interrupted", e);
        } catch (ExecutionException e) {
            throw new RuntimeException("crack failed", e.getCause());
        } finally {
            pool.shutdown();
        }

        Set<Long> unique = new LinkedHashSet<>(found);
        List<Long> result = new ArrayList<>(unique);
        result.sort(Long::compareUnsigned);
        return result;
    }

    /**
     * 用基岩位置过滤一份已有的结构种子列表（等价于 Rust 的
     * {@code search_bedrock_pattern_with_list} / GUI 的 "Load seed list"）。
     *
     * @param structureSeeds 待筛选的结构种子
     * @return 通过筛选的种子（保持输入顺序）
     */
    public List<Long> filterStructureSeeds(List<BedrockPosition> bedrockPositions,
            List<Long> structureSeeds,
            BedrockGeneration generation) {
        if (bedrockPositions == null || bedrockPositions.isEmpty()) {
            throw new IllegalArgumentException("bedrockPositions must not be null or empty");
        }
        if (structureSeeds == null) {
            return new ArrayList<>();
        }
        if (generation == null) {
            generation = BedrockGeneration.NORMAL;
        }
        List<CheckObject> roofChecks = new ArrayList<>();
        List<CheckObject> floorChecks = new ArrayList<>();
        for (BedrockPosition b : validate(bedrockPositions)) {
            CheckObject c = new BlockFilter(b, generation).createCheck(0);
            if (b.y > 5) {
                roofChecks.add(c);
            } else {
                floorChecks.add(c);
            }
        }
        List<Long> out = new ArrayList<>();
        for (long seed : structureSeeds) {
            long rand = nextLong(seed);
            long roofSeed = nextLong(rand ^ ROOF_HASH) & MASK48;
            long floorSeed = nextLong(rand ^ FLOOR_HASH) & MASK48;
            if (passes(roofSeed, roofChecks) && passes(floorSeed, floorChecks)) {
                out.add(seed);
            }
        }
        return out;
    }

    /** 粗略估算满足这些基岩位置的结果数（等价于 Rust 的 {@code estimate_result_amount}）。 */
    public long estimateResultAmount(List<BedrockPosition> bedrockPositions, BedrockGeneration generation) {
        if (bedrockPositions == null || bedrockPositions.isEmpty()) {
            return 1L << 48;
        }
        if (generation == null) {
            generation = BedrockGeneration.NORMAL;
        }
        List<BlockFilter> filters = new ArrayList<>();
        for (BedrockPosition b : bedrockPositions) {
            filters.add(new BlockFilter(b, generation));
        }
        return Math.max(1L, filterPower(filters));
    }

    // ======================================================================
    // 搜索上下文与过滤树
    // ======================================================================

    private static final class SearchContext {
        final Layer[] layers; // index 0 -> bits=12 ... index 12 -> bits=0
        final List<CheckObject> secondaryChecks;
        final long primaryHash;
        final long secondaryHash;
        final OutputMode outputMode;
        final ProgressListener listener;

        SearchContext(Layer[] layers, List<CheckObject> secondaryChecks,
                long primaryHash, long secondaryHash, OutputMode outputMode,
                ProgressListener listener) {
            this.layers = layers;
            this.secondaryChecks = secondaryChecks;
            this.primaryHash = primaryHash;
            this.secondaryHash = secondaryHash;
            this.outputMode = outputMode;
            this.listener = listener;
        }
    }

    private static SearchContext buildContext(List<BedrockPosition> blocks, BedrockGeneration generation,
            OutputMode outputMode, ProgressListener listener) {
        List<BlockFilter> floorFilters = new ArrayList<>();
        List<BlockFilter> roofFilters = new ArrayList<>();
        for (BedrockPosition b : blocks) {
            BlockFilter f = new BlockFilter(b, generation);
            if (b.y < 64) {
                floorFilters.add(f);
            } else {
                roofFilters.add(f);
            }
        }

        long floorPower = filterPower(floorFilters);
        long roofPower = filterPower(roofFilters);
        boolean floorPrimary = Long.compareUnsigned(floorPower, roofPower) < 0;

        List<BlockFilter> primary = floorPrimary ? floorFilters : roofFilters;
        List<BlockFilter> secondary = floorPrimary ? roofFilters : floorFilters;
        long primaryHash = floorPrimary ? FLOOR_HASH : ROOF_HASH;
        long secondaryHash = floorPrimary ? ROOF_HASH : FLOOR_HASH;

        Layer[] layers = buildLayers(primary);

        List<CheckObject> secondaryChecks = new ArrayList<>();
        for (BlockFilter f : secondary) {
            secondaryChecks.add(f.createCheck(0));
        }
        return new SearchContext(layers, secondaryChecks, primaryHash, secondaryHash, outputMode, listener);
    }

    /** 构建 13 层过滤树：bits 从 12 递减到 0，每层按过滤强度排序后生成 CheckObject。 */
    private static Layer[] buildLayers(List<BlockFilter> primaryFilters) {
        Layer[] layers = new Layer[13];
        for (int bits = 12; bits >= 0; bits--) {
            List<FilterScore> scores = new ArrayList<>();
            for (BlockFilter f : primaryFilters) {
                double discarded = f.discardedSeeds(bits);
                if (discarded > 0.0) {
                    scores.add(new FilterScore(discarded, f));
                }
            }
            scores.sort((a, b) -> Double.compare(a.score, b.score));
            List<CheckObject> checks = new ArrayList<>(scores.size());
            for (FilterScore s : scores) {
                checks.add(s.filter.createCheck(bits));
            }
            layers[12 - bits] = new Layer(bits, checks);
        }
        return layers;
    }

    private static final class FilterScore {
        final double score;
        final BlockFilter filter;

        FilterScore(double score, BlockFilter filter) {
            this.score = score;
            this.filter = filter;
        }
    }

    /** 递归下降执行过滤树；index == layers.length-1 时转入交叉验证。 */
    private static void runChecks(SearchContext ctx, int index, long upperBits, SeedSink out) {
        Layer[] layers = ctx.layers;
        Layer layer = layers[index];
        long[] hashes = layer.posHash;
        long[] conditions = layer.condition;
        long[] offsets = layer.offset;
        int n = layer.count;
        for (int i = 0; i < n; i++) {
            long value = ((upperBits ^ hashes[i]) * JAVA_MULTIPLIER + offsets[i]) & MASK48;
            if (Long.compareUnsigned(value, conditions[i]) < 0) {
                return; // 该分支被剪掉
            }
        }
        if (index == layers.length - 1) {
            crossCompare(ctx, upperBits, out);
        } else {
            long split = layer.split;
            runChecks(ctx, index + 1, upperBits, out);
            runChecks(ctx, index + 1, upperBits + split, out);
        }
    }

    /** 用另一侧面的基岩数据做交叉验证，并回溯出结构种子 / 世界种子。 */
    private static void crossCompare(SearchContext ctx, long seed, SeedSink out) {
        for (long predecessor : reverseNextLong(seed)) {
            long bedrockSeed = predecessor ^ ctx.primaryHash;

            long secondarySeed = nextLong(bedrockSeed ^ ctx.secondaryHash);
            if (!passes(secondarySeed, ctx.secondaryChecks)) {
                continue;
            }

            for (long structureSeed : reverseNextLong(bedrockSeed)) {
                if (ctx.outputMode == OutputMode.WORLD_SEED) {
                    for (long prevSeed : reverseNextLong(structureSeed)) {
                        long worldSeed = nextLong(prevSeed);
                        out.add(worldSeed);
                        if (ctx.listener != null) {
                            ctx.listener.onSeed(worldSeed);
                        }
                    }
                } else {
                    out.add(structureSeed);
                    if (ctx.listener != null) {
                        ctx.listener.onSeed(structureSeed);
                    }
                }
            }
        }
    }

    private static boolean passes(long seed, List<CheckObject> checks) {
        for (CheckObject c : checks) {
            if (c.check(seed)) {
                return false;
            }
        }
        return true;
    }

    /** 单层过滤。为使 JIT 把热路径编译为扁平原始数组访问（避免对象指针追逐），拆成平行数组存储。 */
    private static final class Layer {
        final long[] posHash;
        final long[] condition;
        final long[] offset;
        final int count;
        final long split;

        Layer(int lowerBits, List<CheckObject> checks) {
            this.split = lowerBits > 0 ? (1L << (lowerBits - 1)) : 1L;
            int n = checks.size();
            this.count = n;
            this.posHash = new long[n];
            this.condition = new long[n];
            this.offset = new long[n];
            for (int i = 0; i < n; i++) {
                CheckObject c = checks.get(i);
                posHash[i] = c.posHash;
                condition[i] = c.condition;
                offset[i] = c.offset;
            }
        }
    }

    /** 线程内可复用的 long 收集器，避免热循环里反复装箱 / 建 List。 */
    private static final class SeedSink {
        long[] values = new long[32];
        int size;

        void add(long value) {
            if (size == values.length) {
                values = Arrays.copyOf(values, size << 1);
            }
            values[size++] = value;
        }

        void clear() {
            size = 0;
        }
    }

    // ======================================================================
    // 位置过滤与哈希（对应 Rust block_data.rs）
    // ======================================================================

    private static final class BlockFilter {
        final long posHash;
        final long lowerBound;
        final long upperBound;
        long possibleRange = MASK48;

        BlockFilter(BedrockPosition b, BedrockGeneration generation) {
            long[] bounds = bounds(b.y, b.type);
            this.lowerBound = bounds[0];
            this.upperBound = bounds[1];
            int y = b.y;
            if (generation == BedrockGeneration.PAPER_1_18) {
                y = y > 5 ? 122 : 0;
            }
            this.posHash = hashcode(b.x, y, b.z) ^ JAVA_MULTIPLIER;
        }

        long bound() {
            return upperBound - lowerBound;
        }

        CheckObject createCheck(int lowerBits) {
            long mask = (1L << lowerBits) - 1;
            checkWithBits(lowerBits);
            return CheckObject.create(posHash, lowerBound, upperBound, mask);
        }

        /** 该操作能过滤掉多少种子（估算）。 */
        double discardedSeeds(int lowerBits) {
            long mask = (1L << lowerBits) - 1;
            long bound = bound() + mask * JAVA_MULTIPLIER;
            double successChance = toDouble(bound) / toDouble(possibleRange);
            double failChance = 1.0 - successChance;
            if (failChance <= 0.0) {
                return 0.0;
            }
            return failChance * (double) (1L << lowerBits);
        }

        void checkWithBits(int lowerBits) {
            long mask = (1L << lowerBits) - 1;
            long jiggleRoom = mask * JAVA_MULTIPLIER;
            possibleRange = jiggleRoom + bound();
        }

        static long hashcode(int x, int y, int z) {
            long posHash = (long) (x * 3129871) ^ ((long) z * 116129781L) ^ (long) y;
            posHash = posHash * posHash * 42317861L + posHash * 11L;
            return posHash >>> 16;
        }

        static long[] bounds(int layer, BlockType blockType) {
            double lowerBound = 0.0;
            double upperBound = 1.0;
            if (layer > 5) {
                int l = layer - 122;
                double bound = (5 - l) / 5.0;
                if (blockType == BlockType.BEDROCK) {
                    lowerBound = bound;
                } else {
                    upperBound = bound;
                }
            } else {
                double bound = (5 - layer) / 5.0;
                if (blockType == BlockType.BEDROCK) {
                    upperBound = bound;
                } else {
                    lowerBound = bound;
                }
            }
            return new long[] {
                    (long) (lowerBound * (double) MASK48),
                    (long) (upperBound * (double) MASK48)
            };
        }
    }

    private static final class CheckObject {
        final long posHash;
        final long condition;
        final long offset;

        private CheckObject(long posHash, long condition, long offset) {
            this.posHash = posHash;
            this.condition = condition;
            this.offset = offset;
        }

        static CheckObject create(long posHash, long lowerBound, long upperBound, long lowerBitMask) {
            long offset = MASK48 - upperBound;
            long maskedHash = posHash & (MASK48 - lowerBitMask);
            long condition = lowerBound + offset - lowerBitMask * JAVA_MULTIPLIER;
            return new CheckObject(maskedHash, condition, offset);
        }

        /** @return true 表示该候选被过滤掉（不可能是目标）。按 u64 无符号比较。 */
        boolean check(long upperBits) {
            long value = ((upperBits ^ posHash) * JAVA_MULTIPLIER + offset) & MASK48;
            return Long.compareUnsigned(value, condition) < 0;
        }
    }

    private static long filterPower(List<BlockFilter> filters) {
        double product = 1.0;
        for (BlockFilter f : filters) {
            product *= (1.0 - f.discardedSeeds(0));
        }
        return (long) (product * (double) (1L << 48));
    }

    // ======================================================================
    // Java LCG / nextLong 及其逆向
    // ======================================================================

    /** 与 java.util.Random 完全一致的 48 位 LCG。 */
    private static final class JavaLCG {
        long seed;

        JavaLCG(long s) {
            this.seed = (s ^ JAVA_MULTIPLIER) & MASK48;
        }

        int next(int bits) {
            seed = (seed * JAVA_MULTIPLIER + JAVA_ADDEND) & MASK48;
            return (int) (seed >>> (48 - bits));
        }

        long nextLong() {
            int hi = next(32);
            int lo = next(32);
            return ((long) hi << 32) + (long) lo;
        }
    }

    /** 等价于 new java.util.Random(seed).nextLong()。 */
    public static long nextLong(long seed) {
        return new JavaLCG(seed).nextLong();
    }

    /**
     * 逆向 nextLong：给定 y，求所有可能的 p，使 nextLong(p) 的低 48 位等于 y 的低 48 位。
     * 移植自 Rust crate next_long_reverser 0.1.0 的 get_next_long。
     */
    private static List<Long> getNextLong(long structureSeed) {
        List<Long> res = new ArrayList<>(2);
        structureSeed &= MASK48;
        long lowerBits = structureSeed & 0xFFFFFFFFL;
        long upperBits = structureSeed >>> 32;
        if ((lowerBits & 0x8000_0000L) != 0) {
            upperBits += 1;
        }

        final int bitsOfDanger = 1;
        long lowMin = lowerBits << (16 - bitsOfDanger);
        long lowMax = ((lowerBits + 1) << (16 - bitsOfDanger)) - 1;
        long upperMin = ((upperBits << 16) - 107048004364969L) >> bitsOfDanger;

        long m1lv = floorDiv(lowMax * (-33441L) + upperMin * 17549L, 1L << (31 - bitsOfDanger)) + 1;
        long m2lv = floorDiv(lowMin * 46603L + upperMin * 39761L, 1L << (32 - bitsOfDanger)) + 1;

        for (int i = 0; i < 2; i++) {
            for (int j = 0; j < 2; j++) {
                long seed = (-39761L * (m1lv + i)) + (35098L * (m2lv + j));
                long probe = 46603L * (m1lv + i) + 66882L * (m2lv + j) + 107048004364969L;
                if ((probe >> 16) == upperBits && (seed >>> 16) == lowerBits) {
                    res.add((seed * 254681119335897L + 120305458776662L) & MASK48);
                }
            }
        }
        return res;
    }

    /** 等价于 Rust 的 reverse_next_long。 */
    private static List<Long> reverseNextLong(long seed) {
        List<Long> candidates = getNextLong(seed);
        for (int i = 0; i < candidates.size(); i++) {
            candidates.set(i, candidates.get(i) ^ JAVA_MULTIPLIER);
        }
        return candidates;
    }

    private static long floorDiv(long x, long y) {
        long r = x / y;
        if (((x ^ y) < 0) && (r * y != x)) {
            r -= 1;
        }
        return r;
    }

    // ======================================================================
    // 工具方法
    // ======================================================================

    private static List<BedrockPosition> validate(List<BedrockPosition> blocks) {
        List<BedrockPosition> valid = new ArrayList<>(blocks.size());
        for (BedrockPosition b : blocks) {
            if (b == null) {
                continue;
            }
            if (b.x < -30000000 || b.x > 30000000 || b.z < -30000000 || b.z > 30000000) {
                throw new IllegalArgumentException("x/z 必须在 [-30000000, 30000000] 内: " + b);
            }
            boolean okY = (b.y >= 1 && b.y <= 4) || (b.y >= 123 && b.y <= 126);
            if (!okY) {
                throw new IllegalArgumentException("y 必须位于 1..4（地板）或 123..126（顶棚）: " + b);
            }
            valid.add(b);
        }
        if (valid.isEmpty()) {
            throw new IllegalArgumentException("no valid bedrockPositions");
        }
        return valid;
    }

    /** 无符号 long -> double。 */
    private static double toDouble(long v) {
        if (v >= 0) {
            return (double) v;
        }
        return (double) (v & Long.MAX_VALUE) + 9.223372036854776E18;
    }

    // ======================================================================
    // 测试钩子（package-private，供同包测试使用）
    // ======================================================================

    /**
     * 仅对给定的单个 12 位对齐起点执行一次完整过滤树（与 Rust 的
     * {@code Layer::run_checks} 单次调用等价），主要用于自检测试。
     */
    static List<Long> crackFromUpperBits(List<BedrockPosition> bedrockPositions,
            BedrockGeneration generation,
            OutputMode outputMode,
            long upperBits) {
        SearchContext ctx = buildContext(validate(bedrockPositions), generation, outputMode, null);
        SeedSink sink = new SeedSink();
        runChecks(ctx, 0, upperBits, sink);
        List<Long> out = new ArrayList<>(sink.size);
        for (int i = 0; i < sink.size; i++) {
            out.add(sink.values[i]);
        }
        Set<Long> unique = new LinkedHashSet<>(out);
        List<Long> result = new ArrayList<>(unique);
        result.sort(Long::compareUnsigned);
        return result;
    }
}
