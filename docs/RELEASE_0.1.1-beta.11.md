# Totem Lumen 0.1.1-beta.11

Minecraft 26.3 · Fabric · Java 25

- In Video Settings, select Lumia to choose how often sunlight updates as the sun moves. The default is Every Frame. The 60 Hz and 30 Hz options retain the selected shadow quality. Block edits, moving entities and changes to the sampled area still refresh their shadows immediately.
- Lumia now reuses terrain column heights as the camera moves.
- In a fixed village view on an RTX 5060 Ti at 1920×1080, 32 chunks and full effects, changing Every Frame to 30 Hz reduced daylight probe updates from 57.7 to 29.9 per second. Average frame rate across three 12-second samples per setting rose from 57.8 to 64.0 FPS. Results vary by scene and GPU.
