# Lighto 结构重构方案（可执行版 v2）

项目：`D:\ModDev\Lighto`，根包 `me.kall.lighto`，Forge 客户端 mod（1.20.1，Java 17，Mixin）。Embeddium / CheapLighting / Oculus / NarutoUI 都是**可选依赖**。

**目标**：整理包结构、拆分职责过重的类、理顺依赖方向。
**约束**：不改变可观察行为，除第 6 节明确列出的 3 处修正。

> 本版针对上一版做了三件事：修掉 `api`/`table` 的依赖死循环、把热路径上的接口调用改成静态快路径、把与"本机工作流"冲突的硬性要求（git 提交、IDE 重构、JUnit、联网）换成可执行的写法。

---

## 1. 执行规则（本机环境，必须遵守）

1. **不要动 git**。本机没有系统级 git，提交/推送由用户在 GitHub Desktop 完成。每个阶段结束时只保证工作区是"可单独提交"的干净状态，不执行 `git add/commit/push`。
2. **构建**：每阶段门禁用 `.\gradlew.bat compileJava --offline`；里程碑结束时用 `.\gradlew.bat build --offline`。离线失败才去掉 `--offline` 重试；若仍因网络失败，**停下来问用户**，不要自行开代理或改网络设置。
3. **不要运行 `runClient`**。需要进游戏验证时，构建、部署后让用户自己启动。
4. **部署**：`build` 通过后，把 `build/libs/lighto-<version>.jar` 覆盖到 `C:\Users\lenovo\AppData\Roaming\NarutoLauncher\instances\NarutoClient\minecraft\mods\`，不需要再征求同意。
5. **移动/重命名**：移动文件 + 全量改 import + 编译校验。不要用 `sed`/正则做全局类名替换；不要重排 import、不要格式化未改动的代码、不要改注释；被搬动的类保留原 Javadoc。
6. **代码风格**：新写/改动的代码遵守本机风格——方法签名、构造器参数、record 参数列表一律单行；只有一行内容的 `if` 不加大括号。
7. **不改**：算法、数值、队列处理顺序、锁语义、日志文案、语言文件 key、配置项名、JSON 格式、命令语法。
8. **不移动/不重命名**：`Lighto`（@Mod 入口）、`LightoClientSetup`（MOD 总线引导）、整个 `mixin.*`、`LightoMixinPlugin`。Mixin 类只允许改 import 和被调用的类名/方法名，不改注入点和注解。
9. **热路径**：`ColorLightEngine` 的 `processIncrease`/`processDecrease`、`ChromaSampler.fill`/`cornerPacked`、`Chroma` 的所有方法。不要**新增** `new`、lambda、接口/虚方法调用、装箱。`processIncrease` 里"一次 section 查找同时服务 meta 与 level 读取"的融合写法原样保留。
10. 遇到本文档没覆盖、或会改变行为的情况：**不要自作主张**，记入最后的"遗留问题"。

---

## 2. 目标包结构

```
me.kall.lighto
├─ Lighto                          // @Mod 入口，只做注册
├─ LightoClientSetup               // MOD 总线引导（配置事件、按键、reload listener、Embeddium 选项）
├─ api/
│   └─ LightoApi                   // 给其他 mod 的稳定接口（阶段 4 创建）
├─ config/
│   ├─ LightoConfig
│   └─ LightoSettings
├─ table/                          // 颜色表：数据、合并、持久化（不依赖渲染 / UI / 客户端运行时）
│   ├─ LightColorEntry
│   ├─ LightColorLayer
│   ├─ LightColorTable
│   ├─ LightColorPresets
│   ├─ LightColorReloadListener
│   ├─ LightColors                   // 阶段 4 由 ColorLightColors 拆分并改名
│   ├─ ColorSnapshot
│   ├─ ColorFormat
│   ├─ BlockIds
│   ├─ ColorTableMerger              // 阶段 4 拆分
│   └─ io/
│       ├─ LightColorJson
│       ├─ LightColorFiles
│       ├─ TagExpander
│       └─ PackExporter
├─ light/                          // 光场算法（不依赖渲染 / UI / 客户端运行时）
│   ├─ ColorChunk
│   ├─ ColorStorage
│   ├─ LightField
│   ├─ CellMeta
│   ├─ Propagator
│   ├─ FilterTint
│   ├─ Seeder
│   ├─ SectionBorders
│   └─ ColorLightEngine              // 阶段 3 拆分
├─ client/                         // 运行时编排：Forge 事件 → 引擎 → 网格重建
│   ├─ ClientEvents
│   ├─ ClientHooks
│   ├─ LightoRuntime
│   ├─ ChunkWorkQueue
│   ├─ MeshRebuilder
│   ├─ BlockRefresher
│   ├─ QuickColor
│   └─ LightoKeys
├─ render/                         // 只含 vanilla 路径与通用色度数学
│   ├─ Chroma, ChromaContext, ChromaSampler, ChromaVertexConsumer, ChromaView
│   └─ DynamicChroma               // 动态光源 SPI（阶段 5）
├─ mixin/                          // 保持现状，不动
├─ compat/
│   ├─ Integration
│   ├─ oculus/      (不动)
│   ├─ cheaplighting/
│   │   ├─ DynamicLights
│   │   └─ CheapLightingCompat     // 阶段 5 新增
│   └─ embeddium/  LightoEmbeddiumOptions, ChromaLightPipeline, ChromaQuad, EmbeddiumChromaSampler
├─ command/                        // 阶段 6 拆分
├─ edit/                           // 与 UI 无关的编辑逻辑
│   ├─ LightColorEditSession
│   ├─ EditHistory
│   ├─ LightColorRecord
│   ├─ LightColorRecordFactory     // 阶段 1 新增
│   ├─ SuggestedColors
│   └─ EditorState
└─ ui/                             // 只有这里允许 import NarutoUI / Modern UI
    ├─ editor/  LightColorEditor, Entry, FilterKind, Role, RowView
    ├─ quick/   LightoQuickPanel
    └─ widget/  BlockIconView, LightFalloffPreview, ConfirmButton
