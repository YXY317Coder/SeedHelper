---
AIGC:
    Label: "1"
    ContentProducer: 001191440300708461136T1XGW3
    ProduceID: 4b5ce73a60fd0a3f231f205ca6bfb5cb_af61231addbd11f19232525400248c00
    ReservedCode1: dmPoy6dO8gxirlD4pajhBwqkduU+D5i+w/VFL/0aRyMeBPXvvGF7Gp+OXNSOOUEyhjdz4tGW9fYK2pD6orPfeM7rAuno3D2Hb5qoWDcSu3pYJYTwkFVEBREWqWVcqoUzNJwsLc6REtswCcaMxCN/HVImIOJrlpwHgwvMeYuC/jyI4vYh2JHusa10nII=
    ContentPropagator: 001191440300708461136T1XGW3
    PropagateID: 4b5ce73a60fd0a3f231f205ca6bfb5cb_af61231addbd11f19232525400248c00
    ReservedCode2: dmPoy6dO8gxirlD4pajhBwqkduU+D5i+w/VFL/0aRyMeBPXvvGF7Gp+OXNSOOUEyhjdz4tGW9fYK2pD6orPfeM7rAuno3D2Hb5qoWDcSu3pYJYTwkFVEBREWqWVcqoUzNJwsLc6REtswCcaMxCN/HVImIOJrlpwHgwvMeYuC/jyI4vYh2JHusa10nII=
---

# SeedHelper（Forge 1.18.2 · 仅客户端）

从 MC 26.2 版本模组的「下界基岩破种」功能迁移而来，**整套逻辑只在本机客户端运行**：
服务端不需要安装本模组，进别人的服（含纯原版服）也能用。

## 构建

- 必须 JDK 17（1.18.2 / ForgeGradle 5.1 不支持更高版本编译）
- 本机 JDK 17 路径已写在 `gradle.properties` 的 `org.gradle.java.home`，换机器时改这一行
- 命令：`gradlew.bat build`
- 产物：`build/libs/seedhelp-1.0.0.jar`（reobf 后的正式版，直接丢进 `mods/`）

## 使用

1. 把 `seedhelp-1.0.0.jar` 放进客户端 `mods/`
2. 进入任意服务器的**下界**，站到基岩地板（y=1~4）或顶棚（y=123~126）附近
3. 聊天框输入：

```
/seedhelp crack            # 默认范围 16，原版/Spigot 规则
/seedhelp crack 24         # 扩大采样范围（8~32），命中率更高但更慢
/seedhelp crack 16 paper   # 服务端是 Paper 1.19.2-213 之前的版本时用这个
```

4. 点击绿色种子可复制到剪贴板

## 实现要点

| 项 | 26.2 原版（服务端） | 本工程（1.18.2 客户端） |
| --- | --- | --- |
| 取方块 | `ServerLevel` + `isLoaded` | `ClientLevel` + `hasChunkAt`，只读已加载区块 |
| 玩家 | `ServerPlayer` | `LocalPlayer` |
| 触发 | Brigadier 注册命令 | 同样 Brigadier 注册：`RegisterClientCommandsEvent` + 客户端 dispatcher（`ClientCommandHandler`），命令只在客户端存在，发送时被本地执行、不会发到服务器 |
| 回显 | `sendSystemMessage` | `displayClientMessage` |
| 文本 | `Component.literal` | `TextComponent`（1.18.2 无 `Component.literal`） |
| 线程调度 | `server.execute` | `Minecraft.execute` |
| 破种算法 | `CrackSource` | 原样搬运，未改动；纯 JDK，无 MC 依赖 |

## 服务端安全性

- `META-INF/mods.toml` 中 `displayTest="IGNORE_SERVER_VERSION"`：客户端装着也能进无模组服务器，不做版本校验
- 命令注册类 `SeedHelpCommands` 带 `@Mod.EventBusSubscriber(value = Dist.CLIENT, bus = FORGE)`：即使有人把 jar 误装到服务端，该客户端专属类也不会被加载
- Tab 补全：`ClientPacketListener` 会把客户端命令与服务端命令合并进补全列表，因此 `/seedhelp` 会出现在 Tab 候选里
- 主类 `SeedHelpMod` 不引用任何 `net.minecraft.client` 类，服务端加载不报 `NoClassDefFoundError`

## 已知限制

- 只能读到客户端已加载的区块；采样范围超过视野半径的部分会被自动跳过
- 基岩点超过 64 个会均匀抽稀，范围越大精度略降、耗时线性上涨
- 破解是 CPU 密集任务（线程数 = 核心数 - 2），单人挂机时会让客户端掉帧
*（内容由AI生成，仅供参考）*
