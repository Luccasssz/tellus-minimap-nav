package com.yucareux.tellusminimap.client.minimap;


public record MinimapBounds(int x, int y, int width, int height) {
   public int right() {
      return this.x + this.width;
   }

   public int bottom() {
      return this.y + this.height;
   }

   public int centerX() {
      return this.x + this.width / 2;
   }

   public int centerY() {
      return this.y + this.height / 2;
   }

   public int radius() {
      return Math.min(this.width, this.height) / 2;
   }
}
