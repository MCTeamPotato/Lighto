# Lighto 颜色编辑器重做：IDEA Air 分阶段提示词（v2）

> 注意：2026-12 起色度已从每通道 4bit 改为 5bit（每格衰减 2 个单位，传播距离仍 15 格）。
> 本文中出现的 4bit 描述是当时的设计记录，不再代表当前实现。

## 使用方式

1. 每个阶段开一个新会话：**先贴「通用前置」，再贴该阶段的提示词**。同一会话连续做多个阶段也可以，但前置只需贴一次。
2. 严格按顺序做，每阶段结束后按该阶段的「验收清单」自己在游戏里测一遍，通过再开下一阶段。
3. 仓库分布：阶段 2、5a 在 **NarutoUI**，其余阶段在 **Lighto**（阶段 4 允许对 NarutoUI 做两处最小的向后兼容改动，见该阶段）。
4. 如果 Air 当前会话只能访问其中一个项目，让它直接说明，不要让它猜另一个项目的代码。

## 相对上一版（Claude 草案）改了什么

| 改动 | 原因 |
|---|---|
| 阶段顺序改为 1 → 2 → 3 → 4(浮窗) → 5(管理界面) → 6 → 7 | 玩家的「不方便」九成来自「改一个灯要开全屏界面」。快速浮窗（原阶段 5）解决这个，管理界面解决批量配置。先把浮窗做出来，第一个可用版本少一个阶段 |
| 阶段 2 从 7 个组件缩到 4 个，且必须挂到 `/narutoui_dev` 演示页 | 原来写完 7 个组件、隔两个阶段才第一次看见它们，返工成本高。NarutoUI 已有 `dev` 包和分阶段演示页，可以当场看 |
| `MuiMasterDetail` / `MuiChipGroup` 挪到阶段 5a，用到时再补 | 只有管理界面需要它们，提前写等于盲写 |
| 撤销栈从 NarutoUI 移到 Lighto（`EditHistory`），编辑会话不引用任何 NarutoUI 类型 | 原方案让数据层依赖 NarutoUI 的 `MuiUndoStack`，等于「实时编辑 + 自动保存 + 撤销」在没装 NarutoUI 时全部不可用，`/lighto edit` 只能回一句"装 NarutoUI"。可撤销栈六十行，没理由成为存在性依赖 |
| 阶段 1 拆成「发光增量」和「滤光区域重算」两条路径，正确性标准加 15 格 halo 限定 | 滤光方块自身 `packed == 0`，`onBlockChanged` 的 decrease 分支不会进；「局部重算 == 全量 rescan」在区域边界上不成立 |
| 阶段 1 增加「扫描节流」要求 | 渲染距离 32 时找目标方块是 ~10 万次 `maybeHas`，拖色轮每帧跑一次就是几毫秒，且这条开销不受「重算预算」约束 |
| `#tag` 核查提前到阶段 1（只读、不改），修复留在阶段 3 | 这个结论决定阶段 3 是不是要重写 `LightColorLayer`，不能等到阶段 3 才发现 |
| 阶段 4 明确要两处 NarutoUI 改动，不是一处 | `MuiBackground.transparent()` 现在是**包级私有**，Lighto 调不到，必须改 public；加上内容右对齐选项，一共两处 |
| 「扩散强度」文案修正 | 它不只影响传播距离，低值时暗通道先归零、颜色会更快褪成中性白，饱和度也一起降 |
| 明确「旧编辑器 `apply()` 要走会话」 | 否则旧编辑器和自动保存会话会抢同一个 `light_colors.json` |

## 阶段总览

| 阶段 | 仓库 | 内容 | 依赖 |
|---|---|---|---|
| 1 | Lighto | 局部刷新 API：发光增量 + 滤光区域重算 + 扫描节流 | 无 |
| 2 | NarutoUI | 内嵌取色器、搜索框、懒加载列表、徽标（挂 dev 演示页） | 无 |
| 3 | Lighto | 编辑会话、Lighto 侧撤销栈、tag 往返、记录模型 | 1、2 无关（只需 1） |
| 4 | Lighto | 快速取色浮窗、按键、命令、入口 | 1、2、3 |
| 5 | NarutoUI + Lighto | 5a 补 MasterDetail / ChipGroup；5b 管理界面重做 | 1–4 |
| 6 | Lighto | 方块图标、建议色、衰减预览 | 5 |
| 7 | Lighto | 收尾与审查 | 全部 |

---

## 通用前置（每个会话开头贴一次）

````text
你在协助我开发两个相关的 Minecraft Forge 客户端模组。

项目一：Lighto（D:\ModDev\Lighto，包名 me.kall.lighto），彩色方块光。
- 原版亮度不变，只额外维护每格 RGB 各 4bit 的色度（ColorLightEngine / ColorStorage / ColorChunk），再由 Embeddium mixin 和原版 mixin 把色度乘进顶点色。
- 颜色表分层：资源包层（base）+ 用户层（config/lighto/light_colors.json），由 LightColorTable 合并并发布到 ColorLightColors。ColorLightColors.putEmitter/putFilter 的 API 层优先级最高。
- 游戏内编辑器是 me.kall.lighto.editor.LightColorEditor，用 NarutoUI 构建，只有装了 NarutoUI 才会加载。

项目二：NarutoUI（D:\ModDev\NarutoUI，包名 me.kall.narutoui），基于 Modern UI 的配置界面与控件 API（MuiConfigScreen / MuiSettingsScreen / MuiControls / MuiTheme 等）。仓库里有 me.kall.narutoui.dev 包和 /narutoui_dev 命令，用于在游戏里直接看控件演示页。

