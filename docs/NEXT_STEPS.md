# Lighto 下一步：评估与实施路线

> 基线：Lighto 1.0.2，Forge 1.20.1。本文只做评估和规划，不含代码改动。
> 架构护栏：亮度仍然完全来自原版；只维护色度场并乘进顶点色；不 fork 渲染器、不改 shader、不需要服务端。

---

## 0. 结论摘要

| # | 项目 | 视觉收益 | 实现成本 | 风险 | 建议 |
|---|---|---|---|---|---|
| 1 | 4bit → 5bit 色度 | 中高（暗部色带、低亮度色相） | 中 | 中低 | **先做**，自包含、可回滚 |
| 2 | 改色预算按“格数”计 | 无直接视觉收益，消除冻结 | 中高 | 中 | **第二做**，先时间预算，后可暂停波 |
| 3 | 颜色表 preset | 高（玩家感知最强） | 低～中 | 低 | **第三做**，先内容后功能 |
| 4a | 阴影 pass 实体染色开关 | 中（去掉“彩色阴影”） | 低 | 低～中 | 第四做 |
| 4b | 原版路径流体染色 | 中（补无 Emberbium 缺口） | 中 | 中 | 第四做，先 spike |
| 5 | 兼容矩阵 + 性能门槛 | 无直接视觉收益，发布质量 | 低 | 低 | 贯穿始终 |

一句话：**先修“看得见的粗糙”（精度），再修“会卡死的操作”（改色尖峰），最后补“产品化”（preset、兼容、缺口）。**

### 2026-12 落地状态

| 项目 | 状态 |
|---|---|
| 5bit 色度 | 已落地；每格衰减 2 个单位，传播距离仍 15 格 |
| 改色时间预算 + 近处优先 | 已落地；批次从 32 起自适应，2 ms/tick |
| 可暂停的波 | 未做，留作极端场景的后续 |
| preset 内容 + 命令 | 已落地：`natural` / `fantasy` / `noir`、`/lighto preset list|apply|reset` |
| 阴影 pass 开关 | 已落地：`tint_shadow_pass`，默认 `true` |
| 原版流体染色 | 已落地：`LiquidBlockRenderer` mixin |
| 兼容矩阵 / 性能门槛 | 已写入 README 与 `docs/PERFORMANCE.md` |

---

## 1. 评估口径

每项按五个维度打分，避免“看起来很重要”和“实际值得做”混在一起：

1. **视觉收益**：玩家在正常游戏里能否看出来，还是只有截图对比才看得出来。
2. **主线程成本**：Lighto 的大部分成本在主线程；工作线程的重建成本另算。
3. **兼容/回归风险**：是否触碰 Emberbium / Emberlens / CheapLighting / 原版路径的注入点。
4. **实现成本**：是否需要改核心数据结构、是否需要跨 tick 状态机、是否需要动编辑器。
5. **可验证性**：能否用 `docs/bench/LightoBench.java`、`/lighto verify`、固定测试场景或截图 A/B 验证。

### 架构护栏

以下条件不满足的方案，直接否决，不进入排期：

- 不改变原版亮度、lightmap、顶点格式、shader。
- 稳态地形渲染额外开销保持 0；新增成本只能出现在加载、方块变化、改色这三类事件里。
- 新增外部 API（Iris、Emberlens、CheapLighting）必须通过 `compat` 包隔离，缺失时退化为无操作，不能成为硬依赖。
- 每项都要有可重复的验收方法，不能只写“看起来更自然”。

---

## 2. 现状基线

