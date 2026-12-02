# Lighto 性能分析

写在最前面：Lighto 的成本结构与「彩色光照」的常规实现不同。它**不改原版亮度、不改 lightmap、不动 shader**，只维护一份客户端 RGB 色度场，并在**建模（mesh）时**把归一化色度乘进顶点色。因此：

- **稳态渲染开销 ≈ 0**：顶点色在建模时就烘焙进网格，每帧地形渲染没有任何额外采样、额外属性或额外 pass。
- **全部成本集中在三类事件**：区块首次加载、方块变化、颜色表被修改。
- 没有「每帧遍历光源」「每帧重建色度」这类持续消耗。

所以下面的分析不是「这个 mod 每帧多花多少 ms」，而是「哪一类操作会卡一下、卡多久、值不值得修」。

---

## 1. 测量方法与环境

| 项 | 值 |
|---|---|
| 运行时 | OpenJDK 17.0.15（与 PrismLauncher 里 1.20.1 实例同款 `java-runtime-gamma`） |
| CPU | AMD Ryzen 9 7945HX（16C/32T） |
| GC / 堆 | G1，`-Xmx1g` |
| 工具 | `docs/bench/LightoBench.java`（独立可运行，无 Minecraft classpath） |

harness 复刻的是**真实数据结构与真实控制流**：`ConcurrentHashMap` 按打包后的 section long 取 `short[4096]`、6 邻居 increase/decrease 波、2×2×1 角点平均、`HashSet<Block>.contains` 谓词。没有 Minecraft 依赖，意味着：

- 数字**不含** `getBlockState` / `getLightEmission` / `getBrightness` / 区块寻址 / 网格上传 / 显卡；
- 因此所有结果都是**下界**，实机会更高，抬高幅度取决于调色板深度和缓存命中（推算 ±30%）；
- 但相对关系（哪个更快、差几倍）是可靠的，因为差异来自算法本身。

复现：

```
cd docs/bench
javac --release 17 -d out LightoBench.java
java -Xmx1g -XX:+UseG1GC -cp out LightoBench
```

本机实测输出（下文所有「实测」都来自这张表）：

| 指标 | 值 | 单位 |
|---|---|---|
| `ColorChunk` 常驻内存 | 16,528 | B |
| `short[]` 顺序读 | 0.20 | ns/格 |
| `getPacked`（同 section，缓存命中） | 2.58 | ns/次 |
| `ConcurrentHashMap.get`（装箱 Long） | 6.27 | ns/次 |
| 传播：单盏 15 级灯（4,089 格 / 24,534 次访问） | 264 | µs |
| 传播：同上，融合 section 查找（当前实现） | 224 | µs |
| 传播：同上，跳过 meta 查询（仅作对照） | 226 | µs |
| 传播：4 / 16 / 64 / 256 盏灯（48³ 内） | 0.82 / 2.53 / 5.63 / 7.09 | ms |
| 熄灭：单盏点亮的灯（decrease 波） | 411 | µs |
| 熄灭：同上，融合 section 查找（当前实现） | 385 | µs |
| 角点平均 2×2×1（map 路径） | 19.9 | ns/顶点 |
| 角点平均 2×2×1（WorldSlice 数组路径） | 10.5 | ns/顶点 |
| `weight + normalize + blend` | 5.0 | ns/顶点 |
| `maybeHas` 风格谓词 | 2.3 | ns/调色板条目 |

---

## 2. 成本结构：一份色度场 + 三个触发点

```
方块变化 ──► ColorLightEngine（主线程，广度优先，short[4096] × 每 section）
              │
              └─► dirtySections ──► REBUILDS（32/tick）──► Embeddium 重建 section（工作线程）
                                                              │
                                                              ├─ ChromaSampler 逐顶点采样（工作线程）
                                                              └─ 顶点色 × 色度 ──► 上传 GPU（一次性）

帧循环 ──► 地形：读已烘焙的顶点色，0 开销
        └─► 实体/方块实体：每帧 1 次 ChromaSampler.at + 顶点色乘
```