总体目标：重做 Lighto 的游戏内颜色编辑器，让玩家用起来方便。整体设计如下，你只做我指定的当前阶段。
1. 三层入口：快速取色浮窗（看着方块一键改色，世界保持可见、不暂停）；管理界面（搜索筛选 + 主从布局）；自动建议颜色。
2. 改动实时生效，不再有 Apply/Revert 两步；关闭或空闲后自动保存；支持撤销/重做。
3. 引擎只重算受影响的方块，不再全量 rescan。
4. 一个方块一条记录：发光色和滤光是两个角色，用开关区分，不再分两页。
5. 术语：原来的「brightness」在界面上叫「扩散强度」。它控制颜色能传多远，同时因为暗通道先归零，低值会让颜色更快褪成中性白（饱和度一起降）。它不改变方块本身的发光亮度和照亮范围。

硬性规则：
1. 只做当前阶段，不提前做后续阶段，不顺手重构无关代码，不升级任何依赖，不改 Minecraft / Forge / Modern UI 版本。
2. 遇到不确定的取舍时，以 API 调用者的使用体验和模组玩家的游戏内体验优先。
3. 若代码现状与提示词描述不符，先停下来向我说明，不要自行猜测后大改。
4. 代码风格照抄所在文件：this. 前缀、final 类加私有构造、@NotNull/@Nullable、record、4 空格缩进。NarutoUI 的公共 API 写英文 Javadoc；Lighto 里 compat 目录下的文件用中文注释，其余沿用所在文件的习惯。
5. NarutoUI 隔离规则：Lighto 中只有「界面上屏」的类可以引用 me.kall.narutoui.*，它们全部放在 me.kall.lighto.editor 包内，并且只有在 ModList.get().isLoaded("narutoui") 检查之后才会被触及。数据层（颜色表、编辑会话、撤销历史）不得引用任何 NarutoUI 类型，必须能在没装 NarutoUI 时正常工作。引擎、渲染、mixin、命令注册等类不得直接引用 NarutoUI 类型。
6. 线程规则：光照引擎的所有写操作只在客户端主线程进行；网格线程只读 ColorStorage。
7. 所有玩家可见文字走翻译键，同时补全 en_us.json 和 zh_cn.json（先找到 lang 文件位置）。
8. 能编译就编译（gradlew.bat compileJava 或项目现有的任务），不要声称“已在游戏内验证”。你没法进游戏，所以每个阶段最后必须给出“手动验收清单”。
9. 汇报格式：①改动摘要 ②新增和修改的文件列表 ③与提示词不一致或你自己做的取舍 ④手动验收清单 ⑤遗留问题。用中文汇报。
10. 不新增第三方依赖，不引入新的测试框架（仓库已有则可用）。除提示词明确要求的配置项，不要新增配置项——先写死常量，等有实测数据再抽出来。
````

---

## 阶段 1：局部刷新与实时生效 API（Lighto）

目标：颜色表改动后只重算受影响的区域，为实时编辑打基础。

````text
【阶段 1：局部刷新与实时生效 API】（仓库：Lighto）

先通读：LightoClient、ColorLightEngine、ColorStorage、ColorChunk、LightColorTable、ColorLightColors、LightColorReloadListener、LightoCommand。

背景：目前改色后只能走 LightoClient.rescan()，它会 engine.clear() 再重扫整个渲染距离，太重也会闪。要做实时编辑，必须只重算受影响的区域。

请实现：

0. 【只读核查，不改代码】判断下面这条是否属实，并在汇报里给出结论和依据：
   LightColorReloadListener.prepare 里通过 LightColorStore.readMap → resolve 展开 #tag 条目，
   但客户端启动时的资源重载发生在方块 tag 绑定/同步之前（tag 要进世界后才有），
   所以 #tag 条目会被静默丢弃，只有手动 /lighto reload 才会生效。
   这决定阶段 3 要怎么改，本阶段不要动它。

1. LightColorTable 新增
   `static Set<Block> changedBlocks(@NotNull Merged before, @NotNull Merged after)`
   比较发光 rgb、扩散强度、滤光 rgb，返回任一项发生变化（含新增和移除）的方块集合。

2. LightoClient 新增
   `static void refreshBlocks(@NotNull Collection<Block> blocks)`
   只遍历 ClientChunkCache 里已加载的区块（范围逻辑参照 rescan 的 radius），用
   LevelChunkSection.maybeHas 先过滤 section，再逐格定位目标方块。找到位置后分两条路径处理：

   a) 发光路径（增量）：把该格 packed 清零、旧值入 decrease 队列、processDecrease；邻居入
      increase 队列；再按新的 rgb / 扩散强度重新 seed；processIncrease。
      多个目标方块相邻时必须「先把所有目标格清零，再统一 increase」，否则会出现中间态。
      ColorLightEngine.onBlockChanged 已经包含一套完整的清零 → decrease → increase 往返，
      如果你直接复用它来做逐格刷新会做两遍。建议把它内部的这段逻辑抽成
      `private void recolor(int x, int y, int z)`，onBlockChanged 和 refresh 共用。

   b) 滤光路径（区域重算）：滤光方块自身 packed 通常是 0，decrease 分支根本不会进，
      所以不能用增量。做法是以目标方块为中心取 17×17×17 区域，区域内所有 packed 先备份并
      清零，再用「区域外一圈的旧 packed」和「区域内所有发光源」重新 increase。
      请说明为什么是 ±8：色度最远传 15 格，区域半径必须覆盖 15 格的传播路径，8 是
      「一半边长」的下限，如果你认为需要更大，说明理由并调整。
      必须处理区域跨 section、跨 chunk、超出世界高度、ColorChunk 不存在的情况。
      说明你如何在存在多个相邻目标方块时避免区域重叠导致的重复计算。

   正确性标准：结果与同一状态下的全量 rescan 在「全部受影响位置 ±15 格」范围内逐格一致。
   范围外不强制一致（如果也一致更好）。请在汇报里说明你如何自测这个一致性
   （例如临时加一个只在开发时执行的区域对比断言）。

