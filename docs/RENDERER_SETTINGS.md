# Totem Lumen Renderer Settings

## Status

**Alpha 59 render-profile Video Settings integration: IMPLEMENTED / CI PASS; in-world UX validation pending**

Entry point:

```text
Options -> Video Settings -> Quality & Performance
```

The native **Quality & Performance** section contains a persistent render-profile selector:

```text
Render profile: Minecraft / Totem Lumen
```

Minecraft profile keeps the vanilla world-render quality controls. Totem Lumen profile removes only the vanilla controls whose world-render effect is replaced by Totem and shows Totem GI/shadow/ray-distance/internal-resolution/reflection/temporal/denoise controls in the same section. Shared display/interface and scene-availability settings remain visible in both profiles.

The vanilla brightness/gamma slider is kept as Minecraft's own `Options.gamma()` instance and is displayed in the native Quality & Performance section alongside these controls; Totem Lumen does not create a second brightness setting.

Pipeline status and developer Render View controls remain on **Diagnostics & Render View**.

## Minecraft RGB terrain lighting

When **Minecraft + RGB Lighting** is selected, the RGB lighting control offers
CPU and experimental GPU RGBA terrain paths. The choice is saved in
`config/totem-lumen.properties`. Both paths consume the CPU-maintained gameplay
and predicted light field, including held lights. The GPU path uploads a combined
snapshot and samples RGBA on the GPU for native terrain. Entity lighting still
uses the existing CPU path. GPU terrain is a distinct approximation whose sky,
face-direction sampling and emissive surfaces can differ from the CPU path.

The GPU path keeps using CPU terrain until its native pipelines and atlas are
ready. It returns to CPU terrain when the atlas exceeds 1,024 non-empty light
sections, an upload fails, or a draw pipeline is unavailable. Atlas updates are
coalesced at intervals of 250 ms, so changes may appear later than on the CPU
path. The GPU atlas stays resident; only changed sections are uploaded, and the
section index is rebuilt when sections are added or removed. The CPU still
constructs and compares a combined snapshot when the light field changes.
Diagnostics log the active path, changed sections, uploaded bytes and duration.
Vulkan resource ownership and completion fences are managed by Minecraft's GPU
device; no additional player-side tools are required.

## Defaults and ranges

| Setting | Values | Default | Runtime effect |
| --- | --- | --- | --- |
| Render profile | Minecraft / Totem Lumen | Totem Lumen | Selects which world-renderer owns presentation and which quality controls are shown |
| GI quality | Low / Balanced / High | Balanced | 1 / 2 / 3 one-bounce GI samples per frame |
| Shadow quality | Low / Balanced / High | Balanced | 1 / 2 / 4 Sun/Moon soft-shadow rays and 1 / 2 / 4 samples across each local emissive face |
| Ray distance | 32 / 64 / 96 / 128 blocks | 64 | Primary/shared scene trace distance |
| Internal resolution | Low / Balanced / High | Balanced | 50% / 67% / 100% scale until the preset pixel ceiling is reached; LOW ≈512x288 budget, BALANCED ≈768x432, HIGH ≈1280x720 |
| Reflections | Off / On | On | Enables the independent P16 reflection compute pass when it is ready |
| Water reflections | Off / On | On | Includes/excludes exact P14E water surfaces as reflection interfaces |
| Reflection bounces | 1 / 2 | 1 | Maximum iterative P16 reflection bounces |
| Reflection distance | 16 / 32 / 64 blocks | 64 | Per-bounce P16 trace distance |
| Temporal | Off / Fast / Stable | Stable | No history / 16-sample history / 64-sample history; direct history weight 0 / 0.65 / 0.80 |
| Denoise | Off / Fast / Quality | Fast | Spatial history radius 0 / 1 / 2 (1x1 / 3x3 / 5x5 bounds) |

All values persist in:

```text
config/totem-lumen.properties
```

The profile slider has three values: pure Minecraft rendering, Minecraft geometry with a
client-computed RGB terrain light field, and Totem Lumen. The server still owns gameplay light
queries and synchronizes world light-source rules, but does not stream the visual RGB field.
Legacy configs without `renderProfile`
migrate from the old `rendererEnabled` boolean automatically. The previous Alpha 59
`renderProfile=MINECRAFT` value migrates to `MINECRAFT_RGB`; legacy `reflectionBounces=0` remains
interpreted as reflections disabled.