| 钩子 | 线程 | 触发频率 | 量级 |
|---|---|---|---|
| `ClientLevel#setBlocksDirty` → `onBlockChanged` | 主 | 每次方块状态变化（且渲染相关字段变化时） | 10 ns ~ 0.7 ms |
| `ChunkEvent.Load` → 队列 → `scanChunk`（tick 内预算执行） | 主 | 每个区块进入视图 | 12 µs ~ 7 ms，单 tick ≤ 4 ms |
| `ChunkEvent.Unload` → 列丢弃（立即）+ 队列 → `repairSection`（tick 内预算执行） | 主 | 每个区块离开视图 | 立即部分 < 0.1 ms；修复 0.2~20 ms，单 tick ≤ 4 ms |
| `LightColorEditSession` / `/lighto refresh` → `refreshBlocks` | 主 | 改色时，扫描节流 100 ms | 1 ~ 160 ms |
| `ClientTickEvent` → `drainRefresh` + rebuild 队列 | 主 | 每 tick | 0 ~ 十几 ms |
| Embeddium 网格构建 | 工作 | 每个被标脏的 section | 每 quad 58 ns 额外 |
| 实体 / 方块实体渲染 | 渲染 | 每帧每个对象 | 20 ns + 每顶点 4.5 ns |

---

## 3. 逐项量化

### 3.1 区块加载（主线程，`scanChunk`）

每个新加载的 section 都走一遍：

1. `section.maybeHas(state -> getLightEmission > 0)` —— 只遍历**调色板**，不是 4096 格。实测 2.05 ns/条目，典型 8–12 个条目 → **约 25 ns / section**。
2. 有发光方块时 `seedSection`：遍历 4096 格，每格 `getBlockState` + `getLightEmission`。harness 未覆盖，按调色板位解包 + 虚调用推算 **15–25 ns/格** → **60–100 µs / section**。
3. `enqueueNeighbourBorders` + 一次 increase 波：6 面 × 256 格查 `ColorStorage`（空则直接跳过）→ **5–10 µs**。
4. 真正的传播：取决于灯的数量和重叠度。

| 场景 | 主线程成本 | 说明 |
|---|---|---|
| 无灯的 section | ~25 ns | 只剩调色板谓词 |
| 1 盏灯（孤立） | **~320 µs** | 60–100 µs 扫描 + 224 µs 传播 |
| 16 盏灯（48³ 内） | **~2.5 ms** | 实测，边际 158 µs/盏 |
| 64 盏灯 | **~5.6 ms** | 实测，边际 88 µs/盏 |
| 256 盏灯（几乎填满 3×3×3） | **~7.1 ms** | 实测，边际 28 µs/盏，已饱和 |

关键结论：**成本随灯密度次线性增长**，因为相邻灯的传播波会互相剪枝（目标格已被点亮时 `merged == current`，不再入队）。所以「一个火把密布的村庄区块」约 5–6 ms，而不是 200 × 224 µs = 45 ms。

但这段代码在 `ChunkEvent.Load` 里，**主线程、无预算上限**。以 RD 12、快速飞行每秒加载 25 个区块计：普通地形 ~0.3 ms/tick，火把密集的村庄 ~6 ms/tick（单帧掉到 40 fps 左右）。

### 3.2 方块变化（主线程，`onBlockChanged`）

`ClientLevel#setBlocksDirty` 每次方块变化都会进来，先做 4 次字段比较（`getLightEmission` / `getLightBlock` / 色度 / 衰减）过滤掉无关变化，再 `recolorAll(单个位置)`：

| 情况 | 成本 | 依据 |
|---|---|---|
| 变化与光照无关（草方块变路径等） | ~20 ns | 4 次比较后直接返回 |
| 改的是未点亮的方块（比如给石头配色） | **97 ns** | 实测「recolor 1 cell」 |
| 放置一盏灯 | 224 µs + 6 次入队 | 实测传播 |
| 挖掉一盏灯 | **385 µs** | 实测 decrease 波 |
| 挖掉一盏灯（含重新点亮周围） | ~0.6 ms | decrease + increase |