3. 扫描节流（这条和重算预算是两回事）：
   refreshBlocks 找位置时要遍历所有已加载 section，渲染距离 32 时是十万量级的 maybeHas，
   每帧跑一次就是几毫秒。因此：
   - 同一组目标方块在 100ms 内重复请求，只扫描一次，复用上一次的位置集合；
   - 目标集合变化时才重新扫描；
   - 重算结果按位置进队列，每 tick 按预算消费，预算写成私有常量（不要加配置项）；
   - 同一位置的新请求替换旧请求，不要堆积。

4. 队列生命周期：世界切换、LevelEvent.Unload、engine.clear()、rescan() 都必须清空队列和
   位置缓存，不能残留旧世界的任务。

5. rescan() 原行为保持不变，/lighto rescan 与资源重载仍然走它。

6. 新增调试命令 `/lighto refresh`：重新读取用户层 light_colors.json（不触发全量资源重载），
   用 changedBlocks 求差，对变化的方块调用 refreshBlocks，并在聊天栏提示
   「刷新 N 种方块 / M 个位置」。这是给我手动验证用的。

不要做：不改任何 UI；LightColorEditor 保持原样；不做 tag 相关处理；不加配置项。
````

**验收清单（你手动测）**

- 放一排不同颜色的灯，改 `light_colors.json` 里某一种灯的颜色，执行 `/lighto refresh`：只有该种灯变色，其他灯不闪。
- 同一状态下再执行 `/lighto rescan`，受影响范围内的画面应与 refresh 后完全一致。
- 给彩色玻璃（滤光）改色后 refresh，穿过玻璃的光色应变化；再 rescan 对比一次。
- 摆几百个灯后 refresh，不应出现长时间卡死；切换维度、退出世界后无报错。
- 汇报里能看到第 0 条对 `#tag` 的结论。

**实施记录（2026-11-28）**

- 第 0 条结论：**属实**。1.20.1 客户端方块 tag 由 `ClientboundUpdateTagsPacket` →
  `ClientPacketListener#updateTagsForRegistry` → `Registry#bindTags` 绑定（已核对合并源码），
  启动期资源重载早于登录，`BuiltInRegistries.BLOCK.getTag(...)` 此时为空，
  `LightColorStore.resolve` 返回空列表后 `readMap` 静默 `continue`，`#tag` 条目被丢弃。
  进世界后 `/lighto reload`、F3+T 能正常展开。修复按原计划留在阶段 3。
- **滤光没有走「±8 区域重算」**，改成了与发光同一条 `ColorLightEngine#recolorAll` 增量路径。
  实施时核对：内置滤光全是染色玻璃，`lightBlock == 0`，被照亮时 `packed != 0`，decrease 分支会正常进入；
  `packed == 0` 的极端情况（光刚好被衰减到 0）由「邻居全部入 increase」覆盖。另外 ±8 的边界不成立：
  邻格光源经滤光外传 8 格时路径长度只有 9（≤15），仍会受影响；要满足「±15 一致」重算半径至少是 14（29³），
  代价比增量大一个数量级。`refreshBlocks` 因此只排队位置，不区分发光/滤光。
- 新增 `/lighto verify [radius]`：先冲掉刷新队列 → 拍快照 → 全量 rescan → 逐格对比并报告差异数，
  用来现场证明增量与全量一致。


---

## 阶段 2：NarutoUI 组件（四个，必须能在游戏里看到）

目标：补重做编辑器真正要用的控件。写完必须挂到演示页，不许盲写。

````text
【阶段 2：NarutoUI 组件】（仓库：NarutoUI）

先通读：MuiColorPickerOverlay、MuiColorField、MuiChip、MuiTextField、MuiControls、MuiLayout、
MuiScreenHost、MuiShimmerScope / MuiShimmerContainer、MuiSettingsSection，以及
me.kall.narutoui.dev 下的 DevCommands 和 DevPhase*Fragment。

约束：
- 已有公共 API 的签名和行为全部保持兼容，包括 MuiColorPickerOverlay 的构造器和 Labels（含
  Builder）、MuiScreenHost.colorPicker(...)。Lighto 目前就在调用它们。
- 所有标签参数接受“翻译键或字面文本”，用 MuiLocalization.resolve 处理。颜色走 MuiTheme，
  控件创建走 MuiControls / MuiWidgetFactory。涉及 shimmer 的组件默认 MuiShimmerable.NEVER，
  并按现有约定实现 MuiShimmerContainer。
- 所有公共 API 写英文 Javadoc。

请实现：

