package com.yucareux.tellusminimap;

import java.util.Objects;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TellusMinimap {
    public static final String MOD_ID = "tellus_minimap";
    public static final Logger LOGGER = LoggerFactory.getLogger("Tellus Minimap");
    private TellusMinimap() {}
    public static Identifier id(String path) {
        return Objects.requireNonNull(Identifier.tryParse(MOD_ID + ":" + path), "identifier");
    }
}