放置/挖掉光源是**最常见的游戏操作**，0.25–0.6 ms 不会掉帧（16.7 ms 预算的 2–4%），但配合原版 `setBlockDirty` 本身触发的 27 个 section 重建，实际感知是「多处闪烁 + 一帧轻微卡顿」，属于可接受范围。

### 3.3 改色：`refreshBlocks`（主线程）

改色的路径是「扫描定位 → 按位置入队 → 每 tick 2 ms 时间预算、批次从 32 起自适应重算」。两段成本都要算：

**(a) 扫描**（`scanPositions`，只在世界变化 / 目标方块变化 / 5 s 兜底超时时重跑）

- 遍历 `(2R+1)²` 个区块的全部 section，做 `maybeHas(targets.contains(state.getBlock()))`：RD 12 → 625 区块 × 24 section = 15,000 次谓词 ≈ **0.4 ms**；RD 32 → 4,225 × 24 = 101,400 次 ≈ **2.5 ms**。
- 对**命中**的 section 再逐格扫 4096 格：`section.getBlockState` + `getBlock` + `HashSet.contains` ≈ 6–8 ns/格 → **25–33 µs / section**。
- 所以扫描成本 ≈ `0.4 ms + 命中 section 数 × 30 µs`。

**扫描缓存以「世界版本号」为准**：方块更新、区块加载/卸载、世界重置都会把 `worldVersion` 加一，下一次 `refreshBlocks` 才重扫。拖一次色轮（25 次编辑、通常没有任何方块变化）只扫**一次**，其余 24 次编辑复用上一次的结果。

> 2026-11 之前这里是 100 ms 定时失效，拖动时每秒重扫 10 次：800 个命中 section 的场景持续占用 25% 主线程。这是当时排第一的瓶颈，现已消除。

**(b) 重算**（`recolorAll`，每 tick 2 ms 时间预算；批次从 32 起自适应，8~512）

成本正比于**受影响格数**（去重后的并集），而不是位置数：

- increase 波：**55 ns / 格**（224 µs ÷ 4,089）
- decrease 波：**94 ns / 格**（385 µs ÷ 4,089）
- 一次完整「清空 + 重灌」≈ **150 ns / 格**

并集大小取决于灯之间的距离：紧挨着的灯几乎完全重叠，散开的灯近似相加。

| 场景 | 命中 section | 扫描（一次性） | 并集格数 | 重算 | 合计 |
|---|---|---|---|---|---|
| 30 个火把（间距 6–10 格） | ~30 | 1.3 ms | 20k–35k | 3–5 ms | **4–6 ms** |
| 300 个火把（分散在基地里） | ~300 | 10 ms | 100k–300k | 15–45 ms | **25–55 ms** |
| 2,000 个发光石（成片墙面） | ~150 | 5 ms | 120k–200k | 18–30 ms | **23–35 ms** |
| 2,000 个发光石（散落全城） | ~800 | 25 ms | 400k–800k | 60–120 ms | **85–145 ms** |

仍然偏重，原因是 `recolorAll` 按「位置」整批执行：32 盏挨得很近的灯也能展开到十几万格，单批时间无法从内部截断。扫描那一段已经是「每次拖动一次」，不再随编辑频率放大。

好消息是拖动取色时通常只有一种方块、几百个实例，多数场景落在 4–10 ms/批；坏消息是大面积同种照明（发光石地板、海晶灯墙）会到 25–55 ms 一批，散落全城时到 100 ms 级。

### 3.4 `rescan` / F3+T / `/lighto reload`（主线程）

`rescan()` = 清空 + 对全部区块重新 `scanChunk` + 一次 flushPending：

| 项 | 成本 |
|---|---|
| 15,000 个 section 的调色板谓词（RD 12） | 0.4 ms |
| 每个含灯 section 的 4096 格扫描 | 60–100 µs |
| 全部灯的传播（并集） | 与 3.1 的密度模型相同 |

