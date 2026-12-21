package local.halo;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;

/** Artwork work done once per title, off the main thread: the blurred backdrop and its colour; soft shapes. */
final class Art {
    private Art() {
    }

    static final int POSTER_W = 300, POSTER_H = 450;
    static final int WASH_W = 96, WASH_H = 54;

    /** The backdrop, small and heavily blurred: drawn full screen with filtering it reads as a 60 px blur. */
    static Bitmap wash(Bitmap art) {
        Bitmap small = Bitmap.createScaledBitmap(art, WASH_W, WASH_H, true);
        int[] px = new int[WASH_W * WASH_H];
        small.getPixels(px, 0, WASH_W, 0, 0, WASH_W, WASH_H);
        for (int pass = 0; pass < 3; pass++) {
            boxBlur(px, WASH_W, WASH_H, 3, true);
            boxBlur(px, WASH_W, WASH_H, 3, false);
        }
        Bitmap out = Bitmap.createBitmap(WASH_W, WASH_H, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, WASH_W, 0, 0, WASH_W, WASH_H);
        if (small != art) small.recycle();
        return out;
    }

    private static void boxBlur(int[] px, int w, int h, int r, boolean horizontal) {
        int[] out = new int[px.length];
        int lines = horizontal ? h : w, length = horizontal ? w : h;
        for (int line = 0; line < lines; line++) {
            for (int i = 0; i < length; i++) {
                int rs = 0, gs = 0, bs = 0, n = 0;
                for (int k = -r; k <= r; k++) {
                    int j = Math.max(0, Math.min(length - 1, i + k));
                    int c = horizontal ? px[line * w + j] : px[j * w + line];
                    rs += (c >> 16) & 0xFF;
                    gs += (c >> 8) & 0xFF;
                    bs += c & 0xFF;
                    n++;
                }
                int index = horizontal ? line * w + i : i * w + line;
                out[index] = 0xFF000000 | ((rs / n) << 16) | ((gs / n) << 8) | (bs / n);
            }
        }
        System.arraycopy(out, 0, px, 0, px.length);
    }

    /** A vivid colour from the artwork for glows and the progress ring, as the mockup picked it. */
    static int accent(Bitmap wash) {
        Bitmap tiny = Bitmap.createScaledBitmap(wash, 32, 18, true);
        float[] hsv = new float[3], best = {200, .3f, .8f};
        float score = -1;
        for (int y = 0; y < tiny.getHeight(); y++) {
            for (int x = 0; x < tiny.getWidth(); x++) {
                Color.colorToHSV(tiny.getPixel(x, y), hsv);
                float s = hsv[1] * hsv[1] * hsv[2] * (hsv[2] < .25f ? .4f : 1f);
                if (s > score) {
                    score = s;
                    best = hsv.clone();
                }
            }
        }
        if (tiny != wash) tiny.recycle();
        best[1] = Math.min(1f, best[1] * .9f + .1f);
        best[2] = Math.max(.75f, best[2]);
        return Color.HSVToColor(best);
    }

    /**
     * A soft white rounded rectangle, blurred once here so nothing is blurred while drawing: tinted, it is a
     * glow. Built at a quarter of its size and drawn scaled up, which keeps it smooth.
     * The shape sits in the middle of a box of (w + 2 margin) x (h + 2 margin).
     */
    static Bitmap soft(int w, int h, int margin, float radius, int blur) {
        final int q = 4;
        int bw = (w + 2 * margin) / q, bh = (h + 2 * margin) / q;
        Bitmap out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        c.drawRoundRect(margin / (float) q, margin / (float) q, (margin + w) / (float) q, (margin + h) / (float) q,
                radius / q, radius / q, p);
        int[] px = new int[bw * bh];
        out.getPixels(px, 0, bw, 0, 0, bw, bh);
        int[] a = new int[px.length];
        for (int i = 0; i < px.length; i++) a[i] = px[i] >>> 24;
        int r = Math.max(1, blur / q / 2);
        for (int pass = 0; pass < 3; pass++) {
            blurAlpha(a, bw, bh, r, true);
            blurAlpha(a, bw, bh, r, false);
        }
        for (int i = 0; i < px.length; i++) px[i] = (a[i] << 24) | 0xFFFFFF;
        out.setPixels(px, 0, bw, 0, 0, bw, bh);
        return out;
    }

    private static void blurAlpha(int[] a, int w, int h, int r, boolean horizontal) {
        int[] out = new int[a.length];
        int lines = horizontal ? h : w, length = horizontal ? w : h;
        for (int line = 0; line < lines; line++) {
            int sum = 0;
            for (int k = -r; k <= r; k++) sum += at(a, w, line, Math.max(0, Math.min(length - 1, k)), horizontal);
            for (int i = 0; i < length; i++) {
                out[horizontal ? line * w + i : i * w + line] = sum / (2 * r + 1);
                int add = Math.min(length - 1, i + r + 1), drop = Math.max(0, i - r);
                sum += at(a, w, line, add, horizontal) - at(a, w, line, drop, horizontal);
            }
        }
        System.arraycopy(out, 0, a, 0, a.length);
    }

    private static int at(int[] a, int w, int line, int i, boolean horizontal) {
        return horizontal ? a[line * w + i] : a[i * w + line];
    }

    static Matrix scaleTo(Bitmap b, int w, int h) {
        Matrix m = new Matrix();
        float s = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight());
        m.setScale(s, s);
        m.postTranslate((w - b.getWidth() * s) / 2f, (h - b.getHeight() * s) / 2f);
        return m;
    }
}