In `MINECRAFT_RGB`, loaded block sources propagate three 0–15 channels on the client. Terrain
quads keep Minecraft/Indigo geometry, texture and alpha; their RGB vertex colors carry block and
sky illumination, and a neutral full-bright lightmap lookup prevents Minecraft's scalar block
light from whitening that terrain. Source removal recomputes neighboring contributions under a
tick budget, then publishes the completed local region without exposing the intermediate clear.
Only changed mesh sections and the boundary neighbors needed for vertex interpolation are marked
dirty. In the Overworld, daylight uses the vanilla sky-light factor, sky color, ambient color,
brightness setting, and lightmap response. Smooth sky levels interpolate adjacent lightmap
entries. Twilight blends back into the RGB night palette. Because sky RGB is baked into terrain
vertices, time/sky-epoch changes queue a bounded refresh of loaded sections known to receive sky
light, nearest first; they do not invalidate all compiled geometry at once. Ordinary torches use
a slightly less-red warm-white fallback, while soul and redstone torches keep their own palettes.
Lit redstone ore and deepslate redstone ore use the redstone-torch red for their emitted light;
unlit ore remains non-emissive.
Server and client propagation store light chroma in RGB and attenuation in A within the existing
16-bit field. The A channel is light intensity, not texture transparency, so a warm torch does not
leave a pure-red fringe at its dim edge. This also changes the RGB field
used by server gameplay-light queries. Particles, fluids and some non-terrain render
families still use their own lighting; the profile is not a complete
replacement of Minecraft's lighting pipeline.

On Indigo terrain, smooth lighting interpolates effective RGB at each quad vertex in floating
point from neighboring light voxels. It does not round the surface average back into four-bit
RGBA, which had produced conspicuous colored squares. With smooth lighting disabled, the quad
uses one unblended block/face value. The texture's original vertex alpha is preserved.

## RGB source combination

At each shaded position, evaluate each contributing light after its distance falloff
and applicable visibility or occlusion. Take the maximum red, green and blue
contributions independently across sources. The three maxima may come from different
sources. Two identical overlapping lights should produce the same direct illumination
as one. For example, contributions of (0.8, 0.2, 0.0) and (0.3, 0.1, 0.7) should yield
(0.8, 0.2, 0.7) in either order.

The server gameplay field already merges propagated candidates per channel.
Minecraft RGB merges held and placed light per channel at each terrain sample. The bundled default lighting pack
uses a 1.0 brightness multiplier. Totem Lumen local lights and the Raster Ray
direct-light preview still use their existing renderer-specific composition. Minecraft Pure uses vanilla world lighting.

## Held lighting

Minecraft RGB reads the tracked main-hand and offhand equipment of players and living mobs
within 48 blocks. It resolves luminous block items and lava buckets using the same emission
rules as placed blocks. A Totem Lumen server can disable held lighting. Older servers that
provide only the equipment snapshot retain their original source list. A vanilla server
needs no mod for the client-side effect. Held lighting has no effect on spawning.

When the estimated hand is inside an opaque block, the light starts on the holder's side.
Movement updates the source cell on the next client tick. Propagation and terrain mesh
refreshes run incrementally, so more distant surfaces can follow later. Solid blocks stop
the flood and openings allow light through. Held and placed light merge by channel before
terrain shading. A smooth roll-off above 75% artificial illumination preserves bright-end
gradients. The vignette samples the merged field at the camera eye.

World player and mob models, including first-person bare arms, sample the RGB field.
Large world models interpolate a bounded grid of extracted colors across the mesh.
Ordinary layers preserve material color, transparency and directional shading. Emissive
layers retain their intrinsic lighting. Minecraft Pure skips hand-light capture.
`TOTEM_LUMEN` uploads the same moving sources to four reserved light
records in the Vulkan scene and shades them directly, without repacking static sections on motion.
At most four nearby hand lights are presented per client frame; the packet is capped at sixteen.
The resolved models for luminous block items use full-bright lightmap coordinates as well, so a
held or dropped torch/lantern surface remains visible like the corresponding placed emitter
instead of only illuminating nearby geometry. Non-luminous items keep their supplied lightmap.