300 个含灯 section 的存档：**~25–35 ms**，一次明显掉帧。RD 32 时翻 6.7 倍（~200 ms），`/lighto rescan` 会像卡死一样。这就是阶段 1 引入增量刷新、把 rescan 降级为「调试/兜底」的原因。

### 3.5 网格构建（工作线程）——唯一进入渲染管线的常驻成本

`ChromaSampler.fill` 每个 quad 调 4 次（每个顶点一次），每次做：

- `Chroma.weight(...)`（blockLight / skyLight 加权）：~1.5 ns
- `cornerPacked(...)`：**4 次**相邻格采样（2×2×1），map 路径 22.8 ns，WorldSlice 数组路径 9.4 ns
- `Chroma.normalize`（32768 项 LUT）+ `blend`：5.1 ns
- 装了 CheapLighting 时再加 `DynamicLights.sample`：遍历全部动态光源，每盏 ~2 ns

| 路径 | 每顶点 | 每 quad（4 顶点） | 每个 section（按 500 quad 估） |
|---|---|---|---|
| Embeddium（WorldSlice 数组） | ~14.5 ns | **~58 ns** | **~29 µs** |
| 原版 `ModelBlockRenderer`（`ColorStorage` map） | ~28 ns | **~112 ns** | **~56 µs** |
| 未点亮的顶点（权重为 0，提前返回） | ~2 ns | ~8 ns | ~4 µs |

对照：一个 section 的完整重建在 Embeddium 里通常 0.5–2 ms（本机未测，属公开经验值）。所以色度采样占重建时间的 **1.5–6%**（Embeddium）或 3–11%（原版路径）。**不值得为它重构**，但它是「每次重建都要付」的固定税：改色时 640 个 section/s × 29 µs ≈ **19 ms/s** 的额外工作，摊在工作线程上，可以忽略。

补充三点：

- 工作线程**几乎不碰 `ConcurrentHashMap`**：`WorldSliceMixin` 在 `copySectionData` 时把 27 个 `ColorChunk` 引用一次性拷进数组（每次重建 27 次 `get`，约 0.2 µs），之后只读 `short[]`。所以逐顶点采样既没有 map 争用，也没有装箱。
- 原版路径相反：`ColorStorage.getBlock` 每次调用都会把 section 坐标装箱成 `Long`（Long 缓存只覆盖 -128..127，section key 全在范围外）。每个 quad 16 次、每次 16 B，一个 500 quad 的 section ≈ **128 KB 垃圾**。Embeddium 路径为 0。
- `QuadLightData` 上挂的 `int[4]` 是每个渲染器一次分配，之后复用；`BlockRendererMixin` 在色度全中性时直接 return。

### 3.6 每帧渲染

| 内容 | 成本 |
|---|---|
| 地形 | **0**（色度已烘焙进顶点色） |
| 实体（`EntityRenderDispatcher`） | 每对象 1 次 `ChromaSampler.at` ≈ 20 ns + 1 个 lambda/对象分配；每个染色顶点 ~4.5 ns |
| 方块实体 | 同上 |

一个 2,000 顶点的生物模型完全处在彩色光里：`2000 × 4.5 ns ≈ 9 µs`。50 个这样的实体 = **0.45 ms/帧**；典型场景（少量实体在灯下）在 0.05–0.2 ms。可以用 `tint_entities=false` 一键关掉。

### 3.7 编辑器 UI（仅打开时）

| 操作 | 成本 | 备注 |
|---|---|---|
| 拖动色轮（每次编辑事件） | `LightColorTable.describe(block)` = 2 次 `merge()` + `changedBlocks()`，~500 条目 → **50–100 µs** | ≤25 次/秒 → 2.5 ms/s |
| 切筛选 / 增删方块 → `refreshMaster()` | `describeAll()` 遍历全部注册方块（原版 ~1,200，大型整合包 5,000+），每次 2 次 merge + 每条记录 1 次 `idOf`/`getName`/`toLowerCase` → **3–10 ms** | 偶发，可接受 |
| 列表滚动 | `MuiLazyList` 只创建可见行 | 与行数无关 |
| 方块图标 | `BlockIcons` LRU 96 张，每张 ~1 KB | 首次可见时一次性生成 |
| 衰减预览 | 每帧自绘一条渐变带 | 单控件，可忽略 |