| 层 | 现状 | 证据 |
|---|---|---|
| 数据 | 每 section `short[4096] levels` + `short[4096] meta`，约 16.5 KB | `ColorChunk.java`、`docs/PERFORMANCE.md` §3.8 |
| 色度 | 三通道各 5bit，共 15bit，打包进 `short`（2026-12 前为 4bit） | `ColorChunk.get`、`Chroma.normalize` |
| 传播 | 三通道 BFS，逐格衰减 1，不透明方块阻断，滤色混色 | `ColorLightEngine.processIncrease/processDecrease` |
| 采样 | 顶点级，面外 2×2 格平均，按原版亮度加权 | `ChromaSampler.cornerPacked`、`Chroma.weight` |
| 集成 | 原版 `ModelBlockRenderer`、Emberbium 区块/流体、实体、方块实体、粒子、CheapLighting | `lighto.mixins.json` |
| 颜色表 | 36 个原版光源 + 30 个滤色方块；资源包 / 用户层 / API 三层 | `assets/lighto/lighto/light_colors.json`、`LightColorTable` |
| 成本 | 区块加载最高约 7 ms；放置/挖掉灯 0.25–0.6 ms；改色 30 实例 4–6 ms、2000 实例可到 100 ms；稳态 0 | `docs/PERFORMANCE.md` §4 |

这些数字决定了：**精度和改色尖峰是当前最值得动的两处；preset 是性价比最高的产品化；阴影/流体是补缺口。**

---

## 3. 逐项评估

### 3.1 4bit → 5bit 色度

**结论：推荐先做。自包含、可回滚，直接改善最容易被看出来的“暗部色带”。**

#### 现状

- `ColorChunk.levels` 是 `short[4096]`，当前使用低 15 位：R 5bit、G 5bit、B 5bit。
- `short` 是 16 位有符号，正数上限 32767，**5bit × 3 = 15bit，仍然装得下**；`meta` 是另一个数组，`0x8000` 标志不受影响。
- 相关掩码/移位散布在多处，不只是 `ColorChunk`：`ColorLightEngine`、`Chroma`、`ChromaSampler`、`DynamicLights`、`LightFalloffPreview`、`docs/bench/LightoBench.java`。

#### 改动点

| 文件 | 需要改什么 |
|---|---|
| `ColorChunk.java` | `get` 的 `& 0xFFF` → `& 0x7FFF` |
| `ColorLightEngine.java` | `seedRgb` 的 `top` 上限 15 → 31；`seed`、`processIncrease`、`processDecrease`、`getPacked`、`setPacked`、`tint` 的所有 4bit 掩码/移位改 5bit |
| `Chroma.java` | `NORMALIZED` 从 4096 项扩到 32768 项；`normalize` 的 `& 0xFFF` → `& 0x7FFF`；建表循环改成 `& 31` / `>> 5` / `>> 10` |
| `ChromaSampler.java` | `cornerPacked` 的累加与打包改 5bit |
| `DynamicLights.java` | `sample` 里的 4bit 解包、`dynamicLevel` 上限 15 → 31、`staticWeight / 15` → `/ 31`、重新打包移位 |
| `LightFalloffPreview.java` | `colorAt` 的 4bit 解包改 5bit；16 格是“距离”，不需要改成 31 |
| `docs/bench/LightoBench.java` | 打包/解包、等价性测试改 5bit |
| `README.md`、`docs/colored-lighting.md`、`docs/PERFORMANCE.md` | “每通道 4bit / 16 级”的描述改 5bit / 32 级 |

#### 成本与风险

- **成本**：中。核心逻辑不大，但触点分散，容易漏掉 `DynamicLights` 这种“看起来无关”的地方。
- **风险**：中低。
  - 漏改一个掩码 → 颜色错位或变黑；用 grep `0xFFF`、`& 15`、`>> 4`、`>> 8` 做清单，逐个确认。
  - `short` 符号位安全：15bit 最大 32767，不会变成负数。
  - LUT 从 16 KB 涨到 128 KB，可忽略；`ColorChunk` 每 section 内存不变。
  - 编辑器预览的内部等级会从 0–15 变成 0–31，但预览条仍是 16 格距离，视觉上不应变化。