## Runtime ABI

The current 96-word scene header carries runtime quality/state fields without widening the per-voxel record.

| Word | Meaning |
| ---: | --- |
| 7 | primary/shared ray distance as float bits |
| 42 | reflection bounce count (1..2) |
| 43 | reflection distance as float bits |
| 44 | GI samples per frame (1/2/3) |
| 45 | Sun/Moon shadow samples (1/2/4) |
| 46 | effective reflection-pass-active flag (user enabled and P16 ready) |
| 47 | exact-water reflection toggle |
| 48 | temporal history sample limit (0/16/64) |
| 49 | direct temporal history weight as float bits |
| 50 | spatial denoise radius (0/1/2) |

Changing a runtime setting increments a renderer settings revision. P5 invalidates temporal history on the next frame so quality/range changes cannot blend against incompatible history.

## Internal-resolution ownership

Alpha 53 changed internal resolution from an unbounded viewport percentage into a percentage plus per-preset pixel budget. This prevents fullscreen desktop resolution from multiplying ray-tracing work by several times.

Current budgets:

- LOW: 50% scale, capped near a 512x288-equivalent pixel count;
- BALANCED: 67% scale, capped near 768x432;
- HIGH: native scale, capped near 1280x720.

For viewports below the cap, the configured percentage is used normally. Above it, width is reduced by the square root of the pixel-budget ratio while preserving the viewport aspect ratio.

Alpha 51 also removed the old HUD-overlay presentation model. Render/history resources now match the active internal extent. Totem compute output is presented directly into Minecraft's main render target, and vanilla level drawing is cancelled only after a complete Totem frame is ready.

Consequences:

- changing fullscreen/window size can change the active internal extent without scaling RT work without bound;
- the final screen image is an upscale of the bounded Totem output when the framebuffer exceeds the preset budget;
- F1 affects HUD/GUI only and does not reveal a second vanilla world beneath Totem;
- internal-resolution changes still rebuild size-dependent output/history resources, but do not require shader source changes.

## Shadow ordering

Runtime Sun/Moon soft-shadow sampling is deliberately layered **after P15 glass transmission**:

```text
P12/P13 lighting
  -> P14 geometry
  -> P13 sky occlusion
  -> P15 colored transmission
  -> runtime shadow-quality sampling
  -> P14E / P17 staged geometry and optics
```

This preserves P15's colored-glass source markers and averages RGB transmission across the selected 1/2/4 directional samples instead of replacing glass with binary visibility.

Local emissive blocks are no longer shaded as center-point emitters. For each receiver, the renderer selects the block face oriented toward that receiver and evaluates 1 / 2 / 4 samples across the face. Each sample has its own receiver cosine, emitter cosine, range attenuation and P15 RGB visibility/transmission ray. The same Shadow Quality setting controls both Sun/Moon soft-shadow sampling and local emissive-face sampling.

## Startup and recompile fallback

Totem Lumen no longer exposes the simplified bootstrap renderer as a player-visible presentation.

- Minecraft's normal world render stays visible while the Vulkan bootstrap and full P12-P18 material-aware base compile or whenever the Minecraft render profile is selected.
- The player's currently selected resource pack stays selected; Totem Lumen does not force a resource-pack reload or replace the user's pack.
- The bootstrap program exists only to establish the live Vulkan scene/storage contract needed to compile the full renderer.
- Totem does not cancel vanilla level drawing until the full base pipeline is ready **and** a complete Totem frame has finished.
- If the full base compile fails, Minecraft's normal renderer remains usable for the rest of the session.
- Pressing **Recompile Renderer Pipelines** returns presentation ownership to Minecraft until the replacement full-base frame is ready.
- P17 dynamic-entity tracing is part of the unified production base; only P16 reflections remain an independent optional staged pipeline.

This provides the intended "ordinary Minecraft first, advanced lighting when ready" startup path without an expensive resource reload.

### Compile acceleration

Renderer compilation is split into **preparation** and **scene binding**:

