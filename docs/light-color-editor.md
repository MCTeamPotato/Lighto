# 光色编辑器（NarutoUI）

游戏内可视化编辑 `light_colors.json` 的方案。目标读者是后续实现者（可能是我，也可能是几周后的我）。

## 1. 边界

**只做颜色表编辑**，不改光照引擎、不碰 `mui.inventory`。

- 用到的 NarutoUI 能力全部来自 `mui.screen` / `mui.field` / `mui.widget` / `mui.overlay` / `mui.layout` 这一层，这些是稳定 API；
- `mui.inventory` 是 NarutoUI 正在推进、尚未完成的 API，本方案**不引用其中任何类**；
- 编辑结果写回 Lighto 自己的颜色表，不涉及 Emberbium / Emberlens。

## 2. 现状与缺口

现在的颜色表：

```json
{
  "colors":  { "minecraft:soul_torch": "#4fd8ff", "#minecraft:candles": "#ffb060" },
  "filters": { "minecraft:red_stained_glass": "#ff0000" },
  "replace": false
}
```

`LightColorReloadListener` 扫描 `assets/<ns>/lighto/*.json`，按资源包优先级从低到高叠加，
`replace: true` 清空此前累积的表，最后 `ColorLightColors.swap(...)`。

做编辑器前有三个缺口：

| 缺口 | 后果 |
|---|---|
| 没有"删除"语义 | 内置表里的 36 个光源无法取消，玩家改不掉 |
| 颜色只有一个字段 | 无法表达"这条光很暗但颜色很纯" |
| 只有资源包一个写入点 | 编辑器要写盘就得操作资源包列表 + 重载资源，太重 |

## 3. 三个决策

### 3.1 写到哪里：`config/lighto/light_colors.json`（推荐）

不用资源包。加载顺序变成：

```
mod 自带 assets/lighto/lighto/light_colors.json   （最低）
其它资源包 assets/<ns>/lighto/*.json              （中）
config/lighto/light_colors.json                   （最高，编辑器写这里）
```

好处：

- 保存 = 写文件 + 重新合并 + `rescan()`，**即时生效**，不用重启也不用重载资源；
- 不会被"资源包列表"这种东西绊住，玩家删掉配置就等于恢复默认；
- 资源包那条路原样保留，发布用的表仍然可以做成资源包。

分享需求用「导出为资源包」按钮解决：把当前用户表写进
`resourcepacks/lighto_custom/{pack.mcmeta, assets/lighto/lighto/light_colors.json}`，
提示玩家去资源包界面启用。

### 3.2 "亮度"是什么：色度传播强度，不是 lightmap 亮度

Lighto 的硬约束是**亮度完全由原版光照引擎决定**（这也是光影包能直接兼容的原因）。
所以编辑器里的"亮度"只能是**色度强度的乘子**：

```
reach          = min(15, emission × max(color) / 255 × brightness)
seedLevel[c]   = reach × color[c] / max(color)
```

效果是"颜色能传多远、边缘多浓"，**不会让方块照亮更多格**。`brightness = 0.5` 时
15 级的光只有 7~8 级带色，远处自然褪成中性白。

上限是**整色**一起夹的，不是逐通道夹：逐通道夹会在最亮通道顶到 15 之后继续抬高暗通道，
把暖色拉成纯白（萤石 `#ffe0b0` 在 2.0 时就是白条）。所以 `brightness > 1` 只对本来就
没顶到光照边缘的颜色有效果——已经顶满的颜色没有余量，滑块会看起来"没反应"。

这一点必须写进 UI 提示。玩家真正想要"更亮"时，正确答案是换光源方块，不是调这个值。

### 3.3 删除语义：值为 `null`

```json
"colors": { "minecraft:lava": null }
```

`null` = 从该表里删掉这一条（屏蔽掉内置值）。比单独的 `"remove": [...]` 数组更省事，
而且天然支持"只删 colors 不删 filters"。

## 4. 格式扩展

值支持三种形态：

```json
{
  "colors": {
    "minecraft:torch": "#ffffff",
    "minecraft:soul_torch": { "color": "#4fd8ff", "brightness": 1.0 },
    "minecraft:lava": null,
    "#minecraft:candles": { "color": "#ffb060", "brightness": 0.8 }
  },
  "filters": {
    "minecraft:red_stained_glass": "#ff0000"
  }
}
```