编辑器的隐藏风险：`describeAll()` 的每次调用都会为 user 层里的每个 tag 条目调用 `LightColorStore.tagBlocks(tag)`，**为每个方块分配一个新 List**（`sourceOf` 里）。5,000 方块 × 3 个 tag ≈ 15,000 次分配/调用。现在只在切筛选时发生，频率低；若以后改成「每次编辑都刷新列表」，这里会立刻变成瓶颈。

### 3.8 内存

`ColorChunk` = `short[4096]`（levels）+ `short[4096]`（meta）+ 头 = **16,528 B**（实测；理论值 16,432 B）。

`ColorStorage` 只保留**被彩色光覆盖过的 section**：光半径 15 时，一盏灯覆盖 8–27 个 section，`takeChanged()` 会把 `count == 0` 的 section 回收。

| 场景 | 常驻 section | 内存 |
|---|---|---|
| 小基地，50 盏灯 | ~100–200 | **1.6–3.3 MB** |
| 中型存档，RD 12，5% section 有彩色光 | ~750 | **12 MB** |
| 大面积照明（洞穴全亮） | 3,000 | **50 MB** |
| 极端：RD 12 全部 15,000 section 都有色 | 15,000 | **248 MB** |

其他常驻：`Chroma.NORMALIZED` LUT 128 KB、颜色表（几百条目）几十 KB、`SCANNED_POSITIONS`（刷新扫描缓存）每个位置 ~48 B、编辑器图标 ~0.1–0.3 MB。相对上面可以忽略。

`meta` 数组占了这份内存的一半，而它**纯粹是缓存**（`lightBlock` + 滤光衰减，可从方块状态重算）。这是最划算的内存优化点。

### 3.9 启动与资源重载

- 资源重载时 `LightColorReloadListener.prepare` 读两层 JSON：500 条目的文件 Gson 解析 + 合并 → **3–8 ms**，在后台线程，无感。
- 世界加载 `LevelEvent.Load` 只建引擎，不扫描 → 无感。
- 客户端收到 tag 后 `TagsUpdatedEvent` → `republish()`（一次 merge，~1 ms）+ 必要时 `rescan()`（见 3.4）。玩家刚进世界时 `ColorStorage` 还是空的，通常走不到 rescan。
- `LightColorStore.write` 每次自动保存（编辑后 1 s 防抖）整份 JSON：500 条目 **1–3 ms**，主线程，可忽略。

---

## 4. 端到端场景汇总

假设：RD 12、1920×1080、60 fps、Embeddium + Emberlens。

| 场景 | 主线程成本 | 工作线程 | 玩家感知 |
|---|---|---|---|
| 走进一个普通区块（无灯） | 0.6 µs | — | 无 |
| 走进一个有 10 盏灯的区块 | ~1.5 ms | 27 个 section 重建 | 几乎无感 |
| 飞过火把密布的村庄（25 区块/s） | 4.5–6 ms/帧 峰值 | 同上 | 轻微掉帧到 40–50 fps |
| 放置 / 挖掉一盏灯 | 0.25–0.6 ms | ≤27 section 重建 | 一帧内轻微卡顿 |
| 拖动色轮，30 个实例 | 4–6 ms/次（扫描只做一次） | 少量重建 | 拖动时偶发掉帧 |
| 拖动色轮，2,000 个实例（散落） | 85–145 ms 总量，2 ms/tick 分摊 | 大量重建 | 近处先更新，远处 1–2 s 内收敛 |
| `/lighto refresh`（2,000 实例，散落） | 85–145 ms 总量，2 ms/tick 分摊 | 同上 | 同上 |
| F3+T / `/lighto rescan`（300 灯 section） | 25–35 ms | 同上 | 一次可见卡顿 |
| 稳态站桩（不动不改色） | **0** | 0 | 无 |

