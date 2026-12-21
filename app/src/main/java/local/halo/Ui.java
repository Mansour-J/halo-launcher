package local.halo;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Typeface;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

/** The design is drawn on a 1920x1080 stage, as the mockup was; px() turns its numbers into screen pixels. */
final class Ui {
    private Ui() {
    }

    static float S = 1f;

    static Typeface SORA_300, SORA_400, SORA_600, SORA_700, MONO_400, MONO_500;

    static final int VOID = 0xFF04060C;
    static final int TEXT = 0xFFEAF2FF;
    static final int DIM = rgba(214, 228, 255, .56f);
    static final int FAINT = rgba(214, 228, 255, .28f);
    static final int HUD = 0xFF8FE8FF;
    static final int LINE = rgba(143, 232, 255, .16f);
    static final int AMBER = 0xFFFFB547;
    /** The accent while the server is offline: the screen goes grey-blue. */
    static final int OFFLINE_ACCENT = 0xFF96A5BE;

    static final Interpolator EASE = new PathInterpolator(.16f, .84f, .24f, 1f);
    static final Interpolator EASE_IN_OUT = new PathInterpolator(.45f, 0f, .55f, 1f);

    static void init(Context context) {
        DisplayMetrics m = context.getResources().getDisplayMetrics();
        S = Math.max(m.widthPixels, m.heightPixels) / 1920f;
        AssetManager assets = context.getAssets();
        SORA_300 = font(assets, "fonts/Sora.ttf", 300);
        SORA_400 = font(assets, "fonts/Sora.ttf", 400);
        SORA_600 = font(assets, "fonts/Sora.ttf", 600);
        SORA_700 = font(assets, "fonts/Sora.ttf", 700);
        MONO_400 = font(assets, "fonts/JetBrainsMono.ttf", 400);
        MONO_500 = font(assets, "fonts/JetBrainsMono.ttf", 500);
    }

    private static Typeface font(AssetManager assets, String path, int weight) {
        Typeface t = new Typeface.Builder(assets, path)
                .setFontVariationSettings("'wght' " + weight)
                .setWeight(weight)
                .build();
        return t != null ? t : Typeface.create(Typeface.SANS_SERIF, weight >= 600 ? Typeface.BOLD : Typeface.NORMAL);
    }

    static int px(float v) {
        return Math.round(v * S);
    }

    static float pxf(float v) {
        return v * S;
    }

    static int rgba(int r, int g, int b, float a) {
        return Color.argb(Math.round(a * 255), r, g, b);
    }

    static int alpha(int color, float a) {
        return (color & 0x00FFFFFF) | (Math.round(a * 255) << 24);
    }

    static int mix(int from, int to, float t) {
        int a = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t);
        int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t);
        int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t);
        int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t);
        return Color.argb(a, r, g, b);
    }

    /** CSS-style brightness() and saturate() in one filter. */
    static ColorMatrixColorFilter tone(float saturation, float brightness) {
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(saturation);
        ColorMatrix scale = new ColorMatrix();
        scale.setScale(brightness, brightness, brightness, 1f);
        m.postConcat(scale);
        return new ColorMatrixColorFilter(m);
    }

    static TextView text(Context c, Typeface face, float size, int color, float spacingEm) {
        TextView t = new TextView(c);
        t.setTypeface(face);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, pxf(size));
        t.setTextColor(color);
        t.setLetterSpacing(spacingEm);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        return t;
    }

    /** A child placed on the stage at design coordinates. */
    static FrameLayout.LayoutParams at(float left, float top, float width, float height) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(
                width < 0 ? (int) width : px(width), height < 0 ? (int) height : px(height));
        p.leftMargin = px(left);
        p.topMargin = px(top);
        p.gravity = Gravity.TOP | Gravity.START;
        return p;
    }

    static FrameLayout.LayoutParams fromRight(float right, float top) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2);
        p.rightMargin = px(right);
        p.topMargin = px(top);
        p.gravity = Gravity.TOP | Gravity.END;
        return p;
    }

    static void fade(View v, float to, long ms) {
        v.animate().alpha(to).setDuration(ms).setInterpolator(EASE).start();
    }
}