解析规则（`readMap` 里加分支）：

| JSON 值 | 含义 |
|---|---|
| 字符串 | 颜色，`brightness = 1.0` |
| 对象 | `color` 必填，`brightness` 可选（0.0 ~ 2.0，越界 clamp） |
| `null` | 从目标表移除该方块 |

向后兼容：老格式（纯字符串）语义不变。

## 5. 数据层

### 5.1 分层表

`LightColorReloadListener` 现在只有"扫完就 swap"。改成保留两层：

```java
final class LightColorTable {
    private final Object2IntMap<Block> baseEmitters;   // builtin + 资源包
    private final Object2IntMap<Block> baseFilters;
    private final Object2FloatMap<Block> baseBrightness;  // 与 baseEmitters 同键

    private volatile Object2IntMap<Block> userEmitters;   // config 表
    private volatile Object2IntMap<Block> userFilters;
    private volatile Object2FloatMap<Block> userBrightness;
    private volatile Set<Block> removedEmitters;          // 值为 null 的条目
    private volatile Set<Block> removedFilters;
}
```

- 资源重载 → 重扫 `base`，再合并一次 `user`；
- 编辑器保存 → 只替换 `user`，重新合并，**不重扫资源**。

合并结果仍然落到 `ColorLightColors` 的两个 flat map（引擎侧零改动），
另外多一个 `Object2FloatMap<Block> brightness` 给播种用。

### 5.2 引擎侧改动（两处）

```java
// ColorLightColors
public static float brightness(BlockState state)   // 默认 1.0F

// ColorLightEngine.seed(...)
int level = Math.round(emission * (channel / 255F) * brightness);
```

`get(BlockState)` 的返回值语义（`-1` = 未注册）保持不变。

### 5.3 存储

`LightColorStore`：

```java
static Loaded load();                    // 读 config/lighto/light_colors.json，缺失返回空
static void save(UserTable table);       // 先写 .tmp 再 move，避免写坏
static Path exportPack(UserTable table); // 导出到 resourcepacks/lighto_custom/
```

Gson 序列化时保持"字符串优先"：`brightness == 1.0` 就写字符串，否则写对象。
这样玩家手写和编辑器写出来的文件长得一样。

## 6. 界面

一个 `MuiSettingsScreen`，两页：**光源** / **滤色**。结构完全一样，只是目标表不同。

```java
MuiSettingsScreen.builder("Lighto 光照颜色")
        .subtitle("光源与滤色玻璃的颜色表")
        .pauseGame(false)                       // 要能边调边看世界
        .actionBar(this::buildActionBar)        // 应用 / 还原 / 导出
        .onCreated(fragment -> this.host = fragment)
        .onCloseRequested(this::confirmClose)
        .page("光源", page -> page
                .section("已注册", section -> {
                    this.emitterSection = section;
                    this.rebuildEntries(section, Role.EMITTER);
                })
                .section("添加", section -> this.buildAddSection(section, Role.EMITTER)))
        .page("滤色", ...)
        .create(parent);
```

### 6.1 条目行

```
[色块] 灵魂火把   覆盖   minecraft:soul_torch   [亮度 ▓▓▓▓░░ 100%]  [↺]  [×]
```

- 色块：`MuiColorField.create(context, theme, "", rgb)`，点击 → `host.colorPicker(...)`；
- 名称：`BuiltInRegistries.BLOCK` 的翻译名，缺失就显示 id；
- 来源标记：用户表里有的显示"覆盖" chip（`MuiChip`），否则不显示；
- 亮度：`MuiNumberField`（0~200，显示百分比）比滑杆省空间，也更好输入精确值；
- `↺` 只对"覆盖"条目显示，点了把它从用户表删掉，回落到内置值；
- `×` 删除：内置条目写 `null`，用户条目直接移除。

行的构建用 `MuiControls.row(context)` 自己拼，然后 `section.addRow(row)`。
**不要**用 `section.card().addView(...)`，分隔线和间距会对不上。

### 6.2 动态刷新

加/删/改后调 `section.rebuild(body -> ...)` 重建这一张卡片 —— 只重建卡片，
页面滚动位置和其他卡片的输入焦点都不丢。整页 `reloadCurrentPage()` 是过度反应。

