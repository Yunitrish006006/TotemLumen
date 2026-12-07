package dev.totem.lumen.integration;

import dev.totem.lumen.network.GameplayLightSectionsPayload;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Map;

/** Build-time check that sky refreshes stay bounded and never delay source updates. */
public final class RgbSectionRefreshVerifier {
    private RgbSectionRefreshVerifier() {
    }

    public static void main(String[] args) {
        String dimension = "minecraft:overworld";
        ClientGameplayLightField.clear();
        for (int x = 0; x < 40; x++) {
            ClientGameplayLightField.markSkySectionDirty(dimension, x, 4, 0);
        }
        ClientGameplayLightField.markSectionDirty(dimension, 39, 4, 0);
        ClientGameplayLightField.markSectionDirty(dimension, 100, 4, 0);
        List<ClientGameplayLightField.SectionCoordinate> first =
                ClientGameplayLightField.drainDirtySections(dimension, 32);
        if (first.size() != 14 || first.get(0).x() != 39 || first.get(1).x() != 100) {
            throw new IllegalStateException("RGB source refresh must precede at most 12 sky sections");
        }
        if (first.stream().filter(section -> section.x() == 39).count() != 1) {
            throw new IllegalStateException("A source update must not duplicate its queued sky refresh");
        }
        List<ClientGameplayLightField.SectionCoordinate> second =
                ClientGameplayLightField.drainDirtySections(dimension, 32);
        if (second.size() != 12) {
            throw new IllegalStateException("Sky refresh budget must remain bounded on later ticks");
        }
        verifyMaterialOverride();
        verifyPacketBoundary();
        verifyNearbyPriority();
        verifyServerAuthority(dimension);
        ClientGameplayLightField.clear();
        System.out.println("RGB section refresh verification PASS: sourcePriority=true, skyBudget=12, "
                + "deduplicated=true, serverAuthority=true");
    }

    private static void verifyMaterialOverride() {
        var id = Identifier.fromNamespaceAndPath("minecraft", "overworld");
        var section = new ClientGameplayLightField.SectionCoordinate(id.toString(), 0, 4, 0);
        var baseline = new char[4096];
        baseline[0] = 0xF123;
        var packet = new GameplayLightSectionsPayload(id, 1, List.of(
                new GameplayLightSectionsPayload.Section(0, 4, 0, baseline)), true);
        ClientGameplayLightField.apply(packet);
        ClientGameplayLightField.replaceMaterialSection(section, true, null);
        ClientGameplayLightField.apply(packet);
        if (ClientGameplayLightField.packedAtCurrentDimension(0, 64, 0) != 0
                || ClientGameplayLightField.serverPackedAt(id.toString(), 0, 64, 0) != 0xF123)
            throw new IllegalStateException("A dark material result must survive gameplay sync");
        var transmitted = new char[4096];
        transmitted[0] = 0x7123;
        ClientGameplayLightField.replaceMaterialSection(section, true, transmitted);
        ClientGameplayLightField.apply(packet);
        if (ClientGameplayLightField.packedAtCurrentDimension(0, 64, 0) != 0x7123)
            throw new IllegalStateException("Gameplay sync replaced material transmission");
        ClientGameplayLightField.replaceMaterialSection(section, false, null);
        if (ClientGameplayLightField.packedAtCurrentDimension(0, 64, 0) != 0xF123)
            throw new IllegalStateException("Removing the material override must reveal gameplay light");
        ClientGameplayLightField.clear();
    }

    private static void verifyPacketBoundary() {
        Identifier nether = Identifier.fromNamespaceAndPath("minecraft", "the_nether");
        String dim = nether.toString();
        char[] cells = new char[4096];
        cells[8 * 16 + 8] = (char) 0xFF83; // Fire on the bottom face above a floor in the next mesh.
        var section = new GameplayLightSectionsPayload.Section(-1, 4, 0, cells);
        ClientGameplayLightField.apply(new GameplayLightSectionsPayload(nether, 1L, List.of(section), false));
        var expected = java.util.Set.of(new ClientGameplayLightField.SectionCoordinate(dim, -1, 4, 0),
                new ClientGameplayLightField.SectionCoordinate(dim, -1, 3, 0));
        if (!java.util.Set.copyOf(ClientGameplayLightField.drainDirtySections(dim)).equals(expected))
            throw new IllegalStateException("A newly synced fire must also refresh the floor mesh");
        ClientGameplayLightField.apply(new GameplayLightSectionsPayload(nether, 2L, List.of(), true));
        if (!java.util.Set.copyOf(ClientGameplayLightField.drainDirtySections(dim)).equals(expected))
            throw new IllegalStateException("Removing the fire must refresh the same floor mesh");
    }