1. 内嵌取色器 `MuiColorPicker`（widget 包，可直接放进布局的 LinearLayout，不是覆盖层）：
   - 复用现有色轮与亮度条：把 MuiColorPickerOverlay 内部的 WheelView / GradientBar 抽成
     包内共用类；MuiColorPickerOverlay 改为包装 MuiColorPicker，对外行为不变。
   - HEX 输入框（#RRGGBB，启用 Alpha 时接受 #AARRGGBB，非法输入用 MuiTextField 的校验样式）。
   - 预设色板（调用方传入 int[]）、最近使用色（调用方传入 List<Integer>，通过回调把新的
     列表交还调用方，由调用方持久化）。
   - 复制 / 粘贴颜色按钮。剪贴板用 GLFW 的 clipboard（net.minecraft 已经在 classpath 上，
     不要为此引入依赖）；读写失败静默忽略。
   - `alpha(boolean)` 开关，默认行为与现在一致；关闭时隐藏 Alpha 条，输出 alpha 固定 0xFF。
   - 回调两种：`onChanged(IntConsumer)` 拖动过程中持续触发（支持可选节流毫秒数），
     `onCommitted(IntConsumer)` 在松手、HEX 回车、点击预设时触发。
   - 给 MuiColorPickerOverlay 增加 Options/Builder，让它也能用 HEX、预设、最近使用、关闭 Alpha。
     不要改旧构造器签名。

2. `MuiSearchField`：包装 MuiTextField 的搜索框，占位提示、清除按钮、输入防抖后回调
   `onQuery(Consumer<String>)`，防抖默认 200ms；视图离开窗口时必须取消待执行的回调。

3. `MuiLazyList`：按需创建行视图的纵向列表。
   Modern UI 3.12 已提供 ListView / AbsListView / Adapter / BaseAdapter（没有 RecyclerView），
   直接用 ListView + BaseAdapter 封装，不要自己写窗口化。
   API：`items(List<T>)`、`rowFactory(...)`、`rowBinder(...)`、`onRowClicked(...)`、
   `selected(T)`、`refreshRow(T)`（只刷新这一行，不重建列表、不丢滚动位置）。

4. `MuiBadge`：只读小标签，可设文字和强调色，标签支持翻译键或字面文本。

5. 【验收前提】在 me.kall.narutoui.dev 下加一个演示页（例如 DevEditorComponentsFragment），
   按现有 DevPhase*Fragment 的写法挂到 /narutoui_dev 上，四个组件都要能在里面点一遍：
   取色器拖动能出 onChanged、松手能出 onCommitted；搜索框有防抖；懒加载列表能滚动并且
   refreshRow 只刷新一行；徽标能显示两种样式。

不要做：不做 MuiMasterDetail、MuiChipGroup、MuiUndoStack（阶段 5a 按需补）；不修改 Lighto；
不重画取色器外观（不加 SV 方块）；不接入按键处理。

最后请检查 Lighto 是如何依赖 NarutoUI 的（看 Lighto 的 build.gradle），告诉我 NarutoUI 改完
之后我需要执行哪些具体步骤 Lighto 才能引用到新版本。不要自己去改 Lighto 的构建配置。

按「通用前置」的汇报格式回复，并附上新增公共 API 清单（类名 + 主要方法签名）。
````

**验收清单**

- NarutoUI 能编译。
- `/narutoui_dev` 能打开新演示页，四个组件都能交互。
- 旧 `LightColorEditor` 仍能编译运行，旧取色器覆盖层外观和行为不变。

---

## 阶段 3：数据层与编辑会话（Lighto，不依赖 NarutoUI）

目标：把「编辑」变成与 UI 无关的会话：实时发布、自动保存、撤销、tag 往返。

````text
【阶段 3：数据层与编辑会话】（仓库：Lighto）

前提：阶段 1 已完成。本阶段**不需要** NarutoUI，产出的所有类都不得引用 me.kall.narutoui.*。
如果发现需要引用，说明设计跑偏了，先告诉我。

先通读：LightColorLayer、LightColorTable、LightColorStore、ColorLightColors、LightColorEntry、
LightColorReloadListener、LightColorEditor、LightoClient。

请实现：

1. tag 条目往返。先按阶段 1 的核查结论判断「#tag 在启动时会被丢弃」是否属实，然后：
   - LightColorLayer 增加 tag 层：发光 tag 和滤光 tag 各一份，以及 tag 级屏蔽（如果需要）。
     读取时保留 #tag 条目，**不要立刻展开**；merge 时才展开成方块。
   - 同一层内「明确指定的方块」优先于「tag 条目」（更具体者胜）。
   - 在 Forge 的 TagsUpdatedEvent 之后重新 publish，保证进世界后 tag 条目能生效。
   - toJson 必须把 tag 条目写回 #tag 形式。注意：即使 tag 读取本身没 bug，这一点也必须做，
     否则编辑器保存一次就会把玩家手写的 tag 展开成一堆方块。
   - 旧版 light_colors.json 必须能照常读取。

2. ColorLightColors 增加只读查询：`isEmitterApiControlled(Block)`、`isFilterApiControlled(Block)`。
   API 层 putEmitter/putFilter 优先级最高，界面据此提示「此方块由其他模组指定，编辑器无法覆盖」。

3. 记录模型：新增 `LightColorRecord`（放在 me.kall.lighto.editor 包，不引用 NarutoUI），
   描述一个方块的完整状态：方块、发光角色（rgb / 扩散强度 / 来源 BASE|USER|TAG|API / 是否被屏蔽）、
   滤光角色（同上）、发光等级（默认状态的 getLightEmission）、整体状态
   （默认 / 已修改 / 已添加 / 已屏蔽 / API 锁定）。
   提供 `LightColorTable.describe(Block)` 和遍历全部记录的方法。

4. 撤销历史 `EditHistory`（放在 me.kall.lighto.editor，纯 Java）：
   命令对象带 apply() / revert()，支持 push、undo、redo、canUndo、canRedo、clear、最大深度、
   合并键（同一目标在时间窗内的连续修改合并成一条，用于滑条拖动）、分组（beginGroup/endGroup
   或复合命令），以及变更监听用于刷新按钮状态。
   不要用 NarutoUI 的 MuiUndoStack——那是阶段 2 之外的另一个仓库，我们要让数据层独立。