- **收益**：每通道 16 → 32 级，衰减梯度翻倍；每格衰减改为 2 个单位，所以传播距离仍是 15 格。对暗部、低亮度色相、平面墙上的色带最明显；对高亮度、饱和色提升有限。最终顶点色仍是 8bit，所以这不是“质变”，但它是当前 4bit 量化天花板内最划算的一步。

#### 验收

- 暗走廊单色灯：截图 A/B，色带明显减少；没有出现新的硬边。
- `/lighto verify` 通过；`docs/bench/LightoBench.java` 增加 5bit 的等价性基线，新旧实现 0 差异。
- 5bit 前后同一场景的帧时间差 < 0.1 ms；内存增长 < 1 MB。
- 编辑器衰减预览与实际世界一致；`/lighto edit` 改色后颜色正常。

#### 回滚

改动集中在一个提交里，只改常量/掩码/LUT，不涉及存档或外部格式；出问题直接 revert。

---

### 3.2 改色预算按“格数”计

**结论：推荐做，但要分两步。先做时间预算 + 近处优先，再决定是否需要可暂停的波。**

#### 现状

- `LightoClient.REFRESH_BUDGET = 4096` 是“位置数/ tick”，不是“格数”。
- `drainRefresh` 一次取 4096 个位置，交给 `ColorLightEngine.recolorAll`；后者对整个批次跑完整的 decrease + increase 波，不能中途停。
- 一个位置可能是一盏 15 级灯，展开约 4,000 格；4096 个位置可以展开到几十万格。`docs/PERFORMANCE.md` §3.3 记录 25–55 ms，散落全城可到 100 ms。
- 扫描已经由 `WORLD_VERSION` 缓存，拖色轮只扫一次；**剩下的尖峰全在重算**。

#### 方案

**3.2a 时间预算 + 近处优先（低风险，先做）**

- 把 `REFRESH_BUDGET` 从固定位置数改成“每 tick 最多 N 纳秒”，当前实现是 2 ms。
- 批次大小自适应：从 32 开始，若本批超过 2 ms 就减半（下限 8），低于 0.5 ms 就翻倍（上限 512）。
- 队列按到相机的距离排序（近处先算），这样即使总时间没变，玩家看到的是“近处先对上”，而不是“远处先亮、眼前还黑”。
- 仍然不能严格保证单批不炸：如果 256 个位置恰好是 256 盏密集的灯，`recolorAll` 仍可能很重。所以这一步是“显著缓解”，不是“根治”。

**3.2b 可暂停的波（正确解，视 3.2a 结果决定）**

把 `recolorAll` 拆成可跨 tick 的状态机：

1. 失效目标格的 meta；
2. 清空目标格并把旧值压入 decrease 队列；
3. decrease 波，按“出队次数/访问格数”预算；
4. 对波触及的发光体重新播种；
5. 把目标格的邻居压入 increase 队列；
6. increase 波，按预算；
7. 对目标格自身重新播种；
8. 再跑一次 increase 波。

每一步都返回“是否完成”，由 `drainRefresh` 每 tick 推进。预算按“出队次数”计（一次出队访问 6 个邻居），例如每 tick 30k 次出队，约 1.6–2.8 ms（按 55–94 ns/格）；实测后再调上限。重新播种的循环也要计入预算，不能只看两个波。再用 3 ms 硬时间上限兜底。

#### 风险

- **重入**：波暂停期间，方块变化会调用 `onBlockChanged → recolorAll`，会和当前 job 抢同一组队列。需要加一个“refresh job 活动”标志：活动期间方块变化先记入待处理列表，job 完成后再跑；不要在当前 job 中途插入新的波。
- **中途状态**：跨 tick 时，世界里会同时存在“已更新”和“未更新”的区域，颜色可能跳 1–2 秒。可接受，但要保证不会出现“某片区域一直是旧色”的幽灵状态。
- **过期结果**：如果暂停期间颜色表又变了，当前 job 是用旧色播种的。最简单的规则是“job 完成后，把所有待处理位置按最新表再跑一遍”；不要尝试在波中途换色。
- **总时间**：分 tick 不会减少总工作量，只会把尖峰摊平；2000 个散落实例的总收敛时间可能从 100 ms 变成 1–2 s。这是用“短痛”换“不冻结”，需要在文档里写清楚。