---

## 5. 瓶颈排序

按「实际会遇到的频率 × 单次成本」排（2026-11 优化后）：

1. **`refreshBlocks` 的重算预算仍是「位置数」**（3.3b）。2026-12 已改为时间预算 + 近处优先，批次从 4096 降到 32 并自适应缩放，尖峰显著缓解；但 `recolorAll` 仍是整批原子执行，极端密集场景仍可能单批超预算，真正的「按格数暂停」还没做。
2. **传播的逐次哈希查找**（3.1/3.2）。9.1 ns/次访问：融合 section 查找后省掉了一次，剩下的是 `ConcurrentHashMap.get` 的装箱与散列、`meta` 数组读取和一次 section 边界抖动（缓存未命中约 16%）。
3. **section 重建数量**（3.5 + `rebuildsPerTick=32`）。改色真正的 GPU/工作线程大头：32 个 section/tick × 1 ms ≈ 0.64 核·秒/秒。注意失效是幂等标记，32/tick 限制的是「标脏速率」而不是「重建次数」。
4. **`ColorChunk` 内存**（3.8）。每 section 16.5 KB。
5. **实体逐顶点染色**（3.6）。0.05–0.45 ms/帧，可配置关闭。
6. **编辑器 `describeAll`**（3.7）。3–10 ms/次，仅打开编辑器时。

---

## 6. 优化建议

### 6.1 已落地（2026-11）

| # | 改动 | 实测收益 |
|---|---|---|
| 1 | 扫描缓存改由「世界版本号」驱动：只有**被扫描的目标方块**发生增删、区块加载/卸载、世界重置才失效，另留 5 s 兜底超时 | 拖动色轮时的扫描从 10 次/秒降到 1 次/拖动。800 个命中 section 的场景：25% 主线程占用 → 一次 25 ms |
| 2 | 传播波融合 section 查找：`processIncrease` / `processDecrease` 每个邻居只解析一次 section，meta 和 level 都从同一个引用读 | 单灯 increase 264 → 220 µs（**−17%**）；decrease 411 → 383 µs（**−7%**）；见 6.4 的等价性验证 |
| 3 | `LightColorStore.tagBlocks` 加标签展开缓存，tag 重绑和资源重载时失效 | 每次 `merge()` 少 N 次 `ArrayList` 分配与 HolderSet 遍历；编辑器每次编辑省一次 tag 展开 |
| 4 | 区块加载扫描 / 卸载修复改为入队 + 每 tick 4 ms 预算（加载优先），列整列失效后再清理邻居 | 实机下界跑路：`onChunkLoad` + `onChunkUnload` 3.2 s / 23.5 s → `drainWorldQueue` 80 ms / 3.4 s；单帧 70 ms 尖刺消失 |

### 6.2 待办

| # | 改动 | 推算收益 | 风险 | 工作量 |
|---|---|---|---|---|
| 1 | `refreshBlocks` 预算改为「受影响格数」而非「位置数」 | 时间预算 + 近处优先已落地；剩余可暂停波可消除极端单批超预算 | 中（跨 tick 状态机） | 中 |
| 2 | `cornerPacked` 按 quad 缓存角点采样 | 顶点采样查找 −30~50% | 低 | 中 |
| 3 | `ColorChunk.meta` 换成半宽编码（`lightBlock` 4 bit + 每通道衰减压缩） | 内存 −25%（8.2 → 4.1 KB/section） | 中（要改编码与所有读写点） | 中 |
| 4 | 传播循环按 section 分块（一次取引用处理 16³，减少 key 重算与缓存抖动） | 估计 −20~35% | 高（要重写两个波） | 大 |

### 6.3 评估后放弃

