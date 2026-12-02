# Server Lighting World Rules

Totem Lumen Alpha 32 treats emissive color and stable gameplay intensity as server-authoritative world data. Rules are loaded from the world's enabled server data packs. Emissive color is synchronized to compatible Totem Lumen clients; gameplay intensity remains server-side and feeds the authoritative RGB gameplay-light field.

## Rule location

Each block has one JSON resource. The resource namespace and relative path identify the block:

```text
data/<block namespace>/totem_lumen/lighting/<block path>.json
```

Examples:

```text
data/minecraft/totem_lumen/lighting/torch.json
    -> minecraft:torch

data/minecraft/totem_lumen/lighting/soul_torch.json
    -> minecraft:soul_torch

data/examplemod/totem_lumen/lighting/crystal_lamp.json
    -> examplemod:crystal_lamp
```

Minecraft's normal data-pack stack determines which resource wins when several enabled packs provide the same path.

## Format

```json
{
  "emission_color": [15, 8, 3, 13]
}
```

The four integer channels are R, G, B and A, each from 0 through 15. RGB
stores unmultiplied chroma and A stores gameplay-light intensity. For a block
with an explicit rule, the field is required and supplies all four channels.

A normally non-emissive BlockState does not become a source. A configured
source with A equal to zero does not emit gameplay light. Invalid rules fail
reload instead of partially applying an inconsistent authoritative state.

The built-in generated palette chooses the alpha of each actual block state,
so state-dependent vanilla lights retain their normal emission levels. A
per-block data-pack RGBA rule sets alpha explicitly.

Server `block_overrides` may set `emission_color` to an explicit RGBA
array, or set `gameplay_strength` alone to override only A. Do not set
both fields on the same override because RGBA already includes A.

## Runtime behavior

- Server data resources own the authoritative rule set.
- Joining compatible clients receive the complete RGBA rule snapshot.
- Successful `/reload` broadcasts the new color snapshot.
- Each synchronized rule includes its four integer channels.
- The client receives the rule intensity for RGB prediction.
- The server keeps all vanilla-emissive positions in a sparse source index, including sources currently configured to gameplay strength `0`. This allows `/reload` to re-enable them without scanning every loaded voxel.
- Rule changes queue bounded local relights instead of synchronously rebuilding the loaded world.
- Blocks without an explicit rule use Totem Lumen's shared built-in fallback tint and their vanilla emission level.

See [`SERVER_GAMEPLAY_LIGHTING.md`](SERVER_GAMEPLAY_LIGHTING.md) for storage, propagation, spawning, spectral sensitivity, dimension lighting and performance budgets.