5. 编辑会话 `LightColorEditSession`（me.kall.lighto.editor，不引用 NarutoUI）：
   - 创建时对用户层做快照；所有修改直接作用于用户层并立即发布，不再维护单独的草稿副本。
   - 每次修改：更新用户层 → LightColorTable.setUser → changedBlocks 求差 →
     LightoClient.refreshBlocks → 压入 EditHistory（拖动类修改用合并键）。
   - 操作集：setEmitterColor、setSpread、setFilterColor、enableFilter / disableFilter、addBlock、
     resetToDefault（清除用户层条目，露出下层）、mask（屏蔽，让该方块不再染色）、resetAll、
     批量设置（作为一次分组撤销）。在 Javadoc 里写清 resetToDefault 和 mask 的区别。
   - 额外需要：`replaceUser(@NotNull LightColorLayer layer, boolean recordUndo)`，
     给旧编辑器的 apply 用（见第 7 条）。
   - 自动保存：修改后防抖约 1 秒保存；会话 close、世界卸载、游戏退出前都要 flush。
     保存沿用 LightColorStore.write（已是原子写）。
   - `discard()`：恢复到会话开始时的快照并发布刷新。写清 undo/redo 与 discard 的关系。
   - 会话不依赖任何 Screen。

6. 调试命令（仅客户端，不需要 NarutoUI）：
   `/lighto edit set <block> <#hex> [spread]`、`/lighto edit undo`、`/lighto edit redo`、
   `/lighto edit reset <block>`、`/lighto edit mask <block>`。
   会话单例在世界加载/卸载时重置。

7. 旧 LightColorEditor 的写入路径改成走会话：把 apply() 里的
   「setUser(snapshot) + LightColorStore.write」换成 session.replaceUser(snapshot, true)。
   UI 一行都不要动。原因：旧编辑器和会话的自动保存会写同一个
   config/lighto/light_colors.json，两个 writer 会互相覆盖。

按「通用前置」的汇报格式回复。
````

**验收清单**

- `/lighto edit set`、`undo`、`redo`、`reset`、`mask` 操作灯，画面立即变化且不闪烁其他灯。
- 重启游戏后修改仍在（自动保存生效）。
- 手写一条 `"#minecraft:candles": "#ffb060"`，进世界后蜡烛变色；用命令改其中一支蜡烛后，
  保存出的 JSON 里 tag 条目仍然是 `#minecraft:candles` 而不是被展开。
- 不装 NarutoUI 的环境里 Lighto 正常启动，上述命令全部可用。
- 旧编辑器（`/lighto editor` 在有 NarutoUI 时）点「应用」后，再用命令改一次、重启，
  改动不互相覆盖。

---

## 阶段 4：快速取色浮窗与入口（Lighto）

目标：不开大界面，看着方块就能改色。这是整套重做里收益最高的一段。

````text
【阶段 4：快速取色浮窗与入口】（仓库：Lighto，允许对 NarutoUI 做两处最小改动）

前提：阶段 1–3 已完成。先通读阶段 3 的 LightColorEditSession 和记录模型，阶段 2 的
MuiColorPicker / MuiSearchField，以及 LightoClientSetup、LightoCommand、LightoEmbeddiumOptions、
MuiConfigScreen 的 singlePage / pauseGame / background / actionBar / onCloseRequested 用法。

本阶段需要两处 NarutoUI 改动，都是向后兼容的，做完单独列在汇报里：
  a) MuiBackground.transparent() 现在是包级私有，Lighto 调不到，改成 public。
  b) MuiConfigScreen.Builder 与 MuiSettingsScreen.Builder 增加内容对齐选项（例如
     contentAlignment(int gravity)，默认保持现在的居中），用于把内容面板靠右。
     不要改默认行为。

请实现：

1. 按键 `key.lighto.quick_color`（默认不绑定），在 Mod 总线 RegisterKeyMappingsEvent 注册，
   仅客户端。按下时：准星指向方块 → 用它；没有指向但手持方块物品 → 用手持方块；
   都没有 → 动作栏提示。没装 NarutoUI 时聊天栏提示，不崩溃，遵守隔离规则。

2. 快速取色浮窗：
   - 世界保持可见：pauseGame(false)、MuiBackground.transparent()，不要遮罩盖暗画面；
     面板靠屏幕右侧，尽量不遮挡中心。
   - 内容：方块名、id、发光等级（不发光则提示）；内嵌 MuiColorPicker（关闭 Alpha、预设、
     最近使用）；扩散强度滑条（0–2），旁边一句话说明它影响传播距离和颜色浓度、不改变亮度；
     「同时作为滤光」开关；按钮：撤销、恢复默认、「在完整编辑器中打开」。
   - 所有改动走 LightColorEditSession，实时生效，Esc 关闭后自动保存。
   - 浮窗打开不要每次重建整个编辑器状态：会话复用，浮窗只重建自己的面板。说明你的生命周期设计。

3. 新增命令 `/lighto quick`，行为等同于按键。

4. 给 LightColorEditor 增加 `open(@Nullable Screen parent, @NotNull Block block)` 入口，
   供「在完整编辑器中打开」使用。本阶段只需要它能编译并跳到对应方块（阶段 5 会重写这个界面，
   所以这里先用最小实现：打开现有界面即可，不必实现定位）。

