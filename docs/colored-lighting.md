# Lighto：客户端彩色光照实现方案

> 研究对象：Minecraft 1.20.1 客户端光照链路、Emberbium 0.3.32-beta.122（Embeddium / Sodium 血统）、Emberlens 1.8.11（Oculus / Iris 血统）。
> 结论基于对 `emberbium-1679656-9845184.jar`、`emberlens-1688083-9845181.jar` 的反编译，以及 1.20.1 mojmap 反编译源码。
> 结论：**不改 Emberbium / Emberlens，Lighto 独立实现，只做兼容注入。**

---

## 0. 结论摘要

1. 三条渲染链路（原版、Emberbium 无光影、Emberlens+光影包）**唯一都还活着、且都参与最终像素的通道，是顶点的 `Color` 属性**。
2. 因此采用 **"强度 / 色度解耦"**：
   - 强度与传播距离 **完全沿用原版光照引擎**（block light 0–15 的 16 级）；
   - 自己只维护一份 **RGB 色度场**（每体素 3 个 5bit 通道，BFS 传播，衰减规则对齐原版）；
   - 渲染时把"归一化后的色度"乘进顶点色，由 `lightmap` 继续提供亮度。
3. 这样做的好处：**零顶点格式改动、零 shader 改动、光影包自动兼容**、不需要服务端、不会与原版光照打架。
4. 不建议把 Emberbium/Emberlens 直接 fork 进来做"真 RGB 替换 lightmap"的方案：见 §7 的否决理由。

---

## 1. 实证：原版 1.20.1 的光照链

### 1.1 亮度来源：16×16 的 lightmap 贴图

`net.minecraft.client.renderer.LightTexture`：

- 构造时 `new DynamicTexture(16, 16)`，注册为 `"light_map"`，即 **一张 16×16 的 RGB 动态贴图**；
- 每 tick `tick()` 置脏，`updateLightTexture(float partialTick)` 在 CPU 上重画 256 个像素，**每个像素的坐标就是 `(blockLight, skyLight)`**：

```java
// LightTexture.updateLightTexture
for (int i = 0; i < 16; i++)          // i = skyLight 0..15
  for (int j = 0; j < 16; j++) {      // j = blockLight 0..15
      float f8 = getBrightness(dimensionType, i) * skyFactor;
      float f9 = getBrightness(dimensionType, j) * blockFlicker;
      float f10 = f9 * ((f9 * 0.6F + 0.4F) * 0.6F + 0.4F);  // 暖色 G
      float f11 = f9 * (f9 * f9 * 0.6F + 0.4F);             // 暖色 B
      lightPixels.setPixelRGBA(j, i, 0xFF000000 | b<<16 | g<<8 | r);
  }
```

关键点：
- **方块光本身已经是暖色**（r=1, g≈0.9, b≈0.8 附近的曲线），所以"火把是白色"在原版里其实是"暖白"；
- 这张图只有 256 个格子，**无法表达"空间上不同的颜色"**——这就是原版无法彩色光照的根本原因；
- `pack(block, sky) = block << 4 | sky << 20`，`block(p) = (p & 0xFFFF) >> 4`，`sky(p) = p >> 20 & 0xFFFF`。

### 1.2 逐顶点取光

`LevelRenderer.getLightColor(BlockAndTintGetter, BlockState, BlockPos)`：

```java
if (state.emissiveRendering(world, pos)) return 15728880; // 0xF000F0 全亮
int sky   = world.getBrightness(LightLayer.SKY, pos);     // 0..15
int block = Math.max(world.getBrightness(LightLayer.BLOCK, pos), state.getLightEmission(...));
return sky << 20 | block << 4;                            // 打包进 UV2
```

顶点格式 `DefaultVertexFormat.BLOCK` 里 `UV2` 就是 `SHORT × 2`（block, sky 各占 16 位，实际用 0–240）。

### 1.3 平滑光照（AO）与 lightmap 的混合

`ModelBlockRenderer.AmbientOcclusionFace` 对每个顶点取中心 + 4 边 + 4 角的 9 个采样点，按形状权重混合：

```java
this.lightmap[remap.vert0] = this.blend(l, i, j1, i3);       // 4 个方向取平均
private int blend(int a,int b,int c,int d) {
    ...
    return a + b + c + d >> 2 & 16711935;                    // 0x00FF00FF：两个 16 位通道分别平均
}
```

最终 `putBulkData(..., red, green, blue, lightmap[4], overlay, ...)`：**颜色（生物群系 tint）与光照是两条独立通道**。

### 1.4 采样发生在这个阶段：顶点着色器

`assets/minecraft/shaders/core/rendertype_solid.vsh`：

```glsl
in vec4 Color; in ivec2 UV2;
uniform sampler2D Sampler2;               // = LightTexture
vertexColor = Color * minecraft_sample_lightmap(Sampler2, UV2);
```
`rendertype_solid.fsh`：`color = texture(Sampler0, texCoord0) * vertexColor * ColorModulator;`

**注意：1.20.1 没有 `lightmap.fsh`，采样在 vsh 里，且乘进 `vertexColor`。** 这条事实决定了整个方案的上限。

---

## 2. 实证：Emberbium（Sodium 血统）的区块光照

### 2.1 光照缓存：一个 int 打满

`model/light/data/LightDataAccess#compute`：

```java
return packFC | packFO | packOP | packEM | packAO(ao) | packLU(lu) | packSL(sl) | packBL(bl);
//  31     30     29     28    12..27      8..11      4..7      0..3
```

`ArrayLightDataCache` 用 `int[8000]` 缓存。**没有空位放颜色**，这是不能"顺手在光照缓存里塞 RGB"的原因。

### 2.2 平滑光照：9 点采样 + 权重

`SmoothLightPipeline#calculate` → `AoFaceData#initLightData`：取中心、4 边、4 角共 9 个 `LightDataAccess` 结果，算出每个角的 `lm[4]`（打包的 block/sky，0–240）与 `ao[4]`；再按四角权重混合：

```java
float sl = faceData.getBlendedSkyLight(w);
float bl = faceData.getBlendedBlockLight(w);
out.br[i] = ao;
out.lm[i] = getLightMapCoord(sl, bl);   // ((int)sl & 0xFF) << 16 | (int)bl & 0xFF
```

`QuadLightData` 只有两个数组：`float[4] br`（AO×面朝向）与 `int[4] lm`（光照坐标）。

### 2.3 顶点格式：20 字节，颜色通道已被占满但可乘

`CompactChunkVertex`：

| 偏移 | 属性 | 内容 |
|---|---|---|
| 0 | `POSITION_MATERIAL_MESH` | 3×u16 位置 + 材质 + section |
| 8 | `COLOR_SHADE` | **ubyte4：RGB = 生物群系 tint，A = AO 阴影** |
| 12 | `BLOCK_TEXTURE` | 2×u16 |
| 16 | `LIGHT_TEXTURE` | 2×u16 = (block, sky) |

`BlockRenderer#writeGeometry`（关键注入点）：

```java
out.color = this.colorEncoder.writeColor(
        ModelQuadUtil.mixARGBColors(colors[srcIndex], quad.getColor(srcIndex)), light.br[srcIndex]);
out.light = ModelQuadUtil.mergeBakedLight(quad.getLight(srcIndex), light.lm[srcIndex]);
```

`FluidRenderer` 同理（`writeColor(quadColors[i], light.br[i] * brightness)` + `out.light = lm[i]`）。

### 2.4 采样同样在顶点着色器，且绑定的是原版 lightmap

`assets/sodium/shaders/blocks/block_layer_opaque.vsh`：

```glsl
uniform sampler2D u_LightTex;
vec4 _sample_lightmap(sampler2D lm, ivec2 uv) {
    return texture(lm, clamp(uv / 256.0, vec2(0.5/16.0), vec2(15.5/16.0)));
}
v_Color = _vert_color * _sample_lightmap(u_LightTex, _vert_tex_light_coord);
```

`ChunkShaderInterface` 中：`bindTexture(LIGHT, TextureUtil.getLightTextureId())`——**就是 §1.1 那张 16×16 的 LightTexture**。

fsh 里 `diffuseColor.rgb *= v_Color.rgb; diffuseColor.rgb *= v_Color.a;`（RGB=tint，A=AO）。

### 2.5 网格构建时的世界快照

`world/cloned/ClonedChunkSection` 会把每个 section 的 `DataLayer`（block/sky 光）复制一份给网格线程；`WorldSlice#getBrightness` 读的就是这份快照。**这是彩色数据最自然的分层挂载点**（§5.5-A）。

