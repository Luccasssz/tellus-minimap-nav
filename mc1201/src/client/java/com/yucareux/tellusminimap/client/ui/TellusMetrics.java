package com.yucareux.tellusminimap.client.ui;

/**
 * Shared spacing and sizing tokens for the Tellus spatial UI.
 *
 * <p>The values deliberately remain small and pixel-aligned so the visual language still belongs in
 * Minecraft instead of looking like a transplanted mobile application.</p>
 */
public final class TellusMetrics {
   public static final int SPACE_1 = 2;
   public static final int SPACE_2 = 4;
   public static final int SPACE_3 = 6;
   public static final int SPACE_4 = 8;
   public static final int SPACE_5 = 12;
   public static final int SPACE_6 = 16;
   public static final int SPACE_7 = 20;

   public static final int CONTROL_HEIGHT = 20;
   public static final int COMPACT_CONTROL_HEIGHT = 18;
   public static final int ICON_BUTTON_SIZE = 20;
   public static final int SEARCH_HEIGHT = 22;
   public static final int SEARCH_MIN_WIDTH = 150;
   public static final int SEARCH_MAX_WIDTH = 340;
   public static final int POPUP_PADDING = 4;
   public static final int POPUP_ROW_HEIGHT = 26;

   public static final int CORNER_SMALL = 2;
   public static final int CORNER_MEDIUM = 3;
   public static final int BORDER = 1;

   public static final int MAP_EDGE = 7;
   public static final int TARGET_FLOATING_WIDTH = 230;
   public static final int TARGET_FLOATING_HEIGHT = 68;
   public static final int TARGET_INSPECTOR_WIDTH = 238;
   public static final int TARGET_INSPECTOR_MIN_HEIGHT = 88;
   public static final int TARGET_SHEET_HEIGHT = 68;

   public static final int BREAKPOINT_FLOATING = 560;
   public static final int BREAKPOINT_INSPECTOR = 1280;
   public static final int BREAKPOINT_SETTINGS_PREVIEW = 650;

   private TellusMetrics() {}
}