5. 入口：
   - ConfigScreenFactory：装了 NarutoUI 时，模组列表里 Lighto 的「配置」按钮打开完整编辑器；
     没装时保持原行为（当前没有配置屏幕，所以就是不出现）。
     注意：Lighto 的 TOML 配置（strength / sky_influence / rebuilds_per_tick）本来就没有界面，
     这个按钮不要假装能改它们。在汇报里说明你最终怎么处理这三个设置。
   - Embeddium 选项页里尝试加一个「打开颜色编辑器」入口。如果 Embeddium 的选项 API 无法
     干净地放按钮，不要 hack，直接说明并跳过。

按「通用前置」的汇报格式回复。
````

**验收清单**

- 绑定按键后对着灯按下：右侧出现浮窗，画面中央保持可见，调色时灯实时变色；Esc 关闭后已保存。
- 对着空气按键有提示；手持发光方块时也能编辑。
- 「在完整编辑器中打开」能打开完整界面。
- 模组列表的配置按钮能打开编辑器（装了 NarutoUI 时）。
- 面板没有把画面盖暗。

---

## 阶段 5：管理界面重做（NarutoUI 5a + Lighto 5b）

目标：用新组件和编辑会话重做主界面。

### 5a 先补两个组件（NarutoUI）

````text
【阶段 5a：补两个组件】（仓库：NarutoUI）

只做这两个，并挂到阶段 2 的演示页里当场验证：
1. `MuiMasterDetail`：左右两栏，master(View) / detail(View) / showDetail(View) / clearDetail() /
   emptyDetail(CharSequence)。比例和最小宽度可配置，默认约 4:6。窗口很窄时退化成上下堆叠即可，
   不做复杂响应式。
2. `MuiChipGroup`：基于现有 MuiChip，支持单选和多选，options(List<...>) / selected(...) /
   onChanged(...)，编程式设置选中不触发回调。

约束同阶段 2：向后兼容、翻译键或字面文本、英文 Javadoc、shimmer 默认 NEVER。
不要动 Lighto。
````

### 5b 重写界面（Lighto）

````text
【阶段 5b：管理界面重做】（仓库：Lighto）

前提：1–4 与 5a 已完成。先通读 LightColorEditSession、LightColorRecord、阶段 2 / 5a 的新组件，
以及现有 LightColorEditor。

请重写 me.kall.lighto.editor.LightColorEditor（入口 open(@Nullable Screen parent) 和
open(parent, Block) 保持不变），实现：

1. 整体：单页主从布局（MuiConfigScreen 的 singlePage + customPage，或你认为更合适的方式并说明
   理由）。pauseGame(false)。不再有 Apply / Revert，改动实时生效，关闭即保存，不弹「未保存」。
   但「放弃本次会话的全部修改」（discard）必须显眼地放在顶栏，因为自动保存意味着误操作会落盘。

2. 左栏（master）：
   - 顶部 MuiSearchField（匹配显示名和 id）。
   - MuiChipGroup 筛选：全部 / 已自定义 / 未上色的灯 / 滤光。
     「未上色的灯」= 注册表中默认状态发光等级 > 0 且不在合并发光表里的方块。
   - 模组命名空间下拉（MuiDropdown）。
   - MuiLazyList 展示结果，每行：色块、显示名、id、状态徽标（默认/已修改/已添加/已屏蔽/API 锁定）、
     角色徽标（灯/滤光）。修改某个方块只 refreshRow，不重建列表、不丢滚动位置。
   - 列表顶部提供添加入口：手持方块、准星指向的方块、按 id 输入（保留现有三种能力）。

3. 右栏（detail）：
   - 方块名、id、发光等级；默认不发光时提示「此方块不发光，颜色不会生效」。
   - 发光色：内嵌 MuiColorPicker（关闭 Alpha、预设、最近使用）；改色调 setEmitterColor，
     拖动用合并键。
   - 「扩散强度」滑条（0–2），旁边一句话说明它的真实语义（影响传播距离和颜色浓度，不改变亮度）。
   - 滤光角色：开关 + 颜色（同一个取色器）。
   - 按钮：恢复默认、屏蔽（轻量二次确认）、复制颜色、粘贴颜色。
   - API 锁定的方块：控件置灰并提示「由其他模组指定，编辑器无法覆盖」。
   - 未选中时 emptyDetail 占位文字。

4. 顶栏：「撤销 / 重做」（按 canUndo/canRedo 置灰）、导出资源包、重置全部（确认）、
   放弃本次会话的全部修改（确认）、打开配置文件夹（不可行就不做）。
   导出沿用 LightColorStore.exportPack，导出的是当前会话后的用户层。

5. 键盘：Ctrl+Z 撤销，Ctrl+Y 或 Ctrl+Shift+Z 重做。先确认 Modern UI 的按键接入方式；
   若需要改 NarutoUI，先告诉我，不要擅自改。

6. 最近使用色：存 config/lighto/editor_state.json（上限 16 个），读写失败不能影响编辑器。

7. 性能：搜索防抖；打开界面不得一次性构建全部行；500+ 方块仍流畅。

8. 清理：移除旧实现中不再使用的方法；清理 en_us / zh_cn 里不再使用的键，补齐新键。

不要做：阶段 6 的图标、建议色、衰减预览。

按「通用前置」的汇报格式回复。
````

**验收清单**

- `/lighto editor` 打开后搜索、筛选、选中、改色都不卡；改色时世界里的灯实时变色。
- 拖动色轮时画面持续更新，松手后撤销一次回到拖动前的颜色（而不是回退一小段）。
- 切到「未上色的灯」能看到模组里发光但未配置颜色的方块。
- 关闭重进修改仍在；「放弃本次会话的全部修改」能回到打开前的状态。
- API 注册的方块控件置灰并有提示。

