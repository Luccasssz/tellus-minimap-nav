package com.yucareux.tellusminimap;

import java.util.Objects;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Loader-neutral mod identity shared by every supported platform adapter. */
public final class TellusMinimap {
    public static final String MOD_ID = "tellus_minimap";
    public static final Logger LOGGER = LoggerFactory.getLogger("Tellus Minimap");

    private TellusMinimap() {}

    public static ResourceLocation id(String path) {
        return Objects.requireNonNull(ResourceLocation.tryParse(MOD_ID + ":" + path), "identifier");
    }
}