#### 验收

- `/lighto refresh`（2000 个散落实例）：没有单 tick 超过 8 ms；总收敛 < 2 s；颜色最终与 `/lighto verify` 一致。
- 拖动色轮 30 个实例：单批 < 10 ms；拖动过程中 FPS 不低于 50。
- 改色过程中放置/挖掉一盏灯：不崩溃、不出现永久幽灵色；`/lighto status` 的 refresh 队列能清空。
- `docs/bench/LightoBench.java` 增加“预算前后”的对照：总工作量不变，单次调用上限下降。

---

### 3.3 颜色表 preset

**结论：先做内容，再做功能。preset 是玩家感知最强的产品化，但不要一上来就改核心层模型。**

#### 现状

- `LightColorReloadListener` 扫描 `assets/<namespace>/lighto/**/*.json`，把所有文件合并成一个 `base` 层；`config/lighto/light_colors.json` 是 `user` 层。
- `LightColorTable.merge(base, user)` 把两层拍平；优先级是 base < user < API。`LightColorRecord.Source` 只有 BASE / USER / TAG / API。
- 所以现在没有“预设”概念：换风格 = 改用户 JSON 或换资源包。

#### 方案 A：预设 JSON + 导入命令（低风险，推荐先做）

- 预设文件放 `config/lighto/presets/{natural,fantasy,noir}.json`。**不要**放 `assets/lighto/lighto/` 下，因为当前 loader 会把该目录下所有 JSON 当成普通颜色表合并，预设会被无条件叠加。
- 新增 `/lighto preset list`、`/lighto preset apply <name>`：
  1. 读取预设文件为 `LightColorLayer`；
  2. 把当前用户层备份到 `light_colors.json.bak`；
  3. 用预设层替换用户层（或合并到用户层，取决于语义）；
  4. `LightColorTable.setUser(...)`；
  5. 用 `LightColorTable.changedBlocks(before, after)` 只刷新变化的方块，不重扫全图；
  6. 自动保存。
- 优点：不动 `merge` 的两层模型；实现小；可以配合撤销/备份。
- 缺点：应用预设会覆盖用户已有的逐方块修改；需要明确的备份/恢复命令（`/lighto preset reset` 恢复 `.bak`）。

#### 方案 B：真正的 preset 层（正确，但更大）

- 在 base 和 user 之间加 `preset` 层：`merge(base, preset, user)`。
- `LightColorReloadListener.Data` 增加 `preset`；`LightColorTable.setLayers(base, preset, user)`；`sourceOf` 增加 PRESET；编辑器显示“预设”来源。
- 优点：用户可以在预设之上保留自己的逐方块覆盖；优先级清晰。
- 缺点：改核心合并、编辑器来源显示、资源重载路径；测试面更大。

#### 建议

- **1.0.x**：方案 A，先出 3 个预设内容，验证玩家是否真的会用。
- **1.1**：如果 preset 成为常用功能，再升级到方案 B。

#### 预设内容建议

| 预设 | 定位 | 颜色表倾向 | 推荐 `strength` / `sky_influence` |
|---|---|---|---|
| Natural | 接近原版但更有颜色 | 保留现有 36 个光源色，稍微降饱和；火把仍是白 | 0.9 / 1.0 |
| Fantasy | 魔法/冒险整合包 | 紫、青、粉更强；紫水晶、灵魂火、蛙明灯更艳 | 1.0 / 0.7 |
| Noir | 低饱和、电影感 | 多数光源偏暖白/琥珀，只保留少量冷色 | 0.8 / 1.0 |

注意：preset 只是颜色表 + 推荐配置，不是渲染模式；它不能改变亮度、不能加 Bloom、不能加阴影。

#### 验收