### 2.6 失效与重建

`RenderSectionManager#scheduleRebuild(int x,int y,int z,boolean important)`、`markGraphDirty()`——网格是缓存的，颜色变化必须显式触发重建。

---

## 3. 实证：Emberlens（Iris/Oculus）怎么处理光照

### 3.1 无光影包时：它自己接管 terrain 程序，但依然采样 lightmap

`pipeline/SodiumTerrainPipeline` 内置的默认 vsh：

```glsl
uniform sampler2D lightmap;
vec3 _sample_lightmap(ivec2 uv) {
    return texture(lightmap, clamp(uv / 256.0, vec2(0.5/16.0), vec2(15.5/16.0))).rgb;
}
...
v_ColorModulator = _vert_color * vec4(_sample_lightmap(_vert_tex_light_coord), 1.0);
```
fsh：`diffuseColor.rgb *= v_ColorModulator.rgb;`

### 3.2 有光影包时：pack 的 shader 完全接管，但两个东西固定给它

`SodiumTerrainPipeline#patchShaders` 用 `TransformPatcher.patchSodium` 把 pack 的 `gbuffers_terrain` 改写成 Sodium 顶点格式，固定保留：

- `in ivec2 a_LightCoord;` → 转成 `gl_MultiTexCoord1`（pack 用它采样 `lightmap`）；
- `in vec4 a_Color;` → `gl_Color`。

绝大多数 pack 的写法是 `color.rgb = texture(gtexture, texcoord).rgb * gl_Color.rgb;` 之后再做自己的光照。**顶点色是唯一被所有 pack 无条件使用的通道。**

### 3.3 顶点属性枚举是可扩展的（但没必要用）

`net/irisshaders/iris/compat/sodium/mixin/vertex_format/MixinChunkMeshAttribute` 直接往 `ChunkMeshAttribute` 枚举里追加 `NORMAL / TANGENT / MID_TEX_COORD / BLOCK_ID / MID_BLOCK`。

说明"扩展顶点格式"技术上可行，但代价是：重排属性编号、与 Emberlens 的 mixin 顺序强耦合、每顶点 +4 字节带宽，且**收益为零**（见 §4.2）。

### 3.4 阴影 pass

`ShadowRenderer.ACTIVE` 时 terrain 用同一套顶点色渲染深度/反照率，lightmap 不参与。若不屏蔽，颜色会污染部分 pack 的彩色阴影。

---

## 4. 通道存活矩阵（方案推导的核心依据）

| 通道 | 原版 | Emberbium | Emberlens（无 pack） | Emberlens + pack |
|---|---|---|---|---|
| lightmap 16×16（block,sky） | ✅ Sampler2 | ✅ u_LightTex | ✅ lightmap | ✅ lightmap（pack 自采样） |
| 顶点 Color.rgb | ✅ | ✅ | ✅ | ✅ `gl_Color` |
| 顶点 Color.a（AO） | ❌（AO 在 brightness 里） | ✅ shade | ✅ | 取决于 pack |
| 顶点 UV2 其余位 | 已用满 | 已用满 | 已用满 | 已用满 |
| 自定义 uniform / sampler | ❌ | ❌ | ❌ | ❌（pack 不认识） |

**→ 唯一能同时穿过四列的，是 `Color.rgb` 的乘法。**

### 4.1 为什么不做"每顶点 RGB 真光照"（替换 lightmap 的方块光轴）

需要满足：shader 不再用 lightmap 的 block 分量，否则双重计光。而 pack 的 shader 我们改不了（几千个包）。绕开的办法只有把 block 分量置 0 再让 pack 只乘天空光——但 pack 会把 block=0 当作"纯天光"，其自带的 blocklight 着色/彩色光逻辑仍然会叠上来，观感不可控。

**结论：任何"替换强度"的方案都天然与光影包互斥。**

### 4.2 为什么不加一个 `a_LightColor` 顶点属性

- 顶点色 RGB **本来就没有被 AO 占用**（AO 在 alpha），乘进去与单独属性的数学结果一致；
- 8bit 精度两者相同；
- 但改格式要动 Emberbium 的 `GlVertexFormat`/`CompactChunkVertex` 和 Emberlens 的属性绑定，**升级即碎**。

---

## 5. 方案：强度 / 色度解耦

### 5.1 总览

```
方块状态 ──► LightColorRegistry（颜色表 / 数据包 / API）
                  │
                  ▼
       ColorLightEngine（客户端 BFS，3 通道 nibble）──► ColorSection（每 section 稀疏存储）
                  │                                          │
                  │ 颜色变化                                   │ 网格线程快照
                  ▼                                          ▼
       标记 section 重建 ─────────────────────► 顶点色 tint（Sodium / 原版 / 实体）
                                                             │
                                          lightmap 继续提供强度 ─┘
```

### 5.2 数据模型

```java
// 每个 section 一份，稀疏分配：只有被光照到的 section 才 new
final class ColorSection {
    final short[] data = new short[4096];   // r | g<<4 | b<<8，0 表示无颜色
}
```

- 每体素 3×5bit = 15bit，`short` 装得下；
- 8 KB / section；**只有存在彩色光的 section 才分配**，纯地形/空气 section 不分配（否则 33×33×24 个 section 会吃掉 200MB）；
- 与 vanilla `DataLayer` 一一对应，生命周期跟随 `LevelChunkSection`。

### 5.3 传播

刻意**复刻原版 block light 的规则**，只是变成 3 通道：

- 种子：section 载入时扫描 4096 个方块，`state.getLightEmission() > 0` 的取颜色；
- 初始等级：`reach = min(31, round(emission * max(color) / 255 * spread * 2))`，每格衰减 2 个单位，所以实际传播距离仍是 15 格；各通道按 `color_c / max(color)` 分配，让暗色光传播得更近（纯红 30 级、半亮红 15 级）。上限整色一起夹，不逐通道夹，否则暗通道会在亮通道顶满后继续上升，把颜色拉白；
- 步进：`level_c -= max(1, state.getLightBlock())`，不透明方块不传播；
- 合并：**每通道取 max**（和原版一致），这样两个光源交叠时 R 与 B 各自保留自己的距离场，不是简单平均；
- 增/减量队列：`increase` / `decrease`（复刻 `LightEngine` 的 removal 标记法），支持放置/破坏/区块跨界；
- 滤色：光进入带滤色属性的方块（染色玻璃等）时被**染色**，不是按通道吸收。吸收没法表达玻璃该有的效果——纯红减掉绿还是纯红（红火把透过绿玻璃看起来没变化），白光也永远不会变成玻璃的颜色。所以改成：光保留自己的通道（按饱和度加权），滤色块再按光的亮度把自己的色相加进去。红火把透绿玻璃 = 黄，白火把透绿玻璃 = 绿，接近透明的滤色块几乎不改变光。

**与 vanilla 的关系：只借色，不借亮度。** 渲染时仍然用 vanilla 的 block light 作为强度，因此：

- 永远不可能比原版更亮/更暗（不会破坏玩法直觉）；
- 我们算错（比如某个 mod 用非标准光源）最多是"少了颜色"，不会出现"黑块/亮块"；
- 不需要服务端同步，不碰存档。

### 5.4 着色权重

采样点得到 `(r,g,b)` 与 vanilla 的 `(bl, sl)`（均为 0–240）：

```java
float blN = bl / 240f, slN = sl / 240f;
float chromaMax = max(r, max(g, b));
vec3 chroma = chromaMax > 0 ? vec3(r,g,b) / chromaMax : vec3(1);   // 归一化，只保留色相
float w = blN / max(1e-4f, blN + slN);        // 天空光为主的地方不染色（白天室外不会发红）
w *= smoothstep(0f, 0.25f, blN);              // 极弱光处淡出，避免"黑暗里泛色"
vec3 tint = mix(vec3(1), chroma, w * strength);
```

再乘一个 **参考白校正**：原版 lightmap 的方块光本身就是暖色，所以颜色表里"火把 = 1,1,1"表示"不改变原版暖白"，其它颜色都相对它定义；否则红火把会被 lightmap 的暖色再推一次，偏橙。

### 5.5 渲染接入点

#### A. Emberbium 区块地形（主路径）

