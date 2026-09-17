package com.yucareux.tellusminimap.client.minimap;


public record MinimapThemeColors(
   int frame,
   int shadow,
   int border,
   int innerBorder,
   int accent,
   int text,
   int subtleText,
   int textShadow,
   int labelBackground,
   int labelBorder,
   int selfArrow,
   int otherArrow
) {
   public static MinimapThemeColors current() {
      return forTheme(ClientMinimapState.theme());
   }

   public static MinimapThemeColors forTheme(TellusMinimapSettings.Theme theme) {
      return switch (theme) {
         case LIGHT -> new MinimapThemeColors(
            0xEAF7F8FA, 0x44000000, 0xEE20242A, 0xFFF7F8FA, 0xFF3979D6,
            0xFF111418, 0xFF4B535D, 0x99FFFFFF, 0xEAF7F8FA, 0xFF2D333A,
            0xFFFFB000, 0xFF00A7C4
         );
         case HIGH_CONTRAST -> new MinimapThemeColors(
            0xFF000000, 0xAA000000, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFF00,
            0xFFFFFFFF, 0xFFFFFFFF, 0xFF000000, 0xF5000000, 0xFFFFFFFF,
            0xFFFFFF00, 0xFF00FFFF
         );
         case TRANSLUCENT -> new MinimapThemeColors(
            0x9913171C, 0x33000000, 0xCCEFF4FA, 0x887B8794, 0xCC5B9CFF,
            0xFFF7FAFD, 0xFFDCE4EC, 0xCC000000, 0xA611151A, 0xAAE8EEF5,
            0xFFFFD24A, 0xFF4AD9FF
         );
         case DARK -> new MinimapThemeColors(
            0xE6191C20, 0x55000000, 0xE6EAF0F6, 0xCC404850, 0xFF4A89F3,
            0xFFFFFFFF, 0xFFEEEEEE, 0xFF000000, 0xDD000000, 0xFF121417,
            0xFFFFFF00, 0xFF00FFFF
         );
      };
   }
}