- `/lighto preset apply natural` 后 1 s 内画面更新；不需要重启或 F3+T。
- `/lighto preset reset` 能恢复应用前的用户表；`.bak` 存在。
- 预设不会改变 `strength` / `sky_influence` 的实际值（除非用户确认），避免“换个 preset 帧数变了”的误会。
- 资源包重载后 preset 仍然生效；`/lighto colors reload` 不破坏 preset。

---

### 3.4 阴影 pass 实体染色开关 + 原版路径流体染色

#### 3.4a 阴影 pass 实体染色开关

**现状**

- `EntityRenderDispatcherMixin` 和 `BlockEntityRenderDispatcherMixin` 在 `render` 外面无条件包装 `MultiBufferSource`；没有区分主 pass 和阴影 pass。
- `docs/colored-lighting.md` §11 的偏差 4 已经记录：光影包的阴影 pass 里实体也会带色，观感上是“彩色阴影”。
- 地形顶点色是烘进网格的，切不了 pass；实体是每帧 wrap，**可以**切。

**方案**

- 新增 `compat/Integration`，用 `LoadingModList` 提前判断 `oculus` / `iris`（Emberlens 的 modId 是 `oculus`，不是 `emberlens`），和 NarutoLoading 的 Embeddium 判断方式一致。
- 新增 `compat/IrisShadowPass`，直接 `import net.irisshaders.iris.api.v0.IrisApi`；Emberlens 已经是 `build.gradle` 的 `modImplementation` 依赖，不需要反射。
- `compat/ShadowPass` 只做布尔门控：`Integration.IRIS && IrisShadowPass.isRenderingShadowPass()`。没有 Emberlens 时短路，JVM 不会解析 `IrisShadowPass` 和 `IrisApi`。
- 在 `EntityRenderDispatcherMixin.lighto$wrapBuffer` 和 `BlockEntityRenderDispatcherMixin.lighto$wrapBuffer` 里判断：阴影 pass 且开关关闭时，直接返回原 buffer。
- 新增配置 `tint_shadow_pass`，默认 `true`（保持现有行为），在文档里说明“关掉可去掉彩色阴影”；等 1.1 再考虑默认 `false`。

**成本/风险**

- 成本低：一个 compat 类 + 两处判断 + 一个配置项。
- 风险低～中：API 版本差异；`IrisShadowPass` 只在 `Integration.IRIS` 为真时被解析，Emberlens 缺失时不会加载 `IrisApi`。
- 收益：中等，主要是光影包用户的观感一致性。

**验收**

- 装 Emberlens + Complementary，开/关 `tint_shadow_pass`：实体阴影从带色变为中性，主画面颜色不变。
- 不装 Emberlens：无崩溃、无日志刷屏。
- 地形颜色、方块实体颜色不受影响。

#### 3.4b 原版路径流体染色

**现状**

- 只有 `mixin/embeddium/FluidRendererMixin` 接了流体；没有 Emberbium 时，原版 `LiquidBlockRenderer` 的水面/岩浆面不染色（README 已知限制）。
- 原版路径已经有 `ModelBlockRendererMixin` 和 `ChromaVertexConsumer` 可复用。

**方案**

- 先做 spike：确认 1.20.1 `LiquidBlockRenderer#tesselate` / `render` 的注入点，以及 `VertexConsumer` 的包装方式。优先在流体渲染入口包一层 `ChromaVertexConsumer`，用流体方块位置采样一次色度；如果顶点级差异明显，再考虑逐顶点。
- 实际落地：`LiquidBlockRenderer#tesselate` HEAD 记录 `BlockAndTintGetter`，私有的 `vertex` 里用两个 `@WrapOperation` 分别记录顶点位置和乘色；状态放在 `ChromaContext` 的 `ThreadLocal` 里，避免共享 `LiquidBlockRenderer` 实例在区块构建线程之间串状态。
- 注意水本身有生物群系染色和 lightmap，色度是乘法；要测“双重染色”是否让水过饱和。
- 兼容 Fabulous / 其他流体渲染 mod；mixin 必须可选、失败可退化。