注意：`rebuild` 里创建的 `MuiTextField` / `MuiNumberField` 会捕获当时的 shimmer profile。
默认工厂是 `modern()`（无 shimmer），所以这里不需要 `MuiShimmerProfile.withCurrent(...)` 包一层。

### 6.3 添加流程

方块有上千个，不能做成一个 `MuiDropdown`。三个入口：

1. **用手持方块** —— `player.getMainHandItem()` → `BlockItem` → block；
2. **用准星方块** —— `player.pick(20.0D, 0.0F, false)` 拿 `BlockHitResult`；
3. **搜索添加** —— 一个 `MuiTextField` 过滤 `ForgeRegistries.BLOCKS.getKeys()`，
   最多列 24 个候选（`MuiChip` 或 `choiceGrid`），点一下就加进用户表。

前两个是主路径，Minecraft 玩家最自然的操作就是"拿着方块打开界面"。

标签（`#minecraft:candles`）不提供可视化添加：标签内容随数据包变化，
写死展开会把结果固化。想加标签仍然手写 JSON，编辑器只负责显示"来自标签"。

### 6.4 保存 / 还原 / 未保存确认

- 编辑改的是 `EditorDraft`（内存副本），世界里的效果在点「应用」时才变；
- `actionBar`：[应用] [还原] [导出资源包]；
- 「应用」→ `LightColorStore.save(draft)` → `LightColorTable.applyUser(draft)` → `LightoClient.rescan()`；
- `onCloseRequested`：脏了就 `MuiDialog.confirm(host, "未保存的修改", ..., "保存并关闭", ..., "放弃", ...)`，
  返回 `false` 把界面留住，确认后再 `host.close()`。

`rescan()` 会重扫已加载区块的发光方块并排重建，和 `/lighto rescan` 是同一条路径，
已经有 32 section/tick 的限流，不会卡。

## 7. 与 Lighto 集成

### 7.1 依赖

`build.gradle`：

```groovy
dependencies {
    modCompileOnly files("libs/narutoui-1.20.1-1.11.0.jar")
}
```

`modCompileOnly` = 编译期可见、运行时不强求。玩家没装 NarutoUI 时编辑器入口直接隐藏。

长期更干净的做法是 NarutoUI 加一个 `publishing` 到 `mavenLocal()`，然后
`modCompileOnly "me.kall.narutoui:narutoui:1.20.1-1.11.0"`。当前先用手动 jar，改一次拷一次。

`mods.toml` 声明可选依赖（只影响加载顺序）：

```toml
[[dependencies.lighto]]
modId = "narutoui"
mandatory = false
versionRange = "[1.11.0,)"
ordering = "AFTER"
side = "CLIENT"
```

### 7.2 入口

- 客户端命令 `/lighto editor`（`LightoCommand` 已经挂在 `RegisterClientCommandsEvent` 上）；
- Emberbium 视频设置页的「Lighto 彩色光照」里加一个「打开颜色编辑器」按钮。

两处都先 `ModList.get().isLoaded("narutoui")`，否则提示"需要安装 NarutoUI"。

### 7.3 类放置

```
me.kall.lighto.editor
    LightColorEditor        // 屏幕构建、页面装配
    EditorDraft             // 内存草稿 + 脏标记 + 撤销栈
    EditorEntry             // record(key, rgb, brightness, role, origin)
    LightColorStore         // 读写 config json、导出资源包
    BlockPicker             // 手持/准星/搜索三种取方块方式
```

`editor` 包整体是**可选加载**的：所有类都在方法体里引用 NarutoUI，入口先做 `isLoaded` 判断，
保证没装 NarutoUI 时不会 `NoClassDefFoundError`。做法和 `compat/embeddium/LightoEmbeddiumOptions`
一样（那次的经验）。

## 8. 分阶段