---

## 阶段 6：方块图标、建议色、衰减预览（Lighto）

````text
【阶段 6：方块图标、建议色、衰减预览】（仓库：Lighto）

前提：阶段 5 已完成。先通读 Chroma、ChromaSampler、ColorLightEngine.seed / processIncrease /
computeMeta、ColorLightColors.extraAttenuation / attenuationPacked，以及阶段 5 的界面。

请实现（都放在 me.kall.lighto.editor 包内，遵守隔离规则）：

1. 贴图读取：对方块默认状态取粒子贴图
   （Minecraft.getInstance().getBlockRenderer().getBlockModelShaper().getParticleIcon(state)）并读像素。
   先确认当前版本有哪些公开的读取方式；如果必须引入 access transformer 或访问器 mixin，
   先停下来告诉我。注意：AT 对 Minecraft 自己的类有效（之前踩过的坑是 AT 对 mod 依赖无效）。

2. 方块图标：列表行和详情顶部显示粒子贴图缩略图（首帧、最近邻缩放）。做缓存，注意 Modern UI
   Image 的生命周期（界面销毁时释放、限制同时创建数量、打开界面不要一次解码几百张）。
   读取失败显示色块占位。

3. 建议色（纯函数，单独成类）：
   - 只统计 alpha 足够的像素，按「饱和度² × 明度」加权平均（HSV 或 OKLab 二选一并说明）。
   - 结果归一化：最大通道拉到 255，只保留色相和饱和度。原因：seed 每通道等级正比于
     「发光等级 × 通道值/255 × 扩散强度」，颜色偏暗会直接缩短传播距离。
   - 饱和度过低时返回暖白并标记「低置信」。
   - 动画贴图只取第一帧。

4. 界面接入：详情里加「建议颜色」按钮（预览后确认应用，走会话，可撤销）；
   「未上色的灯」筛选下加「为全部填充建议色」，确认并显示数量，作为一次分组撤销。
   低置信的条目默认不批量填充，说明你如何处理。

5. 衰减预览 `LightFalloffPreview`（自绘 View）：
   - 画一排格子表示距光源 0–15 格的实际色调。Chroma.normalize / Chroma.blend 已经是
     public static，直接调用；ColorLightEngine.seed 的取整那三行请抽成
     `public static int seedLevel(int emission, int channel, float brightness)` 供两边共用，
     保证引擎行为不变。每格衰减按 max(1, lightBlock)（空气按 1），亮度按原版等级/15 缩放。
   - 切换项「白天（天空光 15）」，展示 sky_influence 冲淡颜色的效果。
   - 放在详情的取色器下方，随颜色和扩散强度实时更新。

6. 提示：发光等级很低时说明「每通道最多只有 N 级，颜色会比较暗」，走翻译键。

按「通用前置」的汇报格式回复，并在「遗留问题」里写明建议色在哪些方块上可能不准
（动画贴图、多层模型、发光层等）。
````

**验收清单**

- 列表和详情里能看到方块小图标，打开界面不明显卡顿，反复开关不泄漏。
- 对几个模组灯点「建议颜色」，色相与外观大致吻合；全部填充后撤销一次可整体回滚。
- 衰减预览与实际游戏中的渐变大致一致；切换「白天」后颜色被冲淡。

---

## 阶段 7：收尾与审查（Lighto，必要时涉及 NarutoUI 的小清理）

````text
【阶段 7：收尾与审查】（仓库：Lighto，必要时涉及 NarutoUI）

对整个重做做一次审查和收尾，不新增功能：
1. 隔离规则检查：搜索确认 me.kall.narutoui 的引用只出现在「界面上屏」的类里；确认数据层
   （LightColorTable / LightColorEditSession / EditHistory / 命令）没有 NarutoUI 引用；
   确认所有会触达编辑器的入口（命令、按键、ConfigScreenFactory、Embeddium 入口）都有
   ModList 检查，且没装 NarutoUI 时不会加载编辑器类。
2. 线程与生命周期检查：引擎写操作只在主线程；刷新队列、编辑会话、自动保存定时任务、
   图标缓存、最近使用色文件在世界卸载 / 界面关闭 / 游戏退出时都被正确清理；
   没有残留回调或未关闭的 Image。
3. 清理死代码和未使用的翻译键，确保 en_us 与 zh_cn 的键集合一致。
4. 整理 /lighto 下的子命令：列出 refresh、edit ... 等调试命令，建议保留哪些、删除哪些，
   先别删，等我决定。
5. 在 README 里补充编辑器的使用说明（README 已存在，改它不要新建）。
6. 完整构建两个项目并汇报结果，列出仍然存在的警告。
7. 给出覆盖全部阶段的最终手动回归清单。

按「通用前置」的汇报格式回复。
````

---

## 附：语义备忘（给执行者，避免反复解释）

- **原始等级（emission）**：方块 `getLightEmission`，原版光照引擎用它决定照亮范围，Lighto 不改。
- **色度等级（packed）**：每格 RGB 各 4bit，引擎 BFS 传播的结果，最终乘进顶点色。
- **扩散强度（原 brightness，0–2）**：乘在整色等级上，`reach = min(15, round(emission × max(通道)/255 × 强度))`，
  其余通道按 `reach × 通道 / max(通道)` 分配。它不改变 emission，所以不改变原版照亮范围。
- **遮光（lightBlock）**：每格额外衰减 `max(1, lightBlock)`。
- **滤色（filter）**：光进入该格时把滤色方块的色相混进去（`ColorLightEngine.tint`），而不是扣掉它不带的通道；
  这样绿玻璃后面的红石火把才会变黄。结果会缩放到光进入时的等级，玻璃墙不会延长传播距离。
