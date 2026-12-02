# Totem Lumen 0.1.1-beta.14

Minecraft 26.3 · Fabric · Java 25

- Lumia now reuses sunlight and skylight samples across flat water at the height of the rendered surface. Sloping water and uncertain shoreline samples keep their per-surface lighting. In a 1080p enclosed-pool test on an RTX 5060 Ti with reflections and glass refraction disabled, terrain GPU time fell from 51.1 ms in beta.14 RC7 to 21.6 ms.
- Lumia video settings now include separate switches for glass refraction, glass reflections, water lighting and water reflections. Disabling water lighting retains the native lightmap, water texture and biome tint. Water reflections can stay enabled independently.
- Lumia reuses unchanged daylight samples as the camera moves, skips unnecessary background copies for glass, and accelerates ray tests on high-detail posed entity models.