- the tiny Vulkan bootstrap is prepared first so Minecraft remains responsive;
- as soon as the Vulkan device/bootstrap are ready, the full GI / sky / geometry / material pipeline begins compiling even if the player is still in menus;
- player/entity nearest-hit tracing is compiled directly into that same full-lighting pipeline, so MoltenVK does not compile a second near-duplicate 100k+ character base shader;
- after the unified full-lighting pipeline is prepared, the independent reflection pass begins its background prewarm;
- entering a world allocates the scene storage buffer and binds already-prepared pipelines to it instead of starting their expensive driver compilation from scratch.

Two persistent caches are used across launches:

```text
cache/totem-lumen/spirv/v1/<source-hash>.spv
cache/totem-lumen/vulkan-pipelines/<gpu-driver-identity>.bin
```

The SPIR-V cache is keyed by the complete generated GLSL source, target environment and optimization mode, so any shader change invalidates only the affected entry automatically. The Vulkan pipeline cache is keyed by vendor/device/driver/pipeline-cache UUID and is shared by all Totem compute pipelines for the lifetime of the client session.

Logs report SPIR-V HIT/MISS, Vulkan pipeline-cache session HIT/MISS and per-pipeline driver creation time. These timings are the baseline for deciding whether later work should target shader generation or MoltenVK/Metal compilation.

The shared Vulkan pipeline cache does not serialize the whole `vkCreateComputePipelines` call. Independent driver builds may enter pipeline creation concurrently; cache serialization to disk is deferred until all active builds finish.

Apple M4 cold-run measurements showed why the unified base is necessary: the old full-lighting pipeline took about 16m33s in MoltenVK/Metal and the separate near-duplicate entity-enhanced base took another about 20m17s. Warm-cache runs reduced those same driver calls to single-digit milliseconds. The runtime therefore now compiles one unified full-lighting/entity pipeline instead of paying both cold costs.

### Compile progress HUD

With beta rendering enabled, the title screen and the visible in-world HUD show background shader preparation for each compiling profile, including while Minecraft Vanilla is presenting the world. Each Lumia and Raster Ray bar counts installed or already cached pipelines against the batch total. Optional Lumia actor variants have their own bar and can prepare after the main profile becomes available.

Totem Lumen shows stage-based progress for Vulkan backend discovery, bootstrap, full lighting, reflections and presentation. The driver provides no percentage within a single pipeline compile. Each bar disappears when its batch finishes or fails. Video Settings shows each profile's readiness or failure.

## Render profile

Alpha 58 replaces the user-facing renderer on/off toggle with a persistent render profile:

- `Minecraft`: Totem compute/presentation is bypassed and Minecraft owns normal level drawing;
- `Totem Lumen`: Totem submits compute frames and takes over level drawing after a complete Totem frame is ready.

Alpha 59 places this selector directly in the native **Quality & Performance** section. Switching profile reconstructs the Video Settings screen so the visible controls match the active renderer instead of leaving stale disabled rows.

When Totem Lumen is selected, vanilla controls that only affect the replaced world renderer are filtered from the page. Render distance, simulation distance, entity distance, fullscreen/resolution, FPS/VSync and interface settings remain available because they still affect scene availability or non-world presentation.

The profile is persistent. The old `rendererEnabled` property is retained only for backward compatibility/migration.

## Reflection semantics

The reflection master toggle skips P16 dispatch when disabled.

At two bounces, P16 performs a true second ray from the first reflected surface. It does not re-add the first reflection. The second bounce shares P14E/P17 geometry. If water reflections are disabled, raw exact-water hits are filtered out as reflection interfaces while P15 water transmission remains available to the base renderer.

## Diagnostics

The Diagnostics page retains:

- Vulkan bootstrap / unified full-lighting-and-entity / reflection compile state;
- full Render View cycling;
- one-click GI Composite;
- one-click P14E Fluid Geometry;
- F8 as the quick Render View shortcut.

## Build gate

CI must verify all runtime-setting shader markers and shaderc-compile:

1. bootstrap readiness;
2. unified full lighting + exact fluids + PBR + dynamic entities;
3. split reflection pass with dynamic-entity tracing.

Bootstrap remains free of these staged quality features and is never composited to the player. It exists only as an internal readiness/compilation bridge, so cold startup cannot replace normal Minecraft presentation with a partial Totem renderer.