1. `ClonedChunkSection` 增加 `ColorSection` 克隆（和 `copyLightArray` 同源，保证网格线程读到一致快照）；
2. `WorldSlice` 增加 `getChroma(x,y,z)`，与 `getBrightness` 同一套 `isInside` / `getLocalSectionIndex` 逻辑；
3. `AoFaceData` 增加 `float[] cr,cg,cb`，在 `initLightData` 里对同样的 9 个位置取色度，用 `getBlendedBlockLight` 同款权重混合；
4. `QuadLightData` 增加 `int[] chroma`（ARGB 或 RGB8）；`SmoothLightPipeline` 的 `applyAlignedPartialFaceVertex` / `applyInsetPartialFaceVertex`（含 `n1*d1 + n2*d2` 插值）与 `FlatLightPipeline` 填充；
5. `BlockRenderer#writeGeometry`：

```java
int c = ModelQuadUtil.mixARGBColors(colors[srcIndex], quad.getColor(srcIndex));
c = ColorMath.multiplyChroma(c, light.chroma[srcIndex]);   // 注意：colors[] 是缓存数组，不能原地改
out.color = this.colorEncoder.writeColor(c, light.br[srcIndex]);
```
6. `FluidRenderer` 同位置同样处理；
7. `LightMode.FLAT`（无 AO 的方块、发光方块）退化为整面一个采样值；`unpackEM` 为真的面 tint = 白。

#### B. 原版路径（没有 Emberbium，或用 `BlockRenderDispatcher` 单独渲染的方块）

- `ModelBlockRenderer.AmbientOcclusionFace#blend` 旁边同步混合色度（同样的 `f13..f28` 权重），乘进 `putBulkData(..., red, green, blue, ...)`；
- `LiquidBlockRenderer`、`ModelBlockRenderer` 的无 AO 分支取单点色度。

这样"手持方块 / 方块实体 / 破坏动画"也一致。

#### C. 实体、粒子、掉落物（第二阶段）

不改 shader：包一层 `VertexConsumer`。

```java
// mixin: EntityRenderDispatcher#render / ParticleEngine#render / RenderBuffers#bufferSource
VertexConsumer wrap(VertexConsumer vc, Level level) {
    return new ChromaVertexConsumer(vc, level);   // 拦截 vertex(x,y,z) 记录位置，color() 时乘 tint
}
```
因为 `vertex()` 一定在 `color()` 之前被调用，可以做到**逐顶点**（1 格分辨率）而不是整只实体一个颜色。

#### D. 光影包

- 无 pack：Emberlens 的默认 terrain vsh 已经把 `gl_Color` 乘进 `v_ColorModulator`，自动生效；
- 有 pack：pack 自己乘 `gl_Color`，自动生效；
- 阴影 pass：实体默认仍带色；`tint_shadow_pass = false` 时跳过，避免彩色阴影污染。地形顶点色是烘进网格的，无法按 pass 切换。

#### E. 失效与重建

- `ClientLevel#setBlocksDirty`（客户端方块变更入口）→ 比较 `getLightEmission`/`getLightBlock`，变化则重算该点 ±15 格内的色度；
- Forge `ChunkEvent.Load/Unload` → 建/拆色度 section（卸载 3×3×3 邻域需要跨界的重传播）；
- 色度变化 → Emberbium `RenderSectionManager#scheduleRebuild` / 原版 `LevelRenderer#setSectionDirty`；
- **限流**：每帧最多重建 N 个 section，且只有当"四角色度差 > 阈值（如 8/255）"才真正重建，避免火把连锁触发上百个 section 重建。

---

## 6. 工程落地

### 6.1 模块

```
me.kall.lighto
├─ Lighto                       入口、配置、事件
├─ color/
│   ├─ LightColorRegistry       方块 → 颜色；数据包 + API
│   ├─ ColorSection             4096 × 3×nibble
│   ├─ ColorLightStorage        SectionPos → ColorSection（稀疏）
│   └─ ColorLightEngine         BFS 增/减量队列、滤色
├─ render/
│   ├─ ColorSampler             归一化 + 权重 + 参考白校正
│   └─ ChromaVertexConsumer     实体/粒子用
├─ compat/
│   ├─ embeddium/               ClonedChunkSection / WorldSlice / AoFaceData / BlockRenderer / FluidRenderer
│   ├─ vanilla/                 ModelBlockRenderer / LiquidBlockRenderer
│   └─ iris/                    ShadowRenderer 判定（软依赖）
└─ mixin/                       全部 @Pseudo + ModList.isLoaded 守卫
```

### 6.2 配置

`config/lighto.json`：`enabled`、`strength`（0–1）、`skyWeight`、`entityLights`、`shadowPassTint`、`perDimension`。

颜色数据（可被资源包覆盖，和 Colored Lights 的做法一致）：

```json
// assets/lighto/light_colors.json
{ "replace": false,
  "colors": {
    "minecraft:torch":           "#ffffff",   // 相对原版暖白 = 不变
    "minecraft:soul_torch":      "#4fd8ff",
    "minecraft:redstone_lamp":   "#ff5540",
    "minecraft:sea_lantern":     "#d8fff4",
    "minecraft:amethyst_cluster":"#b07cff",
    "minecraft:glowstone":       "#ffe6b8",
    "minecraft:lava":            "#ff9440",
    "#lighto:filters/red":       "#ff3030"
  }}
```

内置默认只覆盖原版方块；其它 mod 通过 JSON 或 `LightoAPI.register(BlockState, color)` 注册。

### 6.3 调试

- `/lighto overlay` 把色度场画成发光方块（世界内可视化）；
- `/lighto dump` 导出某 section 的 16×16 色度切片；
- F3 面板：active sections、BFS 步数/帧、重建队列长度。

---

## 7. 为什么"独立实现 + 只做兼容"，而不 fork

1. **fork Emberbium 无处可改**：它的光照数据是一个打满 32 位的 int，顶点格式 20 字节无冗余，真正的改动点只有"重建时多乘一个 tint"——这用 mixin 就够，改动量 < 200 行，不构成 fork 理由。
2. **fork Emberlens 无收益**：只要颜色走顶点色，任何 pack 都自动兼容；若走"patch 每个 pack 的 shader"则永远追不上包更新。
3. **维护成本**：Emberbium 是面向所有玩家的性能 mod，塞特性会破坏其定位；Lighto 作为独立 mod 还能顺带支持 Embeddium/Rubidium 上游与纯原版。
4. **什么时候才需要 fork**：若将来要做 §8 的"per-pixel 3D 光场"，需要在 Emberbium 侧加采样器绑定、在 Emberlens 侧改默认 terrain 程序与 pack 的注入点——那时用可选插件模块（`lighto-iris-hook`）实现，而不是常驻 fork。

---

## 8. 被否决的备选方案

| 方案 | 否决理由 |
|---|---|
| 服务端 RGB 光照引擎（RPLE 路线） | 需要改光照存储与同步协议，只能作用于自己的服务端；与"客户端效果"目标不符 |
| 三通道全量替换 lightmap 的强度 | 必须改所有 terrain shader（含任意光影包），兼容性归零 |
| fork Emberbium 加 `a_LightColor` 属性 | +20% 顶点带宽、与 Emberlens 的属性编号耦合，数学上与顶点色等价 |
| 每帧全局色调（把 lightmap 乘一个"主色"） | 无空间分辨，一个红火把会把整片区域染红 |
| 3D 光场贴图 + 片元采样 | 观感最好，但要求 patch terrain shader；只在"无光影包"模式可作为可选增强（§9 阶段 5） |
| 只做"每区块四角色度"（Colored Lights 路线） | 可作降级档：实现更省，但区块内部颜色是双线性插值，火把靠墙时糊得厉害；本方案的"每体素场 + AO 权重"是同思路的精度升级版 |

---

## 9. 分阶段

**P0 引擎（无可视效果）**
- `ColorSection` / `ColorLightStorage` / BFS（增、减、跨界）；
- 颜色表 + 数据包加载；
- `/lighto overlay` 可视化验证传播、滤色、跨界正确。

**P1 Emberbium 地形（主体验）**
- `ClonedChunkSection` 快照 + `WorldSlice#getChroma`；
- `AoFaceData` / `QuadLightData` / `SmoothLightPipeline` / `FlatLightPipeline`；
- `BlockRenderer` / `FluidRenderer` 乘 tint；
- 重建限流与"阈值才重建"。

**P2 原版路径**
- `ModelBlockRenderer` + `LiquidBlockRenderer`；覆盖无 Emberbium、手持方块、方块实体。

