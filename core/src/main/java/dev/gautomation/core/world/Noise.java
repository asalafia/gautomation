package dev.gautomation.core.world;

/** Ruído determinístico em coordenadas globais: o mesmo (seed, x, y) sempre dá o mesmo valor. */
final class Noise {
    private Noise() {}

    static long hash(long seed, long x, long y) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (y * 0xC2B2AE3D27D4EB4FL);
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }

    /** Valor em [0, 1). */
    static double unit(long seed, long x, long y) {
        return (hash(seed, x, y) >>> 11) * 0x1.0p-53;
    }

    /** Ruído de valor suavizado, em [0, 1]. */
    static double value(long seed, double x, double y) {
        long x0 = (long) Math.floor(x), y0 = (long) Math.floor(y);
        double fx = smooth(x - x0), fy = smooth(y - y0);
        double a = unit(seed, x0, y0), b = unit(seed, x0 + 1, y0);
        double c = unit(seed, x0, y0 + 1), d = unit(seed, x0 + 1, y0 + 1);
        double top = a + (b - a) * fx, bottom = c + (d - c) * fx;
        return top + (bottom - top) * fy;
    }

    /** Soma de oitavas, em [0, 1]. {@code scale} é o tamanho aproximado das manchas, em tiles. */
    static double fbm(long seed, double x, double y, double scale, int octaves) {
        double sum = 0, amp = 1, norm = 0, freq = 1 / scale;
        for (int i = 0; i < octaves; i++) {
            sum += amp * value(seed + i * 1013L, x * freq, y * freq);
            norm += amp;
            amp *= 0.5;
            freq *= 2;
        }
        return sum / norm;
    }

    private static double smooth(double t) {
        return t * t * (3 - 2 * t);
    }
}