    private static void verifyNearbyPriority() {
        String dimension = "minecraft:the_nether";
        for (int x = 10; x < 138; x++) ClientGameplayLightField.markSectionDirty(dimension, x, 4, 0);
        for (int x = -1; x <= 1; x++)
            for (int y = 3; y <= 5; y++)
                for (int z = -1; z <= 1; z++) ClientGameplayLightField.markSectionDirty(dimension, x, y, z);
        var first = ClientGameplayLightField.drainDirtySectionsNear(dimension, new net.minecraft.core.BlockPos(0, 64, 0), 32);
        if (first.size() != 32 || !first.getFirst().equals(new ClientGameplayLightField.SectionCoordinate(dimension, 0, 4, 0))
                || first.stream().filter(section -> section.x() >= 10).count() != 16
                || ClientGameplayLightField.drainDirtySections(dimension).size() != 123) {
            throw new IllegalStateException("Nearby mesh refresh must progress alongside queued dimension updates");
        }
    }

    private static void verifyServerAuthority(String dimension) {
        var section = new ClientGameplayLightField.SectionCoordinate(dimension, 0, 4, 0);
        char[] stable = new char[GameplayLightSectionsPayload.VOXEL_COUNT];
        stable[0] = (char) 0xF123;
        char[] prediction = new char[GameplayLightSectionsPayload.VOXEL_COUNT];
        prediction[0] = (char) 0xF456;
        Map<ClientGameplayLightField.SectionCoordinate, char[]> staged = Map.of(section, prediction);
        Identifier overworld = Identifier.fromNamespaceAndPath("minecraft", "overworld");
        ClientGameplayLightField.apply(new GameplayLightSectionsPayload(overworld, 1L,
                List.of(new GameplayLightSectionsPayload.Section(0, 4, 0, stable)), true));
        ClientGameplayLightField.replaceLocalRegion(dimension, 0, 64, 0, 0, 64, 0, staged);
        if (ClientGameplayLightField.localPackedAt(dimension, 0, 64, 0) != 0xF123
                || ClientGameplayLightField.setLocalPacked(dimension, 0, 64, 0, 0xF456)) {
            throw new IllegalStateException("A queued predictor job overwrote a stable server section");
        }

        ClientGameplayLightField.markSpeculativeRegion(dimension, 0, 64, 0, 0, 64, 0);
        ClientGameplayLightField.replaceLocalRegion(dimension, 0, 64, 0, 0, 64, 0, staged);
        if (ClientGameplayLightField.localPackedAt(dimension, 0, 64, 0) != 0xF456) {
            throw new IllegalStateException("A local block edit must retain immediate prediction");
        }
        ClientGameplayLightField.apply(new GameplayLightSectionsPayload(overworld, 2L,
                List.of(new GameplayLightSectionsPayload.Section(0, 4, 0, stable)), false));
        ClientGameplayLightField.replaceLocalRegion(dimension, 0, 64, 0, 0, 64, 0, staged);
        if (ClientGameplayLightField.localPackedAt(dimension, 0, 64, 0) != 0xF123) {
            throw new IllegalStateException("Server update did not retire local speculation");
        }

        ClientGameplayLightField.markSpeculativeRegion(dimension, 0, 64, 0, 0, 64, 0);
        ClientGameplayLightField.replaceLocalRegion(dimension, 0, 64, 0, 0, 64, 0, staged);
        ClientGameplayLightField.drainDirtySections(dimension);
        for (int tick = 0; tick < 200; tick++) {
            ClientGameplayLightField.advancePredictionTick();
        }
        if (ClientGameplayLightField.localPackedAt(dimension, 0, 64, 0) != 0xF123) {
            throw new IllegalStateException("Unacknowledged prediction must expire to server state");
        }
        if (!ClientGameplayLightField.drainDirtySections(dimension).contains(
                new ClientGameplayLightField.SectionCoordinate(dimension, 0, 3, 0))) {
            throw new IllegalStateException("Expiring boundary prediction must restore the adjacent floor mesh");
        }

        ClientGameplayLightField.drainDirtySections(dimension);
        ClientGameplayLightField.apply(new GameplayLightSectionsPayload(overworld, 3L, List.of(), true));
        if (ClientGameplayLightField.localPackedAt(dimension, 0, 64, 0) != 0
                || !ClientGameplayLightField.drainDirtySections(dimension).contains(section)) {
            throw new IllegalStateException("Full sync must refresh sections removed from the server field");
        }
    }
}