**P3 实体 / 粒子 / 掉落物**
- `ChromaVertexConsumer`（逐顶点 tint）。

**P4 观感打磨**
- 参考白校正、sky 权重曲线、染色玻璃滤色、发光方块白化、光影阴影 pass 开关；
- 配置界面 / 命令 / 性能统计。

**P5（可选）无光影包的 per-pixel 模式**
- 自建 3D 光场贴图（半径 96–128 格，RGBA8，约 8–16MB，跟随时环形滚动）；
- 仅 patch Emberbium 的 `block_layer_opaque` 与 Emberlens 的默认 terrain 程序；
- 检测到 pack 时自动退回 P1 的顶点 tint。

### 验收标准

1. 红石火把照亮的房间，墙面呈红色，且远处渐隐为黑而非灰白；
2. 红 + 蓝相邻时交界处自然过渡为紫，不出现"整块变色"；
3. 白天室外 sky=15、block=0 的区域 **完全不受**附近彩色光源影响；
4. 染色玻璃后方的光色正确偏移；
5. 与 Emberbium + Emberlens（Complementary / BSL / Photon）同时开启时无编译错误、无缺失光照、无闪烁；
6. 放置/破坏光源时区块重建数受控（单次操作 < 32 个 section）；
7. 与光影包的阴影 pass 无异常；`tint_shadow_pass = false` 时阴影不因 tint 变色。

---

## 10. 风险与对策

| 风险 | 对策 |
|---|---|
| 顶点色被 pack 当作"材质自发光"使用 | 提供 `strength` 与"仅无 pack 时启用"开关 |
| 原版暖色 lightmap 造成二次偏色 | 颜色表以"火把=白"为基准的参考白校正 |
| 区块未加载时跨界传播缺失 | 未加载 section 视为"不透明"，加载后对 3×3×3 邻域重传播 |
| 大量光源导致重建风暴 | 变化阈值 + 每帧预算 + 合并同帧请求 |
| 与其它改 `ModelBlockRenderer`/Sodium 的 mod 冲突 | 注入点选在返回值/局部变量层，`@Pseudo` + 优先级 + 冲突时自动降级为"仅原版路径" |
| 内存 | 稀疏分配 + section 卸载即释放；上限保护（如 4096 个 active section） |

---

## 11. 实现状态（2026-11-28）

P0–P3 已落地并通过 `gradlew build`，产物 `build/libs/lighto-1.20.1-1.0.1.jar`。

| 阶段 | 状态 | 落地方式 |
|---|---|---|
| P0 引擎 | 完成 | `color/` 下的 `ColorLightEngine`（3 通道 BFS、增/减量、跨 section、滤色）、`ColorStorage`（CHM 发布不可变快照）、`ColorLightColors` + `LightColorReloadListener`（数据包） |
| P1 Emberbium 地形 | 完成 | `SmoothLightPipeline`/`FlatLightPipeline` 末尾填 `QuadLightData.lighto$chroma`；`BlockRenderer.writeGeometry`/`FluidRenderer.updateQuad` 乘进顶点色；`WorldSlice` 复制 section 快照 |
| P2 原版路径 | 完成 | `ModelBlockRenderer.putQuadData` 统一入口乘色度（AO 与无 AO 两条路都经过它） |
| P3 实体/方块实体/粒子 | 完成 | `EntityRenderDispatcher` / `BlockEntityRenderDispatcher` 包装 `MultiBufferSource`；`ParticleEngine.render` 里按 `Particle.render` 粒度逐粒子包 `VertexConsumer` |
| P4 打磨 | 部分 | 滤色、重建限流、`/lighto status|rescan|reload`、配置项；**阴影 pass 开关已做** |

### 与原方案的偏差（有意为之）

1. **逐顶点色度用"顶点位置采样"而不是 AO 四角权重**：`ChromaSampler.fill` 按 `pos + 顶点局部坐标 + 0.05×法线` 取整格采样。
   原因：`AoFaceData` 是包私有类型，跨包拿 9 个角点需要 MixinExtras 捕获局部变量，收益不抵风险；顶点位置采样在 1 格分辨率下与 AO 权重肉眼看不出差别，且法线微偏移保证采样落在面外侧的空气格（不会采到实心方块自身的 0 色度）。
2. **不做 MixinExtras / 不改顶点格式**：`QuadLightData` 直接加一个 `int[4]`，零带宽变化。
3. **粒子在 `Particle.render` 粒度接入，不包装 `MultiBufferSource.BufferSource`**：`ParticleEngine.render` 的参数是具体类
   `MultiBufferSource.BufferSource`，继承它并伪造构造参数风险太大；改成 `@WrapOperation` 捕获每个
   `Particle.render(VertexConsumer, Camera, float)` 调用，按粒子包围盒中心采样后包一层 `ChromaVertexConsumer`。
   批次是整批共用一个 consumer，所以每粒子一个新包装（tint 为中性时直接返回原对象）。
4. **阴影 pass 已提供开关**：地形顶点色是烘进网格的，无法按 pass 切换；实体 tint 在阴影 pass 里默认仍生效，`tint_shadow_pass = false` 时通过 Iris/Oculus 的 shadow pass 标志跳过，避免"彩色阴影"。
5. **`/lighto reload` 走整包重载**（`Minecraft.reloadResourcePacks()`），不是只重载颜色表。

### 供实机验证的检查点

1. `/lighto status` 有输出、`sections` > 0（放置一个火把后）；
2. 灵魂火把/灵魂灯笼附近偏青，红石灯/红石火把附近偏红，普通火把**不应**改变观感（白 = 基准）；
3. 白天室外、离开彩色光源 > 15 格处完全不受影响；
4. 红色染色玻璃后方的光偏红，蓝色玻璃后方偏蓝；
5. 放置/破坏光源后 1–2 帧内颜色更新，无闪烁、无区块重建风暴（`rebuilds` 不持续堆积）；
6. 与 Emberlens 光影包（Complementary/BSL/Photon）同时开启：无着色器编译错误，颜色仍在（走 `gl_Color`）；
7. 关闭 Emberbium 时（纯原版路径）：方块、手持方块与流体表面都有颜色（原版 `LiquidBlockRenderer` 已接）。

### 2026-11-28 第二轮：性能重构（"第一层"）

针对"新引擎 + 重建标记会不会太贵"的质疑，做了四处改动：

| 改动 | 之前 | 之后 |
|---|---|---|
| 传播次数 | 3 个通道各跑一遍 BFS（邻居访问 ×3） | 三通道打包进一个 `short`，**一次遍历**逐通道取 max |
| 每次邻居访问 | `getBlockState` + `getLightBlock`（~100ns） | 读 `ColorChunk.meta` 缓存（~5ns），首次访问才算一次 |
| 网格失效 | 每次方块变化都自己排 section 重建（≈27 个/次） | **基本不自己排**：色度变化的 section 先进 pending，原版 `ClientChunkCache.onLightUpdate` 把要重建的销账，隔一帧后剩下的才补 |
| 快照发布 | 每次变化复制 8KB 的 `ColorSection` 进 CHM | 引擎直接原地写 `ColorChunk`，网格线程直接读（和 Sodium 读 `DataLayer` 一样接受良性竞争） |

另外把两个管线 mixin 合并成 **1 个 `LightPipelineProvider` 装饰器**（方块、流体一处覆盖），
`QuadLightData` 的色度槽位仍由一个 mixin 提供（AT 只能改可见性，不能加字段）。

**AT 实测结论**：Forge 的 `accesstransformer.cfg` 在 Loom 里只作用于 Minecraft 的 classpath，
对 mod 依赖不生效——把 `WorldSlice.originX` 写进 AT 后编译期仍然是 `private`。
所以 Emberbium 的私有成员继续用 `@Shadow`；AT 留给 MC 的成员（目前没有需要的）。

预期开销：放置一个火把的传播从 ~25ms 降到 **~1ms 量级**（和原版自身光照引擎同量级），
额外的 section 重建从 27 个降到 **0 个**（颜色变化完全落在原版光照重建的那批 section 里时）。

失效逻辑为什么隔一帧：`Minecraft.runTick` 的顺序是 包处理 → tick → render（light update 在 render 里）。
方块变化发生在包处理阶段，如果当帧 tick 就把 pending 排出去，会赶在 light update 之前，白白多一次重建。
所以 pending 走两格缓冲：本帧新增 → 下帧开头挪到「上一帧」，再下帧才真正排；中间隔了一次完整 render。