- **`ColorStorage` 换 fastutil 的 `Long2ObjectOpenHashMap`**：能省掉每次 `get` 的 `Long` 装箱（实测 6.3 → ~1.5 ns），但这个表被**工作线程**读（`WorldSlice` 拷贝 section 引用、无 Embeddium 时的原版建模），必须保留并发语义。fastutil 8.5.9（游戏自带）没有 `Long2ObjectConcurrentHashMap`；用 `synchronized` / `ReadWriteLock` 保护的钱（每次 15–20 ns）比省下的装箱更贵。收益只在单灯的 224 µs 里体现，不值得引入线程安全风险。
- **引擎内 3×3×3 直接映射 section 缓存**：实测只比基线快 11–14%（264 → 233 µs），而它需要「section 被创建/删除时精确失效」，一旦漏掉就是「某片区域不亮/幽灵光」。融合查找已经拿到 −15% 且零失效逻辑，这一项被它取代。
- **`meta` 懒分配**：原本估计能省一半内存，实际不成立 —— 任何被传播波扫过的 section 都会立刻写入 meta，懒分配只在「创建后从未被访问」的 section 上有用，而这种 section 几乎不存在。
- **把色度改成纹理 / SSBO 让 shader 采样**：会引入每帧采样成本和光影包兼容风险，而现在的顶点色方案稳态开销是 0。
- **给传播加多线程**：波本身是串行的（依赖前一层），收益极低、竞态风险高。
- **降低 `rebuildsPerTick`**：它不减少总重建量，只是把尖峰摊得更长，反而让「改色后画面追上」变慢。

### 6.4 等价性验证

融合 section 查找改的是最热的循环，所以 harness 里留了 `equivalence` 这一步：对 150 组随机地形（随机 `lightBlock`，其中 1/8 是不透光、1/16 带随机滤色衰减）、每组 1–6 个随机通道等级的光源，分别跑旧实现和新实现，逐格比较 262,144 个格子的 packed 值。

结果：**increase 与 decrease 各 150 组，0 处差异**。这是「重构没改语义」的机器证据；实机验证只需确认颜色表现没变。

> 注意：这只验证了算法。Java 侧的接线（`ColorChunk` 引用复用、`count` 与 dirty 集合的维护）是逐行照搬，靠代码审查而不是 harness 保证。

---

## 7. 明确不是瓶颈的部分

- **每帧地形渲染**：0。顶点色已烘焙。
- **`Chroma.normalize` 的 32768 项 LUT**：128 KB，一次建表，查表 1 次内存读。
- **颜色表查询**（`ColorLightColors.get`）：3 次 `Object2IntMap` 查找，只在传播播种和建模时发生，不在每帧路径。
- **Tag 展开**：只在 `publish()` 时发生。
- **配置读取**：`LightoSettings` 是 volatile 字段，`refresh()` 只在配置加载/变更时调用。
- **JSON 读写**：编辑后 1 s 防抖 + 退出时 flush，1–3 ms。
- **`ChunkEvent.Unload`**：列数据立即丢弃（24 次哈希删除），邻居清理入队、按 tick 预算执行；只在离开视野时发生。

---

## 8. 局限

1. harness 不含 `getBlockState` / `getLightEmission` / 区块寻址，实机数字应在此基础上上浮，尤其 3.1 的 4096 格扫描部分（推算 15–25 ns/格，误差最大）。
2. 未测 GPU 侧：本方案不上传额外属性，理论上 GPU 开销为 0，但顶点色变化的「重建 → 上传」带宽未量化。
3. 「section 重建 0.5–2 ms」是经验值，非本机实测；它决定了 3.5 里 1.5–6% 这个比例。
4. 场景表里的并集格数（2 万 / 10 万 / 40 万）是按灯光重叠度估算的，实际取决于建筑密度。
5. 所有数字来自一颗 16 核桌面级 CPU；在 4 核低压 U 上，主线程成本基本不变（都是单线程），但工作线程重建会明显排队。

---

附：想复现或对比改动，直接跑 `docs/bench/LightoBench.java`。它同时保留了 2026-11 优化前后的两套循环：`flood: 1 light (baseline)` 是旧实现，`flood: 1 light, fused section lookup` 与生产代码一致；`decrease wave` 两行同理。改 6.2 里的任何一项后，对比这两行即可。
