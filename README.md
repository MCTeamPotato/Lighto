# Lighto

客户端 mod · LGPL-3.0

客户端彩色方块光照。**亮度仍然完全由原版光照引擎决定**，Lighto 只在它之上叠加色相 ——
颜色最终乘在顶点色上，所以任何采样 `lightmap` 的着色器（包括 Emberlens 光影包）都能直接看到它，
不需要改顶点格式、不需要改 shader、不需要服务端。

---

## 特性

- **逐通道传播**：红石灯、灵魂火把、紫水晶、蛙明灯……每种光源按注册的颜色各自传播，互不混淆
- **染色玻璃滤色**：光穿过染色玻璃或玻璃板时会被染成玻璃的颜色，绿玻璃后面放红石火把会变黄
- **地形染色**：Emberbium 的区块网格（方块 + 流体）、原版 `ModelBlockRenderer`（手持方块、方块实体模型）
- **实体染色**：被彩色光照到的实体和方块实体跟着偏色
- **粒子染色**：烟、火、水花等粒子按所在位置的光色染色（可在视频设置里单独关掉）
- **光影包兼容**：颜色走 `gl_Color`，Complementary / BSL / Photon 等包里照常有颜色
- **CheapLighting 兼容**：动态光源（手持/掉落的发光物品）也遵守彩色规则，而不是纯白
- **Emberbium 视频设置页**：不用手改配置文件
- **颜色表可数据包覆盖**：资源包里写一个 JSON 就能加/改任意方块的光色
- **游戏内颜色编辑器**（需要 [NarutoUI](https://www.curseforge.com/minecraft/mc-mods/narutoui)）：
  按键/命令的快速取色浮窗 + 完整管理界面，改动实时生效、自动保存、可撤销

## 工作原理

### 1. 色度场

每个区块 section 一份 `short[4096]`，三通道各 5bit。播种时由最亮的通道决定能传多远
（`reach = min(31, round(emission × max(channel) / 255 × brightness × 2))`，每格衰减 2 个单位，
所以实际传播距离仍是 15 格），其余通道按色相比例分配；
然后三通道**一次遍历**的 BFS：每格衰减 1，不透明方块阻断，多光源处逐通道取最大值（加法光模型）。
滤色方块（染色玻璃等）在光进入那一格时把自己的色相混进去，而不是扣掉自己不带的通道 ——
否则纯红穿过绿玻璃还是纯红，白光也永远不会被染绿。

每个体素还缓存了"光阻 + 是否滤色"（`short[4096]` 的 `meta`），邻居访问从"查方块状态 + 算形状"
降到"读一个 short"，方块变化时只失效那一个体素。

### 2. 采样

顶点级。每个顶点取「面外侧 2×2 格」，四格里有色度的取平均 ——
同一平面上相邻两格共享边上的顶点拿到的是同一批格子，插值出来天然连续。

权重按原版亮度分配：

```java
weight = block / (block + sky * sky_influence)   // 再乘 block/0.25 的淡出
```

天空光占主导的地方（白天室外）不染色，洞穴/夜里趋近全量。最后把归一化后的色相乘进顶点色
（区块路径是 ABGR，实体路径是分通道的 `color(r,g,b,a)`）。

### 3. 网格失效

色度变化的 section 先进 pending，原版光照更新重建的由 `ClientChunkCache#onLightUpdate` 销账；
只有"颜色变了、亮度没变"（换同亮度的不同颜色光源、换滤色玻璃）才由自己补一次，
上限 `rebuilds_per_tick`。常态下额外重建数是 0。

## 配置

`config/lighto-client.toml`，或游戏内 **视频设置 → Lighto 彩色光照**（需要 Emberbium）：

| 键 | 默认 | 范围 | 说明 |
|---|---|---|---|
| `enabled` | `true` | | 总开关 |
| `strength` | `1.0` | 0 ~ 1 | 色相叠加强度，0 等于只关染色 |
| `sky_influence` | `1.0` | 0 ~ 1 | 天光稀释力度。1.0 是物理混合（白天彩色灯偏白），越小明亮处颜色越足 |
| `tint_entities` | `true` | | 实体与方块实体染色 |
| `tint_particles` | `true` | | 粒子染色 |
| `tint_shadow_pass` | `true` | | 光影包阴影 pass 里的实体是否也带色；关掉可让阴影保持中性 |
| `rebuilds_per_tick` | `32` | 1 ~ 512 | 只由"颜色变化"触发的区块重建上限；原版光照更新不受此限制 |

## 命令

| 命令 | 作用 |
|---|---|
| `/lighto status` | 开关状态、强度、活跃 section 数、待重建队列长度 |
| `/lighto rescan` | 重新扫描当前世界的发光方块（换资源包后颜色没更新时用） |
| `/lighto reload` | 重载资源包（重新读取颜色表） |
| `/lighto colors reload` | 只重读 `config/lighto/light_colors.json` 并重扫，不重载资源包 |
| `/lighto refresh` | 只重读用户表，并且只重算变化方块周围的光（不闪、不重扫全图） |
| `/lighto preset list` | 列出内置与 `config/lighto/presets/` 下的预设 |
| `/lighto preset apply <名字>` | 应用预设（先备份当前用户表，可撤销） |
| `/lighto preset reset` | 恢复应用预设前的用户表 |
| `/lighto verify [半径]` | 对比增量刷新与全量重扫的逐格结果，调试用 |
| `/lighto quick` | 对着方块/手持方块打开快速取色浮窗（等同按键） |
| `/lighto editor` | 打开完整颜色编辑器（未安装 NarutoUI 时不可用） |
| `/lighto edit set <方块> "<#rrggbb>" [扩散强度]` | 命令行改色，实时生效并自动保存 |
| `/lighto edit undo` / `redo` | 撤销 / 重做 |
| `/lighto edit reset <方块>` | 删除用户层条目，露出资源包/内置值 |
| `/lighto edit mask <方块>` | 写 `null`，该方块完全不再染色（连下层一起屏蔽） |

## 编辑器

需要 [NarutoUI](https://www.curseforge.com/minecraft/mc-mods/narutoui)。没装时 Lighto 照常工作，只是没有界面。

**快速取色浮窗**：在「按键设置 → Lighto」里给 `快速取色` 绑定一个键（默认不占用任何键），
对着方块按一下，或手持方块物品按一下，屏幕右侧会出现浮窗。世界不会暂停也不会变暗，
准星附近保持可见。浮窗里可以调色、调扩散强度、把同一个颜色同时设为滤光，按 Esc 关闭即保存。
`/lighto quick` 与按键等价。

**完整编辑器**：`/lighto editor`，或模组列表里 Lighto 的「配置」按钮。左边是可搜索、可按状态/命名空间筛选的列表，
右边是实时生效的详情面板：

- 发光与滤光是两个角色，用「发光 / 滤光」切换同一个取色器
- 「扩散强度」就是配置文件里的 `brightness`：影响颜色传播距离和浓度，不改变方块亮度
- 下方色带预览 0–15 格的衰减，可切换「按白天预览」
- 「建议颜色」从方块贴图取色；「填充未上色的灯」会按建议色批量填充，低置信度的贴图会跳过
- 顶栏：撤销、重做、导出资源包、全部重置、放弃本次会话（清空本次所有改动）、完成
- 所有改动实时生效，停止操作 1 秒后自动写入 `config/lighto/light_colors.json`
- 其他模组通过 `ColorLightColors.putEmitter/putFilter` 指定的方块会显示「API 锁定」，控件置灰

## 自定义光源颜色

内置颜色表本身就是个资源文件：`assets/lighto/lighto/light_colors.json`（36 个原版光源 + 30 个滤色方块，
即 15 种染色玻璃和对应的玻璃板）。
任何资源包往 `assets/<你的命名空间>/lighto/*.json` 放一份就会叠加上去：

```json
{
  "colors": {
    "minecraft:soul_torch": "#4fd8ff",
    "#minecraft:candles": "#ffcc88",
    "mymod:glow_lamp": "#66ff99"
  },
  "filters": {
    "minecraft:red_stained_glass": "#ff0000"
  },
  "replace": false
}
```

| 字段 | 说明 |
|---|---|
| `colors` | 发光方块的颜色。键可以是方块 id 或 `#标签`，值是 `#rrggbb` 或 `rrggbb` |
| `filters` | 滤色方块（主要是染色玻璃和玻璃板）。光穿过时会被染成这个颜色，越饱和的滤色越强势；`#ffffff` 表示不滤色 |
| `replace` | `true` 会清空此前累积的整张表（连内置表一起清），默认 `false` |

值也可以写成对象，额外带一个 `brightness`；写 `null` 表示把这条从表里删掉：

```json
{
  "colors": {
    "minecraft:lava": { "color": "#ff8c1a", "brightness": 0.6 },
    "minecraft:torch": null
  }
}
```

`brightness`（0 ~ 2，默认 1）是**色度传播强度**，不是亮度：它乘在整色等级上（由最亮通道决定，
其余通道按色相比例跟随），只决定颜色能传多远，不会让方块照亮更多格。0.5 时 15 格的传播距离只有 7~8 格带色，
远处自然褪成中性白。

优先级：内置表 < 资源包（按包优先级从低到高逐条覆盖）< `config/lighto/light_colors.json`（编辑器写这里）
< `ColorLightColors.putEmitter/putFilter`（代码侧）。用户表里的 `null` 会屏蔽掉低层的同名条目。

## 预设

内置三个颜色表预设：`natural`（接近原版）、`fantasy`（更饱和的紫/青/粉）、`noir`（低饱和暖白）。
`/lighto preset list` 列出可用名字，`/lighto preset apply <名字>` 应用，`/lighto preset reset` 恢复应用前的用户表。

预设文件是普通的颜色表 JSON，放在 `config/lighto/presets/<名字>.json` 会覆盖同名的内置预设。
预设只改变 `colors` / `filters`，不会改变亮度、`strength` 或 `sky_influence`；应用前会自动把当前用户表备份到
`config/lighto/light_colors.json.bak`。

> 白色是**有效值**，不是"未配置"。`minecraft:torch` 就是 `#ffffff`，它按基准白播种，
> 作用是把周围红光/青光稀释回中性。未登记的方块不会播种任何色度。

## 兼容性

| mod | 状态 |
|---|---|
| 原版（无 Emberbium） | 方块、手持方块、实体、粒子、流体表面都有颜色 |
| Emberbium（Embeddium fork） | 深度集成：管线装饰器 + 区块渲染注入，地形与流体都覆盖 |
| Emberlens（Iris/Oculus fork） | 兼容；颜色走 `gl_Color`，包的合成链不受影响 |
| CheapLighting | 动态光源的颜色跟随手持/掉落物品的方块颜色 |
| NarutoUI | 可选；装了才能用 `/lighto editor`，没装其它功能不受影响 |
| 其它 Sodium 系渲染 mod | 用的是 Emberbium 的注入点，冲突面较大时请在 issue 里带上 mod 列表 |

## 性能

颜色在建模时烘进顶点色，**每帧地形渲染的额外开销是 0**。成本集中在三类事件：

| 事件 | 主线程成本 |
|---|---|
| 区块首次加载（含灯） | 0.4 µs（无灯）～ 7 ms（灯很密） |
| 放置 / 挖掉一盏灯 | 0.25～0.6 ms |
| 改色（拖动取色器） | 4～6 ms/次（几十个实例）；数千实例按 2 ms/tick 分摊，总收敛约 0.1～2 s |
| 稳态（站在那儿不动） | 0 |

完整的量化分析、测量方法和优化清单见 [`docs/PERFORMANCE.md`](docs/PERFORMANCE.md)，
harness 在 [`docs/bench/LightoBench.java`](docs/bench/LightoBench.java)（独立可运行，不依赖 Minecraft）。

## 已知限制

- **滤色按整格生效**。染色玻璃板只占一格的一部分，但光进入那一格就整格染色，做不出"半格渐变"
- **互补色相加是白**。逐通道取最大值：青 + 红 = 白、红 + 绿 = 黄。加法光模型下这是正确结果，不是漏渲染
- **每通道 5bit**，混合梯度 32 级；每格衰减 2 个单位，色度场本身仍逐格离散，和原版 blocklight 的粒度一样
- **颜色更新可能晚一帧**：色度变化要等原版光照更新确认，最长 50ms，肉眼不可见
- 光影包的阴影 pass 里实体默认也会带色；`tint_shadow_pass = false` 可让阴影保持中性（地形顶点色是烘进网格的，切不了 pass，但实体可以）