```

---

## 3. 依赖规则（重构后必须成立）

箭头表示"允许依赖"。没有列出的方向都**禁止**。

| 包 | 允许依赖 |
|---|---|
| 根包（`Lighto`、`LightoClientSetup`） | 所有包（仅这两个引导类） |
| `api` | `table` |
| `config` | 无（仅 Forge / vanilla） |
| `table` | 无 |
| `light` | `table` |
| `render` | `light`、`table`、`config` |
| `edit` | `table`、`light` |
| `client` | `light`、`table`、`render`、`config`、`edit`；仅 `QuickColor` 可引用 `ui`，且必须先检查 `ModList.get().isLoaded("narutoui")` |
| `compat.embeddium` | `render`、`light`、`table`、`config` |
| `compat.cheaplighting` | `render`、`light`、`table`、`config` |
| `mixin.*` | 以上所有，以及 `compat.*` 中与自己同名的子包；`mixin.vanilla` 可使用 `compat.oculus.OculusCompat` |
| `command` | `client`、`edit`、`table`、`light`、`ui`（须有 NarutoUI 检查） |
| `ui` | `edit`、`table`、`light`、`render` |

关键点：

- 核心包（`table` / `light` / `render` / `edit` / `client` / `config` / `api`）**不得** import `compat.*`、`mixin.*`、`ui`（上表明确例外除外）。
- **只有 `ui` 包可以出现 `icyllis.modernui` 与 `me.kall.narutoui` 类型。**
- `table` 不得 import `api`。API 表由 `api.LightoApi` 写入、`table.LightColors` 持有（见阶段 4a），方向是 `api → table`。
- 不允许包之间出现循环依赖。

---

## 4. 阶段

里程碑 A（阶段 1–3）只做"搬家 + 拆 god class"，完成即可构建部署一版；里程碑 B（阶段 4–7）再做查询层、渲染层和 UI 的细化。

### 阶段 0：基线

- `.\gradlew.bat compileJava --offline` 确认当前能通过。
- 用 `git status`（只读）确认工作区没有未提交改动；有就先让用户处理。
- 记录 `src/main/java` 下所有类名，作为阶段末尾核对"没有类丢失"的依据。

---

## 里程碑 A

### 阶段 1：搬包 + 倒转 6 处反向依赖

**1a. 搬包（只移动，不改代码）**

| 现有位置 | 目标位置 |
|---|---|
| `LightoConfig`, `LightoSettings` | `config` |
| `color.ColorChunk`, `color.ColorStorage`, `color.ColorLightEngine` | `light` |
| `color.ColorLightColors`, `color.LightColorEntry`, `color.LightColorLayer`, `color.LightColorTable`, `color.LightColorStore`, `color.LightColorPresets`, `color.LightColorReloadListener` | `table` |
| `LightoClient`, `LightoKeys` | `client` |
| `LightoCommand` | `command` |
| `editor.EditHistory`, `editor.EditorState`, `editor.LightColorEditSession`, `editor.LightColorRecord`, `editor.SuggestedColors` | `edit` |
| `editor.BlockIconView`, `editor.LightFalloffPreview` | `ui.widget` |
| `editor.LightColorEditor` | `ui.editor` |
| `editor.LightoQuickPanel` | `ui.quick` |
| `LightoClientSetup`, 全部 `mixin.*`, 全部 `compat.*`, 全部 `render.*` | 不动 |

搬完删除空的 `color`、`editor` 包。需要提升可见性的已知位置：`BlockIconView`（类、构造器、`hasIcon`、`setBlock` 改为 `public`）。

> 注意：`render.ChromaQuad`/`ChromaLightPipeline` 本阶段**不搬**，留到阶段 5 和 `ChromaSampler.fill` 一起搬，避免 `render → compat` 的中间态。

**1b. 倒转反向依赖**

1. **`LightColorTable.describe / describeAll / build / sourceOf` → `edit.LightColorRecordFactory`**
   搬成新类，`describe(Block)`、`describeAll()` 保持同名同签名；内部通过 `LightColorTable.base()`、`user()`、`merge`、`changedBlocks` 取数据，原来的 `EMPTY` 层改成 `new LightColorLayer()`。更新调用方：`LightColorEditor`、`LightoQuickPanel`、`LightoCommand.editSet`。
2. **`LightColorReloadListener` 依赖 `LightColorEditSession.active()`**
   在 `LightColorTable` 增加 `public static void setLiveUserSource(Supplier<LightColorLayer> source)` 与 `public static @Nullable LightColorLayer liveUserLayer()`。`LightColorEditSession` 在 `open()` 时注册（返回当前 `user.copy()`），在 `close()` / `closeActive()` 时清除。`LightColorReloadListener.apply` 改为：`liveUserLayer()` 不为 null 就用它，否则用 `data.user()`。
3. **`LightColorReloadListener` 调用 `LightoClient.onColorsReloaded()`**
   在 `LightColorTable` 增加 `addReloadedListener(Runnable)`，`apply` 末尾通知。由 `client.ClientHooks` 注册。
4. **`ColorLightEngine.clear()` 调用 `LightoClient.resetRefresh()`**
   删除引擎里这一行。在 `LightoClient` 中所有调用 `engine.clear()` 的位置（`onLevelUnload`、`applyEnabled`、`rescan`）紧接着显式调用 `resetRefresh()`，保持原有顺序与效果。
5. **`LightoSettings.refresh()` 调用 `LightoClient.onEnabledChanged()`**
   在 `LightoSettings` 增加 `addEnabledListener(Consumer<Boolean>)`，`refresh()` 在状态变化时通知。
6. **`LightColorEditSession.publish()` 调用 `LightoClient.refreshBlocks()`**
   在 `LightColorEditSession` 增加 `public static void setRefreshHook(Consumer<Collection<Block>> hook)`，`publish()` 通过 hook 触发；hook 默认为空操作。

**1c. 新增 `client.ClientHooks`**

提供 `register()`，把上面 3 个 hook（`addReloadedListener`、`addEnabledListener`、`setRefreshHook`）接到 `LightoClient` 现有方法上。在 `Lighto` 构造函数的 `Dist.CLIENT` 分支里**最先**调用它（要早于配置加载，保证 `ModConfigEvent.Loading` 触发的 `LightoSettings.refresh()` 能命中监听器）。

**完成标准**
- `compileJava --offline` 通过。
- `table`、`light`、`config` 三个包里没有任何对 `client`、`edit`、`ui`、`compat`、`render` 的 import（`light → table` 除外）。

---

### 阶段 2：拆分 `LightoClient`

把 `client.LightoClient` 拆成下列类，最后**删除 `LightoClient`**，所有调用方（mixin、command、edit、hook）直接改调新类。

| 旧成员 | 新归属 |
|---|---|
| `engine` 字段、`engine()`、`activeSections()`；`onLevelLoad` / `onLevelUnload` 的实际逻辑；`onEnabledChanged` / `applyEnabled`；`onTagsUpdated` 的逻辑；`rescan()`；`onBlockChanged()`；`onColorsReloaded()`；`dynamicLights()` | `LightoRuntime` |
| `SCAN_QUEUE` / `QUEUED_SCANS` / `PENDING_SCANS` / `REPAIR_QUEUE`、`scanChunk`、`drainWorldQueue`、`resetWorldQueue`、`onChunkLoad` / `onChunkUnload` 里对这些队列的操作、`pendingScans()`、`pendingRepairs()` | `ChunkWorkQueue` |
| `REBUILDS` / `PENDING` / `PENDING_CHROMA` / `PENDING_PREV`、`invalidate`、`markChanged`、`flushPending`、`enqueueDynamic`、`onLightUpdate`、`rebuildQueueSize()`、tick 里"`PENDING_PREV` 提升 + 按 `rebuildsPerTick` 限额重建"那一段 | `MeshRebuilder` |
| `PENDING_REFRESH` / `REFRESH_QUEUE` / `REFRESH_BATCH` / `SCANNED_POSITIONS` / `REFRESH_LOCK`、所有 `REFRESH_*` 常量、`scannedBlocks` / `scannedAt` / `scannedVersion`、`pendingScan` / `lastScanCount`、`WORLD_VERSION`、`refreshBatchSize`、`refreshBlocks`、`refreshNow`、`distanceSq`、`scanPositions`、`drainRefresh`、`flushRefresh`、`resetRefresh`、`onBlockChanged` 中"递增 `WORLD_VERSION`"的判断 | `BlockRefresher`（`REFRESH_LOCK` 的使用范围保持不变） |
| `quickTarget`、`openQuickPanel`、`onQuickKey` | `QuickColor` |
| 所有 `@SubscribeEvent` 方法（含 `registerCommands`） | `ClientEvents`（`@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = Lighto.MOD_ID)`）；方法体只做转发 |

**`WORLD_VERSION` 归属（上一版的缝，这里定死）**：归 `BlockRefresher`，提供 `static void bumpWorldVersion()`。`ChunkWorkQueue.onChunkLoad/onChunkUnload` 不再自己持有它，改为调用 `BlockRefresher.bumpWorldVersion()`；`onBlockChanged` 里的判断也留在 `BlockRefresher`。

**`TimeBudget`（降级为可选）**：上一版要求统一三个预算循环，风险大于收益。本版只建议在 `drainRefresh` 里用（它本来就是"每批之后检查一次"）；`drainWorldQueue` 保持原样 `do { ... } while (System.nanoTime() < deadline)`（至少处理一个，低预算不能饿死），不要改成统一抽象。`TimeBudget` 若实现，必须是无分配实现（一个 `long` 截止时间）。

**必须保持的顺序**

`onClientTick`（`phase == START`）：
1. `while (LightoKeys.QUICK_COLOR.consumeClick())` → `QuickColor.onKey()`
2. `engine == null` 则返回
3. `LightColorEditSession.tickActive()`
4. `!LightoSettings.enabled` 则返回
5. `ChunkWorkQueue.drain`
6. 动态光源脏 section → `MeshRebuilder.enqueueDynamic`
7. `BlockRefresher.drain(REFRESH_BUDGET_NANOS)`
8. `MeshRebuilder` 的 PENDING_PREV 提升与限额重建

`onLevelLoad`：新建引擎 → `ColorStorage.clear()` → 清重建集合 → `DynamicLights.reset()` → `resetRefresh()` → `resetWorldQueue()` → `LightColorEditSession.closeActive()`。
`onLevelUnload`：`closeActive()` → `engine.clear()` 并紧跟 `resetRefresh()`（阶段 1 已显式化）→ `engine = null` → 清重建集合 → `DynamicLights.reset()` → `resetWorldQueue()`。

每个新类各自提供 `reset()`，`LightoRuntime` 在上述位置依次调用，效果必须与原来完全一致。

**完成标准**
- `LightoClient` 已删除；没有任何类持有超过一个职责的"大杂烩"静态状态。
- `ClientEvents` 不含业务逻辑。
- `compileJava --offline` 通过。

---

### 阶段 3：拆分 `ColorLightEngine`（位于 `light` 包）

在 `light` 包内拆出以下类（全部 `final`，方法尽量 `final`/`static`）：

| 新类 | 内容 |
|---|---|
| `LightField` | 持有 `cachedKey` / `cachedChunk`；`chunk(long)`、`getPacked(...)` 两个重载、`setPacked(x,y,z,packed)`、`setPacked(chunk,sectionKey,index,packed)`（含 `count` 维护与脏标记）、`invalidateCache(key)`、`dirtySections`、`takeChanged()`、`clear()`。**整个引擎只能有这一个区块缓存实例。** |
| `CellMeta` | `meta(chunk,index,x,y,z)`、`computeMeta`、`invalidate(x,y,z)`、常量 `META_FILTER`。 |
| `Propagator` | `increases` / `decreases` / `decreaseLevels` 三个队列、`decreased` 列表、`processIncrease`、`processDecrease`，以及 `enqueueIncrease(long)`、`enqueueDecrease(long,int)`、`decreased()` 访问器。**两个循环体内容原样保留。** |
| `FilterTint` | 现有 `tint(r,g,b,filter)` 纯静态函数（含其 Javadoc）。 |
| `Seeder` | `seedRgb`（public static）、`seed`、`seedSection`、`reseedEmitters`。 |
| `SectionBorders` | `forEachFaceVoxel`、`VoxelVisitor` 接口。 |
| `ColorLightEngine` | 只保留编排：构造函数、`level()`、`onSectionLoaded`、`onColumnUnloaded`、`repairSection`、`onBlockChanged`、`recolorAll`、`enqueueNeighbourBorders`、`takeChanged`、`clear`。对外公共方法的名字和签名不变（`seedRgb` 除外，见下）。 |

**实现要点（避免上一版的隐患）**

- 每个类各自持有 `BlockPos.MutableBlockPos`，使用前必 `set`；**不要跨类共享 cursor**。`Propagator` 自己需要 cursor 做 `isLoaded` / `getBlockState`，不能借用 `CellMeta` 的。
- `ColorLightEngine` 里现有的 `visitor` 字段 lambda 保留为字段，不要改成每次 `forEachFaceVoxel` 现 new，避免修复波每帧分配。
- `Propagator` 的循环里不新增 `new`、lambda、接口调用；`SectionBorders` 的 `VoxelVisitor` 是既有设计，保留。
- `seedRgb` 移到 `Seeder.seedRgb` 是对外签名位置变化，`LightFalloffPreview` 同步更新；阶段总结里写明。

**完成标准**
- `compileJava --offline` 通过。
- `ColorLightEngine` 不再 import `client`（阶段 1 已处理）、不再有传播队列和 section 缓存字段。
- 阶段末尾列出每一处 `private` → 包私有 / `public` 的提升。

---

**里程碑 A 收尾**：`.\gradlew.bat build --offline` → 部署 jar 到 NarutoClient → 让用户进游戏做一次快速验证（进世界、`/lighto status`、放/破彩色光源、编辑器拖颜色）→ 用户确认后再进入里程碑 B。

---

## 里程碑 B

### 阶段 4：颜色表与查询层整理（`table` / `api`）

**4a. 拆分 `ColorLightColors`**

| 新类 | 内容 |
|---|---|
| `table.ColorSnapshot` | `record ColorSnapshot(Object2IntMap<Block> emitters, Object2IntMap<Block> filters, Object2FloatMap<Block> brightness)`，创建后只读。 |
| `table.LightColors`（原 `ColorLightColors` 的读侧） | **一个** `private static volatile ColorSnapshot snapshot`；`get`、`emitterColor`、`filterColor`、`brightness`、`isEmitterApiControlled`、`isFilterApiControlled`、`emitters()`、`filters()`、`brightness()`；`static void publish(ColorSnapshot)` 取代原来分三次写三个 volatile 的 `swap`。 |
| `api.LightoApi` | 原 `putEmitter` / `putFilter` 的**公开门面**。API 表**不在 api 包**：`LightColors` 内部持有两个 `volatile Object2IntMap<Block>`，`LightoApi.putEmitter` 委托 `LightColors.putApiEmitter(block, rgb)`，后者写时复制整表再发布。这样 `table` 不 import `api`，`api` 只依赖 `table`。 |
| `table.ColorFormat` | `NEUTRAL`、`parse(String)`、`format(int)` |
| `table.BlockIds` | `byId(String)`、`idOf(Block)` |

用全量 import 更新所有调用方。`LightColorTable.publish()` 改为构造 `ColorSnapshot` 并调用 `LightColors.publish`。

> 这是**唯一允许的并发语义修正**：三个字段从"分三次 volatile 写"变成"一次原子发布"。读写方看到的一定是同一代快照。

**4b. 拆分 `LightColorStore`**

| 新类 | 内容 |
|---|---|
| `table.io.LightColorJson` | `readInto`、`readMap`、`parseEntry`、`toJson`、`mapToJson`、`valueToJson` |
| `table.io.LightColorFiles` | `configPath`、`backupPath`、`read(Path)`、`read(InputStream)`、`write` |
| `table.io.TagExpander` | `TAG_CACHE`、`tagBlocks`、`invalidateTags` |
| `table.io.PackExporter` | `exportPack`、`PACK_NAME`、`PACK_FORMAT` |

删除原 `LightColorStore`，更新所有调用方（含 `LightColorReloadListener`、`LightColorEditSession`、`LightoCommand`）。

**4c. 拆分 `LightColorTable`**

把 `merge`、`applyTags`、`applyBlocks`、`changedBlocks` 及其辅助方法（`different`、`emitterRgb`、`filterRgb`、`brightness`）搬到 `table.ColorTableMerger`；`LightColorTable` 只保留层的持有（`base` / `user`）、`set*`、`reloadUser`、`saveUser`、`republish`、`publish` 和阶段 1 新增的 hook。`Merged` 记录搬到 `ColorTableMerger` 内。

**完成标准**：`compileJava --offline` 通过；没有任何地方再引用旧类名 `ColorLightColors`、`LightColorStore`。

> **4d（`Role` / `EntryMap` 泛型化）本版不做**。它把 8 个字段换成 4 个泛型实例，收益是少 4 个字段，风险是 `LightColorLayer` 的公开方法全部要重写委托。留到以后真有第三处需要复用再说。

---

### 阶段 5：`render` / `compat` 分离

**5a. 拆分 `ChromaSampler`**

- `ChromaSampler`（留在 `render`）只保留与 Sodium 无关的方法：`at(BlockAndTintGetter, BlockPos)`、`at(Entity, float)`、`at(BlockAndTintGetter, double, double, double)`、`at(BlockAndTintGetter,int,int,int)`。
- `fill` 与 `cornerPacked` 搬到 `compat.embeddium.EmbeddiumChromaSampler`，`ChromaLightPipeline` 改调它。
- 同时把 `render.ChromaQuad`、`render.ChromaLightPipeline` 搬到 `compat.embeddium`（`mixin.embeddium.QuadLightDataMixin` 只改 import）。
- 完成后：`render` 包以及所有 vanilla mixin 的类**不得出现**任何 `me.jellysquid` 类型（含方法签名）。

**5b. 动态光源 SPI（带静态快路径）**

在 `render` 新增：

```java
public final class DynamicChroma {
    public interface Source {
        int sample(double x, double y, double z, int packed);
        void drainDirty(LongConsumer sink);
        void clear();
        void reset();
        int count();
    }
    // static volatile Source source = NOOP（sample 原样返回 packed，其余空操作）
    // static void register(Source s)
    // static Source get()
    // static boolean present()  // source != NOOP
    // static int sample(double x, double y, double z, int packed)  // present() ? source.sample(...) : packed
}
```

- `DynamicLights` 实现该接口（保留现有 `publish(...)` 给 `CheapLightingMixin` 直接调用）。
- 新增 `compat.cheaplighting.CheapLightingCompat.register()`，在 `Lighto` 构造函数中仅当 `Integration.CHEAP_LIGHTING` 为真时调用。
- `EmbeddiumChromaSampler`、`LightoRuntime`、`MeshRebuilder`、`LightoCommand` 里原来对 `DynamicLights` 的直接引用，全部改为 `DynamicChroma`。
- **热路径写法**：`EmbeddiumChromaSampler` 里把 `packed = DynamicLights.sample(x, y, z, packed);` 改成 `if (DynamicChroma.present()) packed = DynamicChroma.sample(x, y, z, packed);`。无 CheapLighting 时连接口调用都不发生，和原来完全一致，也不违反规则 9。
- 无 CheapLighting 时的行为必须与原来一致（`sample` 原样返回，`count()` 为 0）。

**5c（可选，默认不做）**：拆 `DynamicLights` 成 `DynamicLightSnapshot` / `DynamicLightMath`。收益低，等 5b 稳定后再说。

**完成标准**：`compileJava --offline` 通过；`render` 与核心包里没有 `compat.*` 的 import（根包引导类、`Integration`、mixin 除外）。

---

### 阶段 6：命令与 UI 拆分

**6a. `LightoCommand`**

`command` 包内拆为：`LightoCommand`（只做根节点注册并把各子命令挂上）、`StatusCommand`、`ColorsCommands`（`reload` / `refresh` / `rescan` / `colors reload`）、`PresetCommands`、`EditCommands`、`UiCommands`（`quick` / `editor`，保留 NarutoUI 检查）、`LightVerifier`（原 `verify` 与 `index`）。命令语法、权限、输出文案**完全不变**。

**6b. UI 低风险搬运**

1. `ui.widget.ColorPresets`：统一 `LightColorEditor` 与 `LightoQuickPanel` 两处重复的 `PRESETS` 常量。
2. `ui.widget.ConfirmButton`：把 `LightColorEditor.confirmButton` 及其 `confirmAction` / `confirmAt` 状态机抽出来。
3. 把 `LightColorEditor` 里的 `RowView`、`Entry`、`FilterKind`、`Role` 移成 `ui.editor` 同包独立文件（`RowView extends LinearLayout`，必须留在 `ui`）。

**6b-3（可选，单独做，会改行为）**：抽 `ui.widget.ColorEditPanel` 供编辑器和快捷面板共用。两处对 spread 的处理有一个差异：快捷面板在没有用户 emitter 条目时先创建条目再设 spread（`LightoQuickPanel` 里 `session.layer().emitters().containsKey` 那段），编辑器没有。**如果做，就统一成快捷面板的做法，并在阶段总结里明确写出这处行为变化；不做也不影响重构目标。**

**6b-4（本版不做）**：`EditorModel` 抽取。`query`/`filterKind`/`namespace`/`selectedBlock`/`role`/`visible` 与视图方法咬得太紧，硬抽大概率顺手改行为。留作以后编辑体验改版时一起做。

**完成标准**：`compileJava --offline` 通过；`LightColorEditor` 与 `LightoQuickPanel` 中不再有重复的 picker / spread / filter 构建代码（仅当 6b-3 做了才要求）。

---

### 阶段 7：防回退检查与命名

1. **架构检查用脚本，不引入 JUnit**。项目没有 `src/test`，Loom 下加测试源集要动构建和联网。改成在 `scripts/` 下放一个 `check_imports.py`（按本机规则，脚本放当前工作区的 `scripts` 文件夹），扫描 `src/main/java` 的 import 并断言第 3 节规则，输出违规清单，非零退出即失败。覆盖：
   - `table`、`light`、`config` 不依赖 `client`、`edit`、`ui`、`render`、`compat`、`mixin`（`light → table` 例外）
   - `table` 不 import `api`
   - 除 `ui` 外没有任何包 import `icyllis.modernui` 或 `me.kall.narutoui`
   - 核心包不 import `me.jellysquid`、`com.misanthropy`、`net.irisshaders`
   - 包之间无环
2. **命名只列建议，不批量改名**：`ColorLight*`、`LightColor*`、`Chroma*` 仍有混用。按约定检查是否还有明显不一致，有就只写进总结，不擅自重命名：
   - "Table / Layer / Entry" 指配置数据
   - "Field / Chunk / Storage / Engine" 指传播出的光场
   - "Chroma" 指渲染时的色度采样与混合
3. **基准文件修正**：`docs/bench/LightoBench.java` 的 `equivalence()` 里，decrease 比较前面多了一段标着 `"increase mismatch"` 的重复循环，会导致 mismatch 被重复计数。删除那段重复循环（保留标着 `"decrease mismatch"` 的那一段）。这是对基准文件的修正，不属于主工程。

---

## 5. 与原方案的关键差异

| 原方案 | 本版 | 原因 |
|---|---|---|
| `LightoClientSetup` 搬到 `client` | 留在根包 | `client → compat` 被依赖表禁止，而它要注册 `LightoEmbeddiumOptions`；根包引导类才是正确归属 |
| `render.ChromaQuad`/`ChromaLightPipeline` 阶段 1 搬 | 阶段 5 和 `ChromaSampler.fill` 一起搬 | 避免 `render → compat` 中间态 |
| `api` 无依赖行、`table` 读 API 表 | `api → table`，API 表由 `LightColors` 持有 | 修掉依赖死循环 |
| `DynamicChroma` 直接接口调用 | 静态 `present()` 快路径 | 不违反热路径规则 |
| `TimeBudget` 统一三个预算循环 | 只在 `drainRefresh` 用，`drainWorldQueue` 保持 do-while | 避免低预算饿死 |
| 阶段 7 加 JUnit 架构测试 | `scripts/check_imports.py` | 项目无测试源集，加 JUnit 要联网动构建 |
| 每阶段 `git commit` | 不碰 git，由用户提交 | 本机无系统 git |
| 每阶段 `gradlew build` | 门禁 `compileJava --offline`，里程碑收尾才 `build` | 更快，且遵守离线优先 |
| 4d / 6b-4 作为阶段内容 | 移入"不做/以后" | 收益低、风险高 |

---

## 6. 允许的行为变化（仅此 3 处）

1. **`LightColors` 原子快照发布**（阶段 4a）：三个字段从分三次 volatile 写变成一次发布，修复读写方可能看到"新 emitter + 旧 filter"的短暂不一致。
2. **`LightoApi` 表改写时复制**（阶段 4a）：API 注册表从普通 map 改成写时复制 + volatile，保证网格线程读取安全。初始化阶段写入，之后只读，外部行为不变。
3. **`ColorEditPanel` 的 spread 统一**（阶段 6b-3，**可选**）：若执行，统一采用快捷面板"先建条目再设 spread"的做法。

除此之外不得有可观察行为变化。

---

## 7. 收尾：构建、部署、版本、验证

1. **构建**：`.\gradlew.bat build --offline`。失败先修到通过；离线失败去掉 `--offline` 重试，网络仍失败就停下来问用户。
2. **部署**：把 `build/libs/lighto-<version>.jar` 覆盖到 `C:\Users\lenovo\AppData\Roaming\NarutoLauncher\instances\NarutoClient\minecraft\mods\`。
3. **版本与 changelog**（Lighto 是已发布 mod，CurseForge `project_id=1839520`）：bump `gradle.properties` 的 `mod_version`（重构用 patch，如 `1.1.0 → 1.1.1`），在 `CHANGELOG.md` 写一条重构说明。版本号由用户最终确认。
4. **请用户进游戏手动验证**（代理不运行 `runClient`）：
   - 进入世界，`/lighto status` 数值正常
   - 放置、破坏彩色光源，颜色正常更新
   - 在编辑器里拖动颜色与 spread，光照实时变化；再执行 `/lighto verify 16`，应报告完全匹配
   - 打开快捷面板（对准方块）与完整编辑器，撤销 / 重做 / 重置 / 导出正常
   - 在**未安装** Embeddium、未安装 CheapLighting、未安装 NarutoUI 的组合下各启动一次，确认不崩溃
5. **最终汇报**：
   - 每个阶段的完成状态与构建结果
   - 被提升可见性的成员清单（`private` / 包私有 → `public`）
   - 实际发生的行为变化（应只有第 6 节中的项）
   - 遗留问题 / 未执行的可选项（4d、5c、6b-3、6b-4）
   - `scripts/check_imports.py` 的运行结果