### 2026-11-28 第三轮：启动崩溃（@ModifyArgs 不可用）

ModelBlockRenderer 那条原版路径最初用 `@ModifyArgs` 改 `putBulkData` 的三个颜色参数，启动即崩：

`
java.lang.NoClassDefFoundError: org/spongepowered/asm/synthetic/args/Args$1
    at net.minecraft.client.renderer.block.BlockRenderDispatcher.<init>(BlockRenderDispatcher.java:40)
`

原因：`@ModifyArgs` 需要 Mixin 在**目标类的类加载器**里现场生成 `org.spongepowered.asm.synthetic.args.Args` 这个辅助类。
ModLauncher 把 `org.spongepowered.asm` 整个包交给 mixin 模块自己的加载器，游戏类加载器里定义出来的 `Args` 在字节码验证期不可见，
于是引用它的 `ModelBlockRenderer` 一被 `BlockRenderDispatcher` 构造（构造 ModelBlockRenderer）就 `NoClassDefFoundError`。

结论：**Forge 1.20.1 + ModLauncher 下不要用 `@ModifyArgs`**。改成 `@Redirect` 直接接管 `VertexConsumer.putBulkData` 调用点，
手改参数再转发原方法，不需要任何合成类。`@ModifyVariable` / `@Redirect` / `@Inject` 都没有这个问题。
### 2026-11-28 第四轮：进世界崩溃（IASTORE）与改用 MixinExtras

QuadLightDataMixin 崩溃：

`
Mixin apply failed lighto.mixins.json:embeddium.QuadLightDataMixin -> ...QuadLightData:
  Cannot handle IASTORE opcode (0x4F) in class initialiser
`

原因：`@Unique private final int[] lighto$chroma = {a, b, c, d};` 这种**数组字面量字段初始化器**。Mixin 会把字段初始化器搬进目标类的
`<init>`，而它的 "Apply Initialisers" 对字节码有白名单，数组元素赋值（`IASTORE`）不在其中，直接 apply 失败。
`LightPipelineProviderMixin` 里 `new LightPipeline[LightMode.values().length]` 也是同类隐患（`ANEWARRAY` + 方法调用），一起改成懒加载。
经验：**mixin 里的 `@Unique` 字段只用常量初始化器**，数组/集合一律懒加载。

同时把侵入性最强的 `@Redirect` 换成 MixinExtras 的 `@WrapOperation`：`@Redirect` 是排他的，同一个 `putBulkData` 调用点如果
还被加速渲染之类的 mod 占了，双方只能活一个；`@WrapOperation` 可以链式叠加。

关于本项目自带的（shadow + relocate 到 `me.kall.lighto.mixinextras`）MixinExtras：日志里会出现

`
me.kall.lighto.mixinextras.service.MixinExtrasServiceImpl(0.5.5) is conceding to me.kall.narutoloading.mixinextras...
`

这**不影响使用**。反编译 `MixinExtrasServiceImpl.concedeTo` 可见：让步方会把 `offerPackage(自己的包名)` 和自定义 injector 交给
接管的那个实例，接管方随后按 `me.kall.lighto.mixinextras` 前缀注册一遍 handler，所以本命名空间下的 `@WrapOperation` 依然被识别。
### 2026-11-28 第五轮：能跑但"看不出效果"

进世界后颜色几乎看不出来。两个原因叠加：

1. **注入点在 push 之后**。`BlockRenderer.writeGeometry` 的结尾是

   `java
   vertexBuffer.push(vertices, material);   // 把 this.vertices 拷进网格缓冲
   `

   原来 `@Inject(at = TAIL)` 在 push **之后**改 `this.vertices`，数据早拷走了，等于完全没生效。
   改成在 `INVOKE ChunkMeshBufferBuilder.push` 处 `shift = BEFORE` 注入。流体那条路不受影响：
   `FluidRenderer` 是 `updateQuad` 填色、`writeQuad` 才 push，RETURN 注入是对的。

2. **顶点色是 ABGR，不是 ARGB**。Sodium/Emberbium 的 `ColorProvider` 先 `ColorARGB.toABGR`，
   `ChunkColorWriter`、`ColorMixer`、`compact_chunk_vertex` 的 `a_Color` 一路都是 ABGR
   （R 在最低字节、B 在 bit16）。按 ARGB 乘会把红蓝对调——灵魂火把的青色会变成暖黄，看上去"跟原版一样"。
   新增 `Chroma.multiplyABGR`，区块路径（BlockRenderer / FluidRenderer）都改用它；
   实体路径 `ChromaVertexConsumer` 是分通道的 `color(r,g,b,a)`，不受影响。

另外记一笔：色度等级是按通道 `emission * channel / 255` 播种、每格衰减 1，所以灵魂火把（10 级）的
红通道只有 3 级，3 格外就没了——远处自然过渡成更纯的蓝青，这是预期观感，不是 bug。
### 2026-11-28 第六轮：颜色表下沉到资源包

原表是 ColorLightColors 里的两个 String[][]。现在内置表就是 mod 自带的一个资源文件：

`
src/main/resources/assets/lighto/lighto/light_colors.json
`

`json
{
  "colors":  { "minecraft:soul_torch": "#4fd8ff", "#minecraft:some_tag": "#ff8800" },
  "filters": { "minecraft:red_stained_glass": "#ff0000" }
}
`

要点：