**成本/风险**

- 成本中：一个新 mixin + 采样 + 测试。
- 风险中：流体渲染的注入点比方块模型更敏感；不同 mod 可能替换 `LiquidBlockRenderer`；水色可能过饱和。
- 收益中：补齐“无 Emberbium 时水面不染色”的已知缺口。

**验收**

- 原版（无 Emberbium）水面在彩色灯旁有色调；岩浆不变成奇怪的颜色。
- Fabulous 下无崩溃、无 z-fighting。
- 与 Emberbium 路径的观感一致；不会出现“有 Emberbium 和无 Emberbium 两种水色”。

---

### 3.5 兼容矩阵 + 性能门槛

**结论：不写代码，但必须固化成文档和发布检查表；它是前面所有改动的验收底座。**

#### 兼容矩阵

| 环境 | 预期 |
|---|---|
| 原版（无 Emberbium） | 方块、手持方块、实体、粒子、流体表面都有颜色 |
| Emberbium | 地形、流体都有颜色 |
| Emberlens 无光影包 | 默认地形程序里有颜色 |
| Emberlens + Complementary / BSL / Photon | `gl_Color` 合成，颜色在；阴影 pass 按 3.4a 处理 |
| CheapLighting | 手持/掉落发光物品的颜色跟随物品 |
| NarutoUI 未安装 | 除 `/lighto editor` 外全部可用 |
| NarutoUI 已安装 | 编辑器、快速浮窗可用 |
| Fabulous | 不崩溃；颜色仍在 |
| 其他 Sodium 系 | 尽力兼容；冲突时要求 issue 带 mod 列表 |

#### 性能门槛

| 场景 | 门槛 |
|---|---|
| 稳态站桩 | 地形额外开销 0；与关闭 Lighto 的帧时间差 < 0.1 ms |
| 区块加载（火把密集村庄） | 单区块 < 8 ms；单 tick 世界队列 < 4 ms |
| 放置/挖掉一盏灯 | 主线程 < 1 ms |
| 改色 30 个实例 | 单批 < 10 ms |
| 改色 2000 个散落实例 | 单 tick < 8 ms（3.2 后）；总收敛 < 2 s |
| 内存 | 50 盏灯 < 5 MB；RD12 5% section < 15 MB；极端 < 50 MB |
| 重建队列 | 不无界增长；`/lighto status` 能看到 pending / rebuilds |

#### 验收方式

- 固定测试世界 + 固定坐标截图，Lighto 开/关各一张；比较色相、亮度、边缘。
- `/lighto status` 记录 `sections / scans / repairs / rebuilds`。
- F3 帧时间；`docs/bench/LightoBench.java` 跑算法层。
- 每次发布前按矩阵过一遍，至少覆盖：原版、Emberbium、Emberlens 无包、一个光影包、CheapLighting。

---

## 4. 推荐顺序

| 阶段 | 内容 | 预估 | 依赖 |
|---|---|---|---|
| 0 | 更新 `docs/bench/LightoBench.java` 支持 5bit；补固定测试场景和截图脚本 | 0.5–1 天 | 无 |
| 1 | 5bit 色度 | 1–2 天 | 阶段 0 |
| 2a | 时间预算 + 近处优先 | 1–2 天 | 无（可与 1 并行，但建议串行） |
| 2b | 可暂停的波（视 2a 结果） | 3–5 天 | 2a |
| 3a | 3 个 preset JSON + 导入命令 + 备份 | 1–2 天 | 无 |
| 3b | 真正的 preset 层（可选） | 3–5 天 | 3a |
| 4a | 阴影 pass 开关 | 0.5–1 天 | 无 |
| 4b | 原版流体染色（先 spike） | 2–4 天 | 无 |
| 5 | 兼容矩阵 + 性能门槛文档 | 0.5 天 | 贯穿 |

