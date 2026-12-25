package com.casa.kiosk;

/** Compara el brillo de una cuadrícula de 8x8 entre dos imágenes. */
class Motion {
    static int[] grid(byte[] luma, int w, int h) {
        int[] sum = new int[64], count = new int[64];
        for (int y = 0; y < h; y += 4) for (int x = 0; x < w; x += 4) {
            int cell = y * 8 / h * 8 + x * 8 / w;
            sum[cell] += luma[y * w + x] & 255;
            count[cell]++;
        }
        for (int i = 0; i < 64; i++) sum[i] /= Math.max(1, count[i]);
        return sum;
    }

    /** Una mano cercana cambia al menos un cuarto de la imagen. */
    static boolean moved(int[] a, int[] b) {
        int changed = 0;
        for (int i = 0; i < 64; i++) if (Math.abs(a[i] - b[i]) > 22) changed++;
        return changed >= 16;
    }
}
