package com.cardejibka.lighton.client.engine;

import com.mojang.blaze3d.platform.NativeImage;

/** Снимок цветной карты освещения после обработки игрой и модами. */
public final class DarkLift {
    static final float[] table = new float[256];
    static boolean available;

    private DarkLift() {}

    public static boolean keepDetail(NativeImage pixels) {
        boolean changed = false;
        for (int sky = 0; sky < 16; sky++) {
            for (int block = 0; block < 16; block++) {
                int abgr = pixels.getPixelRGBA(block, sky);
                if ((abgr & 255) < 3 && ((abgr >> 8) & 255) < 3 && ((abgr >> 16) & 255) < 3) {
                    pixels.setPixelRGBA(block, sky, 0xFF030303);
                    changed = true;
                }
            }
        }
        return changed;
    }

    public static void capture(NativeImage pixels) {
        for (int sky = 0; sky < 16; sky++) {
            for (int block = 0; block < 16; block++) {
                int abgr = pixels.getPixelRGBA(block, sky);
                // Все 24 бита BGR точно помещаются в один float. Размер uTable прежний.
                table[sky * 16 + block] = abgr & 0xFFFFFF;
            }
        }
        available = true;
    }
}