建议：**1 → 2a → 3a → 4a → 5**，2b 和 3b 视实测再决定；4b 单独排，不阻塞主线。

---

## 5. 统一验收清单

1. 纯黑石洞单蓝光：5 格内墙面有可测蓝色偏移，20 格外回到 0，边缘无硬切线。
2. 白天露天 `sky=15, block=0`：彩色灯 15 格内不染色（或 ≤ 2/255）。
3. 红+蓝相邻：交界紫色，沿直线采样无 >1 格突变；红+绿=黄；蓝+绿=青。
4. 2 格厚不透明墙后：chroma=0，无穿墙。
5. 白火把透绿玻璃=绿；红火把透绿玻璃=黄；玻璃板整格生效（已知限制）。
6. 放置/挖掉灯：`/lighto status` 的 rebuilds 不持续增长；单次主线程 <1 ms；无闪烁。
7. 改色 30 实例：<10 ms/批；2000 实例散落：无单 tick >8 ms，总收敛 <2 s。
8. 稳态：F3 帧时间与关闭 Lighto 时差 <0.1 ms；地形额外开销 0。
9. Emberlens + Complementary/BSL/Photon：无编译错误、颜色在；无包时默认管线也有色。
10. 实体：颜色随实体位置而非视角；粒子随位置；阴影 pass 开关生效。
11. CheapLighting：手持灵魂火把，7.75 格内地面偏青；收起后 1–2 帧内恢复。
12. 内存：50 盏灯 <5 MB；RD12 5% section <15 MB；`active sections` 随离开视野下降，无泄漏。

---

## 6. 风险登记

| 风险 | 触发点 | 缓解 |
|---|---|---|
| 5bit 漏改掩码 | `DynamicLights`、编辑器预览、bench | grep 清单 + 全路径搜索 `0xFFF` / `& 15` / `>> 4` / `>> 8`；等价性测试 |
| 5bit 改变颜色观感 | 所有场景 | 保留 4bit 分支或一个提交可 revert；截图 A/B |
| 改色波暂停期间重入 | 方块变化 / 连续拖色 | job 活动标志；待处理队列；完成后按最新表重跑 |
| 跨 tick 幽灵色 | 暂停 + 世界变化 | `/lighto verify`；job 完成时全量校验一次目标区域 |
| preset 覆盖用户修改 | 应用预设 | 备份 `.bak`；`/lighto preset reset`；文档写清 |
| preset 目录被误扫 | 放在 `assets/*/lighto/` 下 | 放 `config/lighto/presets/`；或给 loader 加排除 |
| 阴影 pass API 不存在 | Emberlens 版本差异 | `Integration` 用 `LoadingModList` 门控；`IrisShadowPass` 直接链接 `IrisApi`，缺失时不解析该类 |
| 流体 mixin 冲突 | 其他流体渲染 mod | 可选 mixin；失败退化；先在原版/Emberbium/Fabulous 三档测 |
| 动态光数量过多 | 几十个 CheapLighting 光源 | 每顶点线性遍历，考虑空间索引/上限；先测量再改 |

---

## 7. 与现有文档的关系

- `docs/PERFORMANCE.md` §6.2 的待办 1 对应本文件 3.2；待办 2/3（角点缓存、meta 半宽）本文件未展开，属于额外的性能优化。
- `README.md` 的“已知限制”是 3.4 的输入；3.4 完成后需要更新其中“无 Emberbium 时流体表面不染色”。
- `docs/colored-lighting.md` §11 的“与原方案的偏差（有意为之）”第 4 条是 3.4a 的输入；实现后需要更新。
- 本文件不替代视觉规格；视觉规格应分成“Lighto 直接光照层”和“光影包 GI/阴影/Bloom 层”两份。

---

## 8. 构建状态

- 代码已按本文件落地；按用户要求**没有构建、没有覆盖 NarutoClient 实例**。
- 下一次构建建议先 `gradlew.bat build --offline`，失败再查缺失依赖；不要自行开系统代理。
