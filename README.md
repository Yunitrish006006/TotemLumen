# Totem Lumen

**0.1.1-beta.14 · Minecraft 26.4 · 測試版** · [GitHub Releases](https://github.com/Yunitrish006006/TotemLumen/releases) · [更新紀錄](CHANGELOG.md)

## 安裝與操作

1. 使用 Java 25 以上、Fabric Loader 0.20.1 以上與 Minecraft 26.4 版 Fabric API。將 Fabric API 和 `totem-lumen-0.1.1-beta.14.jar` 放進 `mods`。舊的 26.3 測試版也使用相同檔名，請依下載頁的遊戲版本選擇。
2. 用戶端渲染需要 Vulkan。專用伺服器只處理遊戲光照規則，不需要 Vulkan。
3. 世界擁有者與管理員可使用 `/totemlumen wrench` 取得照明扳手。對光源按右鍵可調整顏色與強度，對空氣按右鍵可調整維度的環境光。

## Overview

Totem Lumen is a Minecraft 26.4 Fabric lighting mod with two deliberately separate systems:

- a Vulkan-first, Vulkan-only client renderer for real-time voxel ray tracing, shadows, GI, temporal accumulation, denoising, transmission and composition;
- server-authoritative gameplay lighting for deterministic RGB light semantics used by spawning and future world rules.

The server gameplay subsystem never initializes or depends on Vulkan. A dedicated server can run Totem Lumen only for authoritative lighting/world rules, while compatible clients render the same server-owned emission colors with their local Vulkan renderer.

開始人工重寫請看[人工重寫總綱與工作清單](docs/plans/in-progress/MANUAL_REWRITE.md)；其他文件可從[文件分類索引](docs/README.md)查找。

## Project goals

- Vulkan-only client rendering path. No OpenGL implementation or fallback inside Totem Lumen.
- Vulkan compute voxel ray tracing is the cross-platform baseline.
- Apple Silicon is a first-class target through Minecraft 26.4's Vulkan backend and MoltenVK/Metal path.
- Vulkan hardware ray tracing is optional acceleration, never a required baseline.
- Server-authoritative gameplay lighting must remain deterministic, bounded, and independent of client rendering settings.
- Player runtime dependencies should remain limited to Fabric Loader, Fabric API, and Totem Lumen.
- Shader binaries and other runtime assets must ship inside the mod; players should not need the Vulkan SDK, MoltenVK, Xcode, RenderDoc, or shader compilers.

## Render profile preparation

In Video Settings, turn on **Use Beta Rendering Methods** to prepare Totem Lumen, Raster Ray and Lumia in the background. Each profile has its own status under **Quality & Performance → Render profile**. You can keep playing and switch among the ready profiles while another one compiles. Minecraft Vanilla and Minecraft + RGB Lighting are available immediately. If a saved beta profile is still preparing when you launch the game, Minecraft Vanilla displays the world until that profile is ready.

### Block light transmission in Minecraft RGB

**Quality & Performance → Block light transmission** uses the openings in a block model and its active resource-pack texture to estimate one transmission value for the whole block. Colored light passing through two partially open blocks is attenuated at both. The result illuminates terrain through the ordinary RGB light field. Lumia retains its separate material shadow rendering.

## Lighting Wrench

Find the Lighting Wrench in the creative Tools & Utilities tab, or use `/totemlumen wrench`. The world owner and server operators can edit lighting for a block type throughout the world.

| Control | Action |
| --- | --- |
| Right-click a light source | Pick its emission color from the palette and set its intensity with the alpha slider. Each RGBA channel ranges from 0 to 15. **Reset** restores the values from the currently enabled data packs in the editor. Choose **Preview in world** to apply them to the wrench preview. |
| Right-click air | Select a dimension and edit the RGB ambient color (0–15 per channel) and brightness (0–100%) for this pack. **Restore defaults** loads the selected dimension’s values from the currently enabled data packs into the editor. |
| Left-click | Toggle the temporary pack stored in this wrench. |
| Shift + left-click | Save this wrench’s rules together as a world data pack. Saving again updates the same pack. |

A preview stays active while its owner carries the wrench, including in a different inventory slot. Removing the last matching wrench from that player’s inventory restores the underlying lighting. Packs previously saved with Shift + left-click stay in the world.

Use **Video Settings → Lighting Data Packs** to enable a saved pack in a singleplayer world. On a dedicated server, operators can enable it with the vanilla `/datapack` command.

## Lumia (Beta)

Minecraft rasterizes world geometry at its native view distance. Lumia shades the supported surfaces during those draws, using original textures and tints, directional sunlight, nearby RGB emitters, secondary shadow rays and reflections. The HUD and inventory use the regular Minecraft UI.

In both block shadow modes, sunlight and nearby lights can pass through the transparent openings in doors and trapdoors. The openings follow the active block model and texture as the panel opens or closes. Farmland and dirt paths use their 15/16-block height for lighting in both modes. Nearby sunlit surfaces can reflect diffuse daylight onto shaded walls and under overhangs. A pale sunlit surface returns more light than a dark one. This effect follows daylight independently of the World reflections setting for glossy surfaces.

Balanced and High shadow quality soften sun shadows with distance and interpolate skylight under overhangs. Low uses a single sample for each and gives shadows a sharper edge. By default, shadow and reflection rays trace the posts and connected rails of fences, straight and corner stairs, and the occupied half of single slabs. For faster tracing, choose **Block shadow shape → Full cell** in Lumia’s Video Settings.

Clear and stained glass use the original model and texture. Oblique views increase reflection, and a full glass block displaces the background more than a thin pane. Glass samples the opaque scene captured earlier in the frame. Off-screen reflections use the voxel scene and sky. Nearby coloured glass also filters sunlight and local RGB lights.

With **World reflections** enabled, metallic terrain reflects nearby voxel geometry and the sky. Iron, gold and fresh copper show stronger reflections than raw or oxidized metal. The original atlas texel colours tint the reflection, keeping seams and grain visible. Block material rules can adjust metallic response, roughness and reflection strength.

Lumia runs on Minecraft’s Vulkan backend. Secondary rays use a rolling 96 × 96 × 96 block volume. Reflections approximate block colours from the map palette and sample the sky when a ray misses. Far terrain therefore retains its silhouette while nearby surfaces have more lighting detail. The Beta targets native Vulkan on Windows and Vulkan over Metal on Apple Silicon.

## Current milestone

The current development target is Minecraft 26.4. A local NVIDIA Vulkan smoke test reached a world with Minecraft RGB and Lumia lighting, including snow under Low and Standard shadow quality. Glass, water, metals, Totem Lumen, Apple Silicon and dedicated-server runtime acceptance remain in progress. Earlier 26.3 results are documented in the [Alpha 61 release notes](docs/releases/RELEASE_ALPHA61.md).

Explore the [interactive system architecture diagram](docs/technical/system-architecture.html) (Traditional Chinese) for the server authority, sync boundary, three client profiles, and Vulkan rendering path.

Client renderer state:

- Alpha 51+ uses direct world takeover: once a complete Totem frame is ready, Totem presents into Minecraft's main render target and vanilla level drawing is skipped. HUD/GUI remain independent.
- Alpha 53 bounds internal ray-tracing pixel work per quality preset so fullscreen framebuffer size no longer multiplies RT cost without limit.
- Alpha 57 retunes GI to 1/2/3 samples and ray distance to 32/64/96/128 blocks with 64 as the default.
- Alpha 58/59 replace the old renderer on/off UI with a persistent **Minecraft / Totem Lumen render profile** directly inside Video Settings -> Quality & Performance.
- P14E exact water/lava geometry is implemented and shares the nearest-hit path with static geometry, entities and reflection; detailed runtime geometry/optics validation remains.
- P17 Player/LivingEntity dynamic geometry and the generic entity material ABI are implemented. Spider-eye emissive behavior is runtime-validated. Items, vehicles, projectiles, display/text/custom renderers, armor/equipment, alpha silhouettes and first-person view models remain follow-ups.
- P18A/P18B/P18C LabPBR integration is implemented: renderer-resolved texture identity, bounded PBR texture data, shared normal/AO/roughness/metal/emission shading, alpha coverage and animated PBR frame selection. P18D entity/block-entity fidelity remains.
- Alpha 49's contiguous P17 upload is the accepted MoltenVK upload path after Alpha 48's split-copy regression.
- Whole-mega-shader optimization is not the current strategy: shaderc Osize failed with SPIR-V ID overflow. Future performance work targets measured hot paths, reusable primary-hit/material data and smaller bounded passes.
- Server gameplay lighting GL0 is complete; GL1/GL2 are implemented pending runtime validation; GL4 profiling/scale validation is the next server-side gate.

The authoritative milestone/status list lives in [docs/ROADMAP.md](docs/ROADMAP.md), with detailed design/status documents indexed by [docs/plans/PLANNING_INDEX.md](docs/plans/PLANNING_INDEX.md).

## Runtime requirements

- Minecraft Java Edition 26.4
- Fabric Loader 0.20.1 or newer
- Fabric API for Minecraft 26.4
- Java 25 (normally provided by the Minecraft launcher/server runtime)
- A Minecraft-compatible Vulkan backend **only when using the client renderer**

The client renderer must actually be launched with Minecraft's Vulkan backend. Totem Lumen intentionally has no OpenGL renderer or fallback. Development `runClient` already requests Vulkan; normal launcher profiles must also be configured to use Vulkan.

A dedicated server does not need Vulkan, MoltenVK, a GPU renderer, or shader tooling.

On Apple Silicon, the client uses the Vulkan backend exposed by Minecraft. Minecraft handles the MoltenVK-to-Metal translation; users should not install MoltenVK separately.

## Development

```text
Server world/data packs
  -> authoritative RGB gameplay-light rules / packed gameplay-light field
  -> hostile-spawn and future deterministic gameplay queries

Minecraft client extraction / submission
  -> static BlockStateModel geometry
  -> block-entity Model/ModelPart geometry
  -> exact P14E fluid faces
  -> dynamic Player/LivingEntity geometry
  -> P18 renderer-resolved texture/material data
  -> immutable/copy-owned CPU scene
  -> Vulkan GPU scene
       -> static voxel/model regions
       -> fluid tail
       -> P17 dynamic entity/material tail
       -> P18 texture/material tail
  -> unified full-lighting compute
       -> primary visibility
       -> P13 environment / sun / moon / stars
       -> P15 transmission
       -> local lights
       -> one-bounce GI
       -> P17 entity nearest-hit
       -> P18 LabPBR shading
  -> optional P16 reflection compute pass
  -> direct world takeover presentation into Minecraft main render target
  -> hand / HUD / GUI
```

Current execution direction:

```text
Minecraft 26.4 migration baseline
  -> finish P14D/P14E/P17/P18 runtime and coverage gates
  -> primary-hit/G-buffer + reflection/GI performance architecture
  -> GL4 gameplay-light profiling / GL5 hardening
  -> P19+ hardware RT / ReSTIR / adaptive sampling / dynamic resolution
```

Development client runs request the Vulkan backend.

Until the Gradle wrapper binary is generated in-repository, use Gradle 9.8.0 locally:

```bash
gradle build
gradle runClient
```

CI installs Gradle 9.8.0 explicitly. The development client uses `run/client-26.4`, leaving the earlier 26.2 and 26.3 test worlds untouched.

Stop `runClient` before rebuilding, then start it again. The development client reads `build/classes` directly; compiling while it runs can replace a class between loads and crash the game. A running client does not hot-update to the new mod code.

## Documentation

- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — client/server layering and hard architectural boundaries.
- [`docs/ROADMAP.md`](docs/ROADMAP.md) — renderer roadmap and completed milestones.
- [`docs/validation/LUMEN_PROFILE_HANDOFF_2026-09-30.md`](docs/validation/LUMEN_PROFILE_HANDOFF_2026-09-30.md) — current Totem Lumen profile evidence, lifecycle change, open gates and next validation steps.
- [`docs/technical/P13_OVERWORLD_MOON.md`](docs/technical/P13_OVERWORLD_MOON.md) — Alpha 40 Overworld night sky: moon disk, eight-step lunar phase, procedural stars, transport and runtime validation.
- [`docs/technical/P14C_GENERIC_BLOCK_MODELS.md`](docs/technical/P14C_GENERIC_BLOCK_MODELS.md) — generic static block-model extraction, generic mesh ABI/GPU layout, geometry-domain completeness matrix and future-proofing rules.
- [`docs/technical/P14D_BLOCK_ENTITY_GEOMETRY.md`](docs/technical/P14D_BLOCK_ENTITY_GEOMETRY.md) — block-entity renderer geometry capture, stable mutable mesh slots, lifecycle, limitations and runtime validation.
- [`docs/technical/P14E_EXACT_FLUID_GEOMETRY.md`](docs/technical/P14E_EXACT_FLUID_GEOMETRY.md) — exact renderer-resolved water/lava geometry, GPU ABI, optics and runtime validation.
- [`docs/technical/P17_DYNAMIC_ENTITIES.md`](docs/technical/P17_DYNAMIC_ENTITIES.md) — Player/LivingEntity capture, dynamic broad phase, generic material ABI, upload/performance work and remaining entity renderer coverage.
- [`docs/technical/P18_RESOURCE_PACK_LABPBR.md`](docs/technical/P18_RESOURCE_PACK_LABPBR.md) — LabPBR resource-pack integration, shared PBR shading, alpha coverage, animated textures and P18D follow-ups.
- [`docs/technical/RENDERER_SETTINGS.md`](docs/technical/RENDERER_SETTINGS.md) — Alpha 59 render profiles, Quality & Performance UI, runtime quality ranges and scene-header controls.
- [`docs/technical/P16_REFLECTION_ROUGHNESS.md`](docs/technical/P16_REFLECTION_ROUGHNESS.md) — surface fallback values, reflection model, performance scope and runtime validation.
- [`docs/validation/P16_MOLTENVK_PIPELINE_STALL.md`](docs/validation/P16_MOLTENVK_PIPELINE_STALL.md) — Alpha 34/35 MoltenVK pipeline findings and the Alpha 36 multi-pass resolution.
- [`docs/technical/P16_MULTIPASS_SPLIT.md`](docs/technical/P16_MULTIPASS_SPLIT.md) — Alpha 36 pass boundaries, synchronization, fallback semantics and runtime validation.
- [`docs/technical/PERSISTENT_VULKAN_PIPELINE_CACHE.md`](docs/technical/PERSISTENT_VULKAN_PIPELINE_CACHE.md) — Alpha 37 startup measurements, Alpha 38 VkPipelineCache persistence design, fallback semantics and validation gate.
- [`docs/technical/SERVER_GAMEPLAY_LIGHTING.md`](docs/technical/SERVER_GAMEPLAY_LIGHTING.md) — authoritative RGB gameplay-lighting design, resource estimates, budgets and validation plan.
- [`docs/plans/in-progress/GAMEPLAY_LIGHTING_ROADMAP.md`](docs/plans/in-progress/GAMEPLAY_LIGHTING_ROADMAP.md) — implementation phases and follow-up work for the server subsystem.
- [`docs/technical/LIGHTING_WORLD_RULES.md`](docs/technical/LIGHTING_WORLD_RULES.md) — data-pack block lighting rule format.
- [`docs/plans/PLANNING_INDEX.md`](docs/plans/PLANNING_INDEX.md) — index of planning documents and decision tables.

## License

Apache-2.0, matching the existing Totem series repositories.