| 阶段 | 内容 | 可验证点 |
|---|---|---|
| E0 | 格式扩展（`brightness` / `null`）、分层表、config 读写、生效链路 | 手写 config json，进游戏颜色/亮度按预期变化 |
| E1 | 只读界面：两页列表、色块、来源标记、搜索 | `/lighto editor` 能打开，列表和实际生效值一致 |
| E2 | 编辑：取色、亮度、删除、添加（手持/准星/搜索）、应用/还原/未保存确认 | 改一个火把颜色，关界面，世界里的光色已变 |
| E3 | 导出资源包、撤销栈、i18n、Embeddium 页入口 | 导出的包能被原版资源包界面识别并生效 |

E0 必须先做完：界面是数据的投影，数据层没分层，界面只能靠 hack。

## 9. 风险

1. **亮度语义误解**。玩家调"亮度"期待照亮更多格，实际只改色度范围。UI 提示必须写清楚，
   否则会被当成 bug 报上来。
2. **颜色选择器的 alpha 通道**。`MuiColorPickerOverlay` 返回 ARGB，我们只取 `& 0xFFFFFF`，
   要保证界面上不让人误以为 alpha 有用（Label 里 alpha 那一栏没法隐藏，只能靠 tooltip 说明）。
3. **`rescan` 的时机**。界面 `pauseGame(false)` 时世界仍在渲染，`rescan` 在主线程执行没问题；
   若改成 `pauseGame(true)`，重建队列要等恢复后才消费，观感上是"关掉界面才变色"。
4. **用户表与资源包的冲突**。用户表永远最高优先级，玩家装了别人做的颜色包又手动改了一条，
   改的那条会盖住包。这是预期行为，但界面上要能看出"这条被我的配置覆盖了"。
5. **配置文件损坏**。写盘用 `.tmp` + `move`；解析失败时打警告并忽略用户表（回落到资源包），
   不能因为一个手写错的逗号让整个 mod 没颜色。

## 10. 实现状态

E0 / E1 / E2 已落地，E3 的「导出资源包」和 i18n 也在第一版里一起做了（撤销栈未做）。

| 阶段 | 状态 | 落地位置 |
|---|---|---|
| E0 | 完成 | `LightColorEntry` / `LightColorLayer` / `LightColorStore` / `LightColorTable`（`base` + `user` 分层、`merge()`、`publish()`），`ColorLightEngine#seed` 乘 `brightness` |
| E1 | 完成 | `me.kall.lighto.editor.LightColorEditor` 的两页只读列表（色块、名称、id、亮度、来源标记） |
| E2 | 完成 | 取色（`host.colorPicker`）、亮度输入、`↺` 回落到内置、`×` 删除、手持/准星/按 id 添加、应用/还原/未保存确认 |
| E3 | 部分 | 导出资源包、i18n（`lighto.editor.*`）已做；撤销栈、Emberbium 页入口未做 |

与原方案的差异：

- 类名合并成一个 `LightColorEditor`。`EditorDraft` 退化成"一份 `LightColorLayer` 副本 + `dirty` 标志"，
  独立成类没有收益；`BlockPicker` 的三个入口是三个私有方法。
- 添加只做了「按 id」一个输入框，没有做候选列表。手持/准星已经覆盖绝大多数场景，
  候选网格要跟着输入实时重建，收益不抵复杂度。
- 亮度用 `MuiNumberField`（0.00 ~ 2.00），改亮度**不重建 section** —— 重建会销毁正在输入的字段。

新增的调试命令：`/lighto colors reload` 只重读 `config/lighto/light_colors.json` 并 `rescan()`，
不触发资源包重载，验证 E0 时比 `/lighto reload` 快得多。

## 11. 依赖方式

`build.gradle` 用的是 `compileOnly`，不是方案里的 `modCompileOnly`：

```groovy
compileOnly "icyllis.modernui:ModernUI-Core:3.12.0"
compileOnly files("libs/narutoui-1.20.1-1.11.0.jar")
```

原因是 NarutoUI 的 jar 已经是 remap 过的产物，`modCompileOnly` 会再走一遍 Loom 的重映射；
而编辑器只调用 NarutoUI / Modern UI / Java 自己的成员（签名里的 MC 类型只有 `Screen`，类名不变），
直接用 `compileOnly` 挂到编译 classpath 就够了。运行期由玩家装的 NarutoUI 提供这些类。

`libs/narutoui-1.20.1-1.11.0.jar` 是从 `D:\ModDev\NarutoUI\build\libs\` 手拷的，NarutoUI 改了要重拷。