- **任何资源包都能加**：文件放 ssets/<任意命名空间>/lighto/*.json 就会被读到（LightColorReloadListener 扫的是 lighto/ 目录）。
- **优先级**：改用 ResourceManager#listResourceStacks，同一个路径下按资源包优先级从低到高依次 apply，高优先级覆盖低优先级；
  mod 自带的那份就是最低优先级，所以资源包只写要改的方块即可，不用整表复制。
- "replace": true 会清空此前累积的整张表（内置表也一起清掉）。
- 代码侧 ColorLightColors.putEmitter/putFilter 仍然优先于任何资源包。
- 键支持原版方块 id 和 #tag；值支持 #rrggbb 或 rggbb，解析失败按 #ffffff（中性）处理。
- 如果一份都没读到会打一条 No light colors were loaded 警告——这时整个 mod 等于没颜色，是排查入口。
### 2026-11-28 第七轮：白天靠火把时"变白"

现象：白天室外，蓝色染色玻璃罩着火把，远处蓝色明显，紧贴火把一圈发白。三个原因叠加，都算预期：

1. **滤色只在"穿过玻璃"时生效**（引擎里是在光进入玻璃格那一步染色的），火把和玻璃之间的空气格拿到的还是白光。
2. **天光稀释**：`weight = block / (block + sky)`。白天露天 sky=15、火把 block=14 → 权重约 0.48，颜色被白色天光冲掉一半；越暗的地方 sky 越低，权重趋近 1。
3. 高亮度本身会降低颜色感知（Bezold–Brücke），加上接近 1.0 处截断，亮处看起来更白。

新增配置 `sky_influence`（0~1，默认 1.0 = 行为不变）：越小，天光对染色的稀释越弱。
0.5 时白天火把附近权重约 0.65；0.0 时只要有方块光就全量上色（白天室外也会明显着色）。
### 2026-11-28 第八轮：发光牌（glow billboard）

屏幕空间 bloom 需要 (a) 发光遮罩 (b) 模糊 (c) 叠加，而 Oculus 的合成链完全由包决定：
CompositeRenderer 从包里读 composite*.fsh 自己建 Program/采样器，IrisApi 只暴露
isShaderPackInUse / isRenderingShadowPass / getConfig / createTextVertexSink / getSunPathRotation，
**没有任何插入 pass 的接口**。要插只能 mixin 合成器或改包源码，版本/包敏感，而且包自带 bloom 会叠加成两层。

所以先做几何版：在光源位置铺一张加法混合的彩色光晕面片。

- 位置表：ColorChunk#emitters（局部索引 short[]，懒分配），由 ColorLightEngine
  在 scanEmitters（扫节）和 onBlockChanged（单个方块变化）时维护；只有"颜色表里登记过 + 真的发光"的方块才进表。
- 渲染：RenderLevelStageEvent.Stage.AFTER_PARTICLES，自定义 RenderType（加法混合、LEQUAL、只写颜色、不剔除、无 lightmap），
  64×64 运行时生成的径向衰减贴图（DynamicTexture，id lighto:glow）。
- 每帧上限 512 片；按节中心粗筛 → 逐光源判距（20 格）→ 距离平方衰减 → 天光压制（sky/15 * 0.9）→ alpha。
- 光晕中心沿视线往摄像机方向挪 0.55 格，避免面片一半埋进发光方块自身。
- 深度测试开着，所以地形会正确遮挡，不会穿墙发光。

配置：glow（默认 true）、glow_strength（0~3，默认 1.0）。

下一步（未做）：无光影包时的真 bloom（原版 PostChain：亮度提取 → 两遍高斯 → 叠加），
放在 IrisApi.isShaderPackInUse() == false 时才启用，避免和包的合成链打架。
### 2026-11-28 第九轮：光晕成了"奇怪的球"

第一版发光牌半边长 0.9（直径 1.8 格）、中心 alpha 200/255、衰减 `(1-d)^3`，
加法混合后是把整个火把包住的一颗实心光球，非常突兀。

四个参数一起收：

| 参数 | 旧 | 新 | 作用 |
|---|---|---|---|
| `HALF_SIZE` | 0.9 | 0.45 | 光晕直径 1.8 → 0.9 格，只比火把大一圈 |
| 中心 alpha | 200 | 110 | 峰值从 0.78 降到 0.43，不再淹没火把本身 |
| 贴图衰减 | `(1-d)^3` | `(1-d)^4` | 边缘消失更快，没有明显的圆盘边界 |
| 距离衰减 | `(1-d/20)^2` | `(1-d/16)^3` | 8 格外基本看不见 |
| 视线前移 | 0.55 | 0.30 | 面片更贴近光源所在格 |

观感目标不是"雾球"，而是"火把周围有一层很淡的彩色辉光"——只在 3~5 格内能感到，
远了就交给原版光照的亮度衰减。
### 2026-11-28 第十轮：弃用发光牌，改为真 Bloom

发光牌（几何 billboard）不管怎么调参数，本质都是一颗面向相机的圆片，在火把旁边就是"球"。
用户直接否掉了这条路，改成屏幕空间泛光。

**触发条件**（三者同时满足才跑）：
- `bloom = true` 且 `bloom_strength > 0`；
- 没有启用光影包 —— 反射 `net.irisshaders.iris.api.v0.IrisApi#isShaderPackInUse`，反射失败（没装 Emberlens）视为无包；
- 图形模式不是 Fabulous —— Fabulous 下主 target 在 `AFTER_LEVEL` 阶段还没合成完。

**pass 链**（7 个，`PostPass` 手工拼，不用 `PostChain`）：

| # | pass | in → out | 尺寸 |
|---|---|---|---|
| 1 | bright | main → A | 半分辨率 |
| 2 | blur H (r=1) | A → B | 半分辨率 |
| 3 | blur V (r=1) | B → A | 半分辨率 |
| 4 | blur H (r=2.5) | A → B | 半分辨率 |
| 5 | blur V (r=2.5) | B → A | 半分辨率 |
| 6 | composite | main + A → C | 全分辨率 |
| 7 | blit | C → main | 全分辨率 |

不用 `PostChain` 的原因：
- `PostChain` 的 pass 列表私有，拿不到 `PostPass`，就无法从配置里动态改 `Strength` / `Threshold`；
- `PostChain.resize` 只会 resize 创建时尺寸等于主 target 的那些 target，
  半分辨率 target 会被它每帧改回全尺寸；
- 自己持有 `PostPass` 还能精确给每个 pass 设正交矩阵（`PostChain` 对所有 pass 用同一个
  基于主 target 尺寸的矩阵，半分辨率 pass 会只画到左下角 1/4）。

**为什么第 6 步要绕到 C 再回 main**：`PostPass.process` 会先 `outTarget.clear()` 再画，
所以 `in == out == main` 的 pass 读到的永远是刚被清空的黑色。必须用一个全尺寸中转 target。

**深度**：`composite` / `blit` 写 main 时会把 main 的深度一起 clear。渲染前
`texC.copyDepthFrom(main)` 备份、结束后 `main.copyDepthFrom(texC)` 还原，
避免 `AFTER_LEVEL` 之后还要用深度的东西（手持物品、其它 mod 的选区绘制）出问题。

**天空**：阈值 0.78 是按最大 RGB 通道算的，白天天空本身就在阈值之上，
所以按 `max(白天黑度, 1 - 相机所在格天光/15)` 把强度压到 35%~100%：
露天白天 35%，夜里或洞穴里 100%。

**资源重载**：shader program 会被释放，所以 `LightColorReloadListener.apply` 里调
`BloomRenderer.invalidate()`，下一次渲染自动重建。

配置：`bloom`（默认 true）、`bloom_strength`（0~3，默认 0.8）、`bloom_threshold`（0~1.5，默认 0.78）。
旧的 `glow` / `glow_strength` 已删除，`ColorChunk` 里的光源位置表也一并去掉了。
### 2026-11-28 第十一轮：方块棱角处露出白色

现象：灵魂火把周围的地面是青的，但台阶的棱线上有一条按**亮度**渲染、完全没染色的白边。

原因是顶点色度的采样坐标直接用 `quad.getX/Y/Z`（模型空间 0..1），而这个值经常**正好是 0 或 1**，
`floor(pos + 1.0)` 就跳到相邻格去了。相邻格如果正好是台阶下一级的实心方块，那一格没有色度（BFS 不进不透明方块），
`Chroma.normalize(0)` 返回 `NEUTRAL`（白），于是这个顶点保持原版暖白。

三处修正：

1. 顶点坐标落在 0 / 1 边界时往格内收 `EDGE_INSET = 0.02`，保证采样点仍在本方块的外侧；
   0..1 之外的模型坐标（床、门）原样保留，不做处理。
2. 顶点采样仍然为空时，回退到"面中心外侧格"。这个格子永远不会被方块自己挡住，所以棱角至少不会是纯白。
3. 新增 `Chroma.packed(...)` 拿原始打包值。之前只能用 `normalize` 后的颜色判断，
   而"白色色度"（火把）和"没有色度"都会返回 `0xFFFFFF`，没法区分。

残留的轻微偏白属于 AO 的正常表现：棱角顶点的 `lm` 本来就低，`weight` 里 `blockLight / 60` 那一项会
把颜色按比例淡出，属于物理上合理的衰减，不是 bug。
### 2026-11-28 第十二轮：修完白边后变成硬边

上一轮把顶点采样 clamp 到本格，白边没了，但每个面变成**常数色**，相邻方块之间直接硬切，
红色光照的边缘变成台阶状的锯齿。

根本原因是采样粒度错了：原版 AO 在顶点处取的是"面外侧 2×2 格"的加权，不是一格。
顶点色如果在面上是常数，面与面之间就必然断档。

所以 `ChromaSampler.cornerPacked` 改成：

- 底面格 `base = pos + face.normal`（面外侧那一格）；
- 沿面内的两个轴各取一格：顶点在该轴上是 0 就 `-1`，是 1 就 `+1`；
- 4 格里有色度的取平均（按 5bit 通道相加再除）。

这样同一个平面上的相邻两格，共享边上的两个顶点拿到的**是同一批格子**，
插值出来自然连续。棱角处（法线不同）的跳变属于 AO 的正常表现。

代价是每个顶点 4 次数组查询，但只在 `weight > 0`（真的有方块光）时才做，
远处全黑的顶点在第一步就被跳过了。
### 2026-11-28 第十三轮：CheapLighting（动态光源）兼容

CheapLighting 是 LambDynamicLights 的 Forge 移植，行为很单一：
在 `LevelRenderer.getLightColor` 和 Sodium `LightPipeline.calculate` 的 RETURN 里，
把动态光源的亮度以 `max(动态光, 方块光)` 的方式写进 `out.lm` 的 block 通道。
它**没有任何颜色概念**，所以被它照亮的区域永远是白/暖白，和静态彩色光的边界一眼就能看出来。

做法（`compat/DynamicLights` + `mixin/cheaplighting/CheapLightingMixin`）：

1. 在 `CheapLighting.updateAll` 的 RETURN 处（50ms 节流）把 `lightSourcesView` 复制成
   `double[] xs/ys/zs` + `float[] levels` + `int[] colors` 的快照，volatile 发布；
2. 颜色来源：`BlockEntity` 取方块本身、`ItemEntity` / `LivingEntity` 取 `BlockItem`
   对应的方块、其余取中性白；都走同一张 `ColorLightColors` 表；
3. `ChromaSampler` 对每个顶点按距离（半径 7.75，和 CheapLighting 一致）取最强的一盏，
   和静态色度按强度加权混合。

几个取舍：

- **不进入 BFS**。动态光源每 50ms 就动一次，塞进 ColorChunk 会让 BFS 频繁重算；
  按距离直接叠加和 CheapLighting 自己的算法同构，观感一致（包括"不挡墙"这一点）。
- **快照不含 mod 类型**。`DynamicLights` 只收原始数组，类加载不依赖 CheapLighting；
  没装的时候 mixin 由 `LightoMixinPlugin` 跳过，快照永远为空，`sample` 直接原路返回。
- **`remap = false` + `@Shadow`**，字段名/描述符做过字节码校验，不依赖 refmap。

预期：手持/掉落灵魂火把时，脚下地面是青的而不是暖白；红石火把是红的。
### 2026-11-28 第十四轮：天空被 bloom 炸白

白天晴天进世界，整片天空和云被阈值提取出来，叠加之后过曝成浅青白。

两个原因一起修：

1. **`darknessFactor` 不再留 35% 的下限**。之前是 `0.35 + 0.65 * factor`，白天露天也有 0.35，
   而天空亮度本来就贴着 1.0，哪怕 0.28 的叠加量也足够把它推过截断点。现在是纯 `factor`，
   白天露天直接返回 0，整个 pass 链跳过。
2. **亮部提取按深度剔除天空**。天空不写深度，主 target 在这些像素上保持清屏值 1.0；
   `bloom_bright.fsh` 加一个 `DepthSampler`（auxtarget 指向 `main:depth`），
   `depth >= 0.99999` 直接输出黑色。这样即使 factor 不为 0（洞穴里朝洞口看），
   天空也不会被打亮。

云是写深度的，不会被深度剔除；但云在白天露天时随 factor = 0 一起被跳过，夜里云本身就暗，
两条规则合起来覆盖到了。
### 2026-11-28 第十五轮：白天 bloom 仍然开着

上一轮以为 `getSkyDarken` 白天是 0，实际 1.20.1 的 `ClientLevel#getSkyDarken(float)` 结尾有
`* 0.8 + 0.2`，取值是 **0.2（正午）~1.0（午夜）**。所以 `factor` 最小也有 0.2，
bloom 从没真正关掉，云（写深度，躲得过深度剔除）继续被整片提亮。

归一化：`(skyDarken - 0.2) / 0.8`，白天得到 0，整条 pass 链跳过。
### 2026-11-28 第十六轮：云还在发亮

上一轮把 `getSkyDarken` 归一化之后，白天应该已经关了，但云层边缘还有青色光晕。

两道保险一起加：

1. `darknessFactor` 改用 `level.canSeeSky(相机格)` 判断露天，而不是读天光值 ——
   相机在树荫、屋檐或未加载区块时天光读数不可靠，`canSeeSky` 只看头顶有没有遮挡。
   露天时返回 `night`（正午 0，午夜 1），非露天直接返回 1。
2. `bloom_bright.fsh` 增加白色抑制：`whiteness = min(r, min(g, b))`，
   接近纯白的像素（云、雪、天空）权重压到 30%。
   这套泛光是给彩色光准备的，白色亮部不需要它，压掉正好防止云层被整片点亮。
### 2026-11-28 第十七轮：天空依然泛光 —— `getSkyDarken` 的方向搞反了

日志（`BloomRenderer` 的诊断行）给出了决定性证据：

`
bloom active: strength=0.8 factor=1.0 skyDarken=1.0 canSeeSky=true y=94
`

白天露天 `skyDarken = 1.0` —— 而我前面两轮都按"`skyDarken` 越大越黑"来映射，
于是 `factor` 恒为 1，泛光在白天从头到尾都是全强度，云的边缘自然被整片提亮。

反编译 `ClientLevel#getSkyDarken(float)`：

`java
float f = this.getTimeOfDay(g);
float f1 = 1.0F - (Mth.cos(f * 2π) * 2.0F + 0.2F);
f1 = Mth.clamp(f1, 0.0F, 1.0F);
f1 = 1.0F - f1;
f1 *= 1.0F - this.getRainLevel(g) * 5.0F / 16.0F;
f1 *= 1.0F - this.getThunderLevel(g) * 5.0F / 16.0F;
return f1 * 0.8F + 0.2F;
`

正午 `cos ≈ 1` → 括号内 2.2 → `f1` clamp 成 0 → `1 - 0 = 1` → **1.0**；
午夜 `cos ≈ -1` → 括号内 -1.8 → `f1` clamp 成 1 → `1 - 1 = 0` → **0.2**。
即 `skyDarken` 的真实语义是"**天有多亮**"，白天 1.0、夜里 0.2。

所以正确换算成"黑度"是 `(1 - skyDarken) / 0.8`。判定改为：

- 相机看不到天（`!canSeeSky`，洞穴 / 室内）→ 直接允许，任何时间都跑；
- 露天 → 只有 `darkness >= 0.75` 才跑（对应 `skyDarken <= 0.4`，天已经明显暗下来）；
  Nether / End 是固定时间，换算出来约 0.8，照样启用。

**不要用 `Level#isDay()` 代替**：它读的是 `Level.skyDarken` 这个 int 字段，
而客户端只在 `ClientLevel` 构造时调用过一次 `updateSkyBrightness()`，进世界之后就冻结了，
值永远是加入时的那个。

诊断日志改成 DEBUG 级别，且只在开关状态翻转时打印一次（不再每 600 帧刷屏）：
`bloom on/off: skyDarken=... canSeeSky=... pos=...`
### 2026-11-28 第十八轮：洞穴里看远处的天空被 bloom 整片点亮

现象：旁观模式在地下，远处洞口露出一片天空，结果那块天空被拉成一颗白色光晕（周围一圈雾）。

原因很直接：亮部提取只看**屏幕亮度**，而天空/云本身就是画面里最亮的东西。
第 14 轮加的"用主 target 深度剔除天空"没有起效（日志里没有 sampler 未找到的警告，
说明深度采样器确实绑上了，所以问题不在绑定；那一片亮像素在深度上并不是远平面）。

改法：**局部对比度**。亮部提取前先把画面做一次大范围模糊（半径 4 个半分辨率像素，约 26 个全分辨率像素），
提取时要求"本像素亮度 − 模糊后亮度"足够大：

`glsl
float level = max(color.r, max(color.g, color.b));
float base  = 模糊图的最大通道;
float weight = smoothstep(Threshold, Threshold + Knee, level)
             * smoothstep(0.02, 0.20, level - base);
`

- 大面积明亮背景（洞外天空、云海、雪原）模糊后依旧亮，差值≈0 → 不成片泛光；
- 火把、灯笼、熔岩这类小而亮的东西模糊后变暗，差值大 → 照常泛光。

pass 链现在是：主画面 → 横向模糊 → 纵向模糊（得到基准图 texB）；
亮部提取（main + 基准图 + 深度）→ texA；四遍高斯 → texA；合成 → texC；拷回 main。

副作用：现在的泛光来源主要是**发光方块本身**，被它照亮的墙面（亮度常低于阈值）不再参与，
所以整体会比之前克制。觉得不够就把 `bloom_strength` 往上调（0.8 → 1.2 左右），
或者把 `bloom_threshold` 从 0.78 降到 0.7。
### 2026-11-28 第十九轮：接入 Emberbium 的视频设置界面

用 Emberbium 自带的扩展点，不写 mixin：

- `SodiumOptionsGUI` 构造时先塞进 general/quality/performance/advanced 四页，
  然后 `OptionGUIConstructionEvent.BUS.post(new OptionGUIConstructionEvent(pages))`；
- 监听这个事件、`addPage` 就会多出一个标签页，之后再打开 `EmbeddiumVideoOptionsScreen` 时也带着它；
- 每个 `OptionPage` 的构造会再抛 `OptionPageConstructionEvent`，想往**已有**页面里插组也可以用这个。

实现（`compat/embeddium/LightoEmbeddiumOptions`）：

- 一个 `OptionStorage<Data>`，`Data` 是界面里的临时值（百分比整数），
  `save()` 写回 `LightoConfig` 的 `ForgeConfigSpec` 值再 `LightoSettings.refresh()`；
- 八个选项分两组：**彩色光照**（enabled / strength / sky_influence / tint_entities / rebuilds_per_tick）、
  **泛光**（bloom / bloom_strength / bloom_threshold）；
- 所有数值控件都是整数滑条（Sodium 的 `SliderControl` 只支持 `Integer`），0~100 的百分数在 `Data` 里换算成 0~1 的配置值。

两个必须注意的点：

1. **`ForgeConfigSpec` 的 `set()` 只改内存，不落盘**。Forge 不会自动写客户端配置，
   所以在 `ModConfigEvent.Loading` 时把 `ModConfig` 存下来，界面点"应用"后调 `ModConfig#save()`。
2. **这个类只能在装了 Embeddium 时载入**。它直接引用 `org.embeddedt.embeddium.*` 和
   `me.jellysquid.mods.sodium.*`，缺席就是 `NoClassDefFoundError`；
   所以在 `FMLClientSetupEvent` 里先 `ModList.get().isLoaded("embeddium")` 再调 `register()`。

签名对着运行时 jar（0.3.32-beta.118）用 `javap` 校验过：`OptionImpl` 的
`setId(OptionIdentifier)` / `setBinding(BiConsumer,Function)` / `setControl(Function)`、
`OptionGroup`、`OptionPage` 三参构造、`SliderControl` / `TickBoxControl`、
`OptionIdentifier.create(String,String,Class)` 全部一致。
#### 补记：打开视频设置崩溃（OptionIdentifier 重复）

`
java.lang.IllegalArgumentException: OptionIdentifier 'lighto:bloom' created with differing class type
    class java.lang.Boolean from existing instance void
`

`OptionIdentifier` 是**全局唯一**的（按 modId:path 去重，并且会校验类型），
我把"泛光组"和"泛光开关"都写成了 `lighto:bloom`，一个 `Void`、一个 `Boolean`，直接抛异常。
组 id 改成 `group_light` / `group_bloom` 就好了。

**规则：页、组、选项的 id 共享同一个命名空间，必须整体唯一。** 现在约定是
页 `colored_light`、组 `group_*`、选项用配置项名本身。

另外给 `register()` 里的 `addPage` 加了 try/catch：这个回调在 `SodiumOptionsGUI`
的构造函数里执行，抛出去就是"打开视频设置必崩"，宁可少一页也不能崩游戏。
### 2026-11-28 第二十轮：动态光快照的注入点挪进门内

原来 `@Inject(at = RETURN)` 每帧都会跑一次，先自己判 `isEnabled()` 再复制一遍光源数组 —— 但 `updateAll`
内部有个 50ms 的闸门，绝大多数调用什么都没更新，复制出来的快照和上一份完全一样。

注入点改成闸门内部：

`java
@At(value = "FIELD",
     target = "Lcom/misanthropy/cheaplighting/CheapLighting;lastUpdateCount:I",
     opcode = Opcodes.PUTFIELD, ordinal = 0)
`

字节码里 `lastUpdateCount` 的第一次访问就是闸门内的 `= 0`（偏移 38，在 `lastUpdate = now` 之后、循环之前），
所以 `ordinal = 0` 精确落在"已通过闸门、还没开始遍历"。收益：

- 调用频率从"每帧"降到"每次真实更新"（60~500 fps → 20 Hz）；
- 位置在 if 内部，`isEnabled()` 那句判断可以直接删掉。

循环之前取快照不影响正确性：`cl/Y/Z` 是 `m_20185_()` / `getX() + 0.5` 这种**实时读**，
不是 `cheaplighting` 里缓存的字段。

**必须配一个补偿**：模式关闭时 `updateAll` 在方法开头就 return，新的注入点永远到不了，
快照会冻结在关闭那一刻（幽灵彩色光）。所以另外挂了一条

`java
@At(value = "RETURN", ordinal = 0)   // 就是那句提前返回
`

只在关闭状态下执行 `DynamicLights.clear()`，开着时零开销。
### 2026-11-28 第二十一轮：Bloom 开关"看不出区别"

用户在地下用红石火把做测试，开/关泛光没有可观测差异。先量，再改。

**测量**（把截图的世界区域单独拿出来统计）：475,000 个像素里只有 **310 个（0.065%）** 超过阈值 0.78，
超过 0.59 的也只有 516 个。再把 `BloomRenderer` 的数学离线复算一遍
（半分辨率 → 阈值 + 局部对比度 → 两轮 9-tap 高斯 → 叠加 0.8）：

| 参数 | 被提取的半分辨率像素 | 最大增亮 | 增亮 ≥8 的像素 | 增亮 ≥20 |
|---|---|---|---|---|
| 0.78 / 0.8 / 1.0+2.5 | 54 | +33/255 | 1,988 | 426 |
| 0.62 / 0.8 / 1.5+4.5 | 105 | +44/255 | 3,500 | 835 |

也就是说管线确实在跑，但增亮最大的那几个像素本来就是 250/255 —— 加了也是截断，
**视觉上什么都没发生**。根因不在渲染，在测试对象：红石火把是全游戏最暗的光源
（光照等级 7，贴图最大通道约 0.55），深板岩又吸光，被照亮的地面最高只有 0.5 左右，
而 LDR 泛光只能让"已经亮的像素更亮"，没法把"暗红的地面"变成光源。

调整（默认值）：`bloom_threshold` 0.78 → 0.62，`BLUR_RADIUS_NEAR` 1.0 → 1.5，
`BLUR_RADIUS_FAR` 2.5 → 4.5。真正的光源（灯笼、萤石、岩浆、海晶灯）之前就已经在阈值之上，
这次主要是把光晕铺得更开。

**验证方式**：地下放一个灯笼或萤石，或者看岩浆；再不行把 GUI 里的泛光阈值拖到 45%，
那时光照 12 以上的地面也会开始发亮。判断"是不是泛光"的最快办法仍然是配置里把 `bloom` 关掉对比。
### 2026-11-28 第二十二轮：泛光系统整体移除

用户在地下用岩浆做测试，开/关泛光仍无可观测差异。读回诊断给出了决定性数据：

`
bloom diag: skip=none bloomBufMax=9 mainMax=182 depthTex=10 strength=0.8 threshold=0.78 size=1350x720
`

- skip=none —— 门口所有判断都通过，7 个 pass 确实在跑（帧数掉 39% 也印证了）；
- mainMax=182（0.714）**低于阈值 0.78**（199），整屏没有一个像素被提取，loomBufMax=9 只是模糊黑色后的残渣。

把阈值降到 0.62 也救不回来，因为第 18 轮为了压住"洞穴远空被整片点亮"而加的**局部对比度**判据
（level - base > 0.02~0.20）与"大面积亮源要泛光"天然互斥：

| 场景 | 局部对比度 | 结果 |
|---|---|---|
| 单个火把 | 高（周围暗） | 能泛光，但亮度够不到阈值（红石火把贴图最大通道约 0.55） |
| 岩浆湖 / 萤石墙 | ≈ 0（大面积一样亮） | 被局部对比度判据滤掉 |
| 洞口天空 / 云海 | ≈ 0 | 正是这条判据要压的东西 |

1.20.1 没有 HDR，泛光只能让"已经接近 1.0 的像素"更亮；而原版 lightmap 下地形贴图乘完光照后
很少超过 0.7，只有发光方块自身的贴图能达到。两条约束叠起来，这套后处理在任何真实场景里
都只能产生 ≤10/255 的变化 —— 参数怎么调都是"看不见"。

结论：**删除整个泛光系统**，不再作为功能保留。用户明确表示对当前彩色光照的观感已经满意，
泛光属于边际收益极低、维护成本（7 个 pass、3 个 shader、3 个配置项、3 个界面项、
天空/维度/图形模式的例外规则）却很高的部分。

移除清单：

- ender/BloomRenderer.java
- ssets/lighto/shaders/（loom_bright / loom_blur / loom_composite 的 json + fsh）
- LightoClient#onRenderLevelStage 与 RenderLevelStageEvent 导入
- LightColorReloadListener 里的 BloomRenderer.invalidate()
- LightoConfig 的 BLOOM / BLOOM_STRENGTH / BLOOM_THRESHOLD
- LightoSettings 的三个字段
- LightoEmbeddiumOptions 的 group_bloom 组与三个选项
- 两份 lang 里 6 个 lighto.options.bloom* 键

留档理由：以后再想加屏幕空间效果，先回到这份记录 —— LDR + 原版 lightmap 的组合决定了
"按亮度阈值提取"这条路走不通；真要发光效果，正确方向是让**光源方块本身**在渲染时输出
超过 1.0 的颜色（需要在 terrain shader 里给发光方块加一个 emissive 乘子），而不是事后提取。