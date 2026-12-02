# Lumia village probe timings

## Scene and method

Measured 2026-12-01 with the beta.15-rc.6 renderer on Linux/Vulkan, NVIDIA RTX 5060 Ti, driver 595.99.02. The saved sunny village contained 12 stationary cows and 13 dropped items. The camera was fixed at (0.5, -56, -6.5), yaw 0°, pitch 8°. The client reported 1920×1080, a 32-chunk effective view distance, high GI/shadows/internal resolution, full local lights, reflections, water reflections, entity tracing and detailed block shapes. The measurements cover a settled view with fixed sunlight.

A diagnostic uniform selected shader paths in one process. All stages retained direct sunlight, local lights, reflections and floor bounce. Each stage ran in three interleaved 4.5-second windows, after a one-second settling period at each switch. The orders were 0/1/3/4/2, 2/4/3/1/0 and 1/2/0/3/4. Each delta subtracts the mean GPU timestamp duration of the Solid pass from that round's full-path mean. The analysis admitted 134 sampled frames across the 15 windows, each with one complete Solid pass and one complete game-render interval.

## Ambient lighting costs

| Diagnostic stage | Work omitted | Round 1 (ms saved) | Round 2 | Round 3 | Mean |
| --- | --- | ---: | ---: | ---: | ---: |
| 1 | Ambient four-point read at a joint daylight cache hit | 0.075 | −0.029 | 0.062 | 0.036 |
| 2 | Entire ambient filtered fallback, including partial cache reads and live ground updates | 8.033 | 8.096 | 8.043 | 8.057 |
| 3 | Sky access and sky irradiance at live ambient probe corners | 5.701 | 5.637 | 5.666 | 5.668 |
| 4 | Ground bounce at live ambient probe corners | 1.484 | 1.636 | 1.528 | 1.549 |

The full-path Solid times were 17.394, 17.432 and 17.476 ms. Stages 3 and 4 remove work contained in stage 2. Shared placement, texture reads and shader scheduling affect these differences. Stage 1 retains cache lookup and validation. The experiment measures marginal time and provides no cache-hit count. Skipping the ambient blend on joint cache hits gave a difference comparable to run-to-run variation. Live sky access was the largest individual component in this scene.

## Fallback experiment

A second diagnostic build checked the starting voxel at each live ambient corner. An unknown starting cell terminates the static trace immediately. A fully opaque starting cell blocks sky rays immediately. In both cases the ground ray has no usable donor. The experimental path reconstructed that ambient result and skipped the downstream tracing for these two cases. All other starting cells used the existing path.

Across four alternating A/B pairs (60 sampled frames), Solid time savings were 0.003, 0.094, 0.025 and −0.002 ms, averaging 0.030 ms. This gain was too small and variable to justify the added per-corner texture lookup and branch. The experiment remains confined to the diagnostic build. A higher-value follow-up is to count repeated static sky probes by their exact positions after clipping, to estimate what a sky-visibility cache could reuse without moving samples across doors or roof edges.
