package de.tomalbrc.filament.registry;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import de.tomalbrc.filament.Filament;
import de.tomalbrc.filament.util.Constants;
import de.tomalbrc.filament.util.resource.FilamentSynchronousResourceReloadListener;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.LayeredRegistryAccess;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.jspecify.annotations.NonNull;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.Map;

public class BiomeModifications {
    public static final Map<Identifier, JsonObject> TO_REGISTER = new Object2ObjectOpenHashMap<>();
    private static boolean locked = false;

    public record AddFeaturesBiomeModifier(HolderSet<Biome> biomes, HolderSet<PlacedFeature> features,
                                           GenerationStep.Decoration step) {
        public static final Identifier ID = Identifier.fromNamespaceAndPath(Constants.MOD_ID, "add_features");
        public static final MapCodec<AddFeaturesBiomeModifier> CODEC = RecordCodecBuilder.mapCodec(
                builder -> builder
                        .group(
                                Biome.LIST_CODEC.fieldOf("biomes").forGetter(AddFeaturesBiomeModifier::biomes),
                                PlacedFeature.LIST_CODEC.fieldOf("features").forGetter(AddFeaturesBiomeModifier::features),
                                GenerationStep.Decoration.CODEC.fieldOf("step").forGetter(AddFeaturesBiomeModifier::step))
                        .apply(builder, AddFeaturesBiomeModifier::new)
        );
    }

    public static void register(InputStream inputStream, Identifier id) throws IOException {
        var parsed = JsonParser.parseReader(new InputStreamReader(inputStream));
        if (!parsed.isJsonObject()) {
            Filament.LOGGER.warn("Skipping non-object biome modification \"{}\".", id);
            return;
        }
        TO_REGISTER.put(id, parsed.getAsJsonObject());
    }

    public static void addAll(LayeredRegistryAccess<RegistryLayer> server) {
        try {
            for (Map.Entry<Identifier, JsonObject> element : TO_REGISTER.entrySet()) {
                var json = element.getValue();
                if (json == null) {
                    continue;
                }

                var typeJson = json.get("type");
                if (typeJson == null || !typeJson.isJsonPrimitive() || !typeJson.getAsJsonPrimitive().isString()) {
                    continue;
                }

                var typeId = Identifier.tryParse(typeJson.getAsString());
                if (AddFeaturesBiomeModifier.ID.equals(typeId)) {
                    var dataResult = AddFeaturesBiomeModifier.CODEC.decoder().decode(RegistryOps.create(JsonOps.INSTANCE, server.compositeAccess()), json);
                    dataResult.result().ifPresent(pair -> addFeatureModifier(pair.getFirst()));
                    dataResult.ifError(err -> Filament.LOGGER.error("Failed to decode biome modification \"{}\": {}", element.getKey(), err.message()));
                }
            }
        } finally {
            TO_REGISTER.clear();
            locked = true;
        }
    }

    private static void addFeatureModifier(AddFeaturesBiomeModifier modifier) {
        for (Holder<PlacedFeature> featureHolder : modifier.features) {
            featureHolder.unwrapKey().ifPresent(feature -> {
                net.fabricmc.fabric.api.biome.v1.BiomeModifications.addFeature(x -> {
                    for (Holder<Biome> biomeHolder : modifier.biomes) {
                        if (x.getBiomeHolder().is(biomeHolder))
                            return true;
                    }

                    return false;
                }, modifier.step, feature);
            });
        }
    }

    public static class BiomeModificationsDataReloadListener implements FilamentSynchronousResourceReloadListener {
        @Override
        public @NonNull Identifier getFabricId() {
            return Identifier.fromNamespaceAndPath(Constants.MOD_ID, "biome_modifications");
        }

        @Override
        public void onResourceManagerReload(@NonNull ResourceManager resourceManager) {
            if (locked) {
                return;
            }
            load("worldgen/biome_modifications", null, resourceManager, (id, inputStream) -> {
                try {
                    BiomeModifications.register(inputStream, id);
                } catch (Exception e) {
                    Filament.LOGGER.error("Failed to load biome modifications \"{}\".", id);
                }
            });
        }
    }
}
