package dev.totem.lumen.render;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RemovedProfileMigrationTest {
    @Test
    void rasterPreferenceFallsBackWithoutChangingOtherProfiles() {
        assertEquals(RendererSettings.RenderProfile.MINECRAFT_RGB,
                RendererSettings.RenderProfile.parse("RASTER_RAY", RendererSettings.RenderProfile.MINECRAFT_PURE));
        assertEquals(RendererSettings.RenderProfile.LUMIA,
                RendererSettings.RenderProfile.parse("LUMIA", RendererSettings.RenderProfile.MINECRAFT_RGB));
    }
}