- **resetToDefault**：删除用户层里这一条，露出资源包/内置值。
- **mask**：在用户层写 `null`，该方块完全不参与染色（包括下层给的默认值）。

---

## 实施进度（2026-11-28）

阶段 1–7 已全部实现，两个项目都能 `gradlew build` 通过。与本文档的差异与关键实现选择：

**阶段 2（NarutoUI）**
- 新增 `MuiColorPicker`（内嵌取色器：色轮/亮度/Alpha、HEX、预设、最近使用、复制/粘贴）、
  `MuiSearchField`（200ms 防抖）、`MuiLazyList`（ListView + BaseAdapter，`refreshRow` 只绑一行）、
  `MuiBadge`，以及阶段 5a 的 `MuiMasterDetail`、`MuiChipGroup`。
- 色轮/渐变条抽成 `mui.color.MuiColorWheel` / `MuiColorSlider`。`MuiColorPickerOverlay` 没有整体改成
  「包装 MuiColorPicker」：旧构造器保持原有外观，只有传 `Options`（HEX/预设/最近/关 Alpha）时才用
  内嵌取色器，这样验收要求的「旧覆盖层外观不变」和「共用色轮」同时成立。
- 演示页 `/narutoui_dev editor`（`DevEditorComponentsFragment`）。

**阶段 3（Lighto 数据层）**
- `LightColorLayer` 新增 tag 层（发光/滤光、显式删除 tag）；**读取时不再展开**，`LightColorTable.merge`
  时才展开，显式方块永远胜过同层的 tag 条目。
- `TagsUpdatedEvent` 后 `republish()`，并在已有色度时 `rescan()`，修掉了启动期 `#tag` 被丢弃的问题。
- `LightColorRecord` / `LightColorTable.describe(Block)` / `describeAll()`；`ColorLightColors` 增加
  `isEmitterApiControlled` / `isFilterApiControlled` / `emitterColor` / `filterColor`。
- `EditHistory`（纯 Java，合并键 + 分组）和 `LightColorEditSession`（实时发布、`changedBlocks` 求差、
  `refreshBlocks`、1 秒防抖自动保存、关闭/卸载 flush、`discard`）。
- `/lighto edit set|undo|redo|reset|mask`；旧编辑器的 apply 改为走会话（该界面随后被阶段 5 整体重写）。

**阶段 4（快速浮窗）**
- 浮窗用 `MuiConfigScreen.builder(...).singlePage().pauseGame(false).contentWidth(0)` +
  `customPage` 实现：页面工厂返回一个右对齐、可滚动面板，所以不需要给 Builder 加
  `contentAlignment`。只把 `MuiBackground.transparent()` 改成了 public。
- 按键 `key.lighto.quick_color` 默认不绑定；`/lighto quick` 等价；没装 NarutoUI 时聊天栏提示。
- 模组列表的「配置」按钮通过 `ConfigScreenHandler.ConfigScreenFactory` 打开完整编辑器，且只在装了
  NarutoUI 时注册。Lighto 的三个 TOML 设置仍然没有界面，这个按钮不假装能改它们。
- Embeddium 选项页没有加入口：它的选项 API 没有干净的位置放一个动作按钮，按文档要求没有 hack。

**阶段 5（管理界面）**
- 完整重写 `LightColorEditor`：单页自定义布局 = 顶栏（撤销/重做/导出/全部重置/放弃会话/完成）+
  `MuiMasterDetail`（左：搜索、状态 chips、命名空间下拉、手持/准星/按 id 添加、懒加载列表；
  右：发光/滤光角色切换、同一个取色器、扩散强度、滤光开关、恢复默认/屏蔽）。
- 破坏性操作（全部重置、放弃会话、屏蔽）用「点两次确认」代替对话框，第二次点击窗口 3 秒。
- 列表行只刷新自己（`Entry.record` 可变 + `MuiLazyList.refreshRow`），改色不重建列表、不丢滚动位置。

**阶段 6（图标/建议色/预览）**
- 图标：方块粒子贴图（`BlockModelShaper#getParticleIcon`）→ `NativeImage` → `Bitmap(RGBA_8888)` →
  `Image`，96 条 LRU，淘汰时 `close()`，界面关闭时清空；列表/详情按需创建。
- 建议色：alpha 足够像素按 `饱和度² × 明度` 加权，结果把最大通道拉到 255；饱和度过低返回暖白并标记
  低置信（批量填充会跳过）。动画贴图取第一帧。
- 衰减预览：`ColorLightEngine.seedRgb` 抽成 public static，预览与引擎共用；`Chroma.normalize/blend`
  直接用；带「按白天预览」开关。
- 低发光（≤3 级）时详情里给出「每通道只有几档」的提示。

**阶段 7（收尾）**
- 隔离检查通过：`me.kall.narutoui.*` 只出现在 `me.kall.lighto.editor` 的 `LightColorEditor` 和
  `LightoQuickPanel`；数据层（color 包、EditHistory、LightColorEditSession、EditorState、命令）零引用。
- en_us 与 zh_cn 键集合一致；README 增加「编辑器」一节和新的命令表。
- `/lighto` 现有子命令：`status`、`rescan`、`reload`、`colors reload`、`refresh`、`verify`、
  `quick`、`editor`、`edit set|undo|redo|reset|mask`。建议正式版保留 `quick`、`editor`、`edit`、
  `rescan`、`reload`；`refresh`/`verify`/`status` 作为调试入口保留，是否删除等决定。

