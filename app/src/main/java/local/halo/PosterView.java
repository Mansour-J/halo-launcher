package local.halo;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * One card in the carousel: a poster with its progress line, or an app card.
 *
 * Drawing is kept cheap for the TV's GPU: the glow is a bitmap blurred once (Art.soft), the colour
 * filters are made once, side cards are darkened by a translucent black overlay rather than a new filter per frame,
 * and the view never needs an offscreen buffer for its alpha.
 */
final class PosterView extends View {
    /** Room around the poster for its glow. */
    static final int M = 80;
    static final float RADIUS = 18;

    private static Bitmap glowShape;
    private static final ColorFilter SIDE = Ui.tone(.8f, 1f), OFF_FOCUS = Ui.tone(.35f, .82f), OFF_SIDE = Ui.tone(.1f, .6f);

    private Bitmap poster;
    private int accent = Ui.HUD;
    private float progress;
    private boolean focused, ring, offline;
    private float shade = 1f, shadeTarget = 1f;  // 1: full colour; lower: the cards to the side
    private ValueAnimator shadeAnim;

    private final Paint image = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint glow = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint dark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bar = new Paint(), barGlow = new Paint();
    private final RectF rect = new RectF(), soft = new RectF();
    private final Path clip = new Path();

    PosterView(Context c) {
        super(c);
        if (glowShape == null) glowShape = Art.soft(Art.POSTER_W, Art.POSTER_H, M, RADIUS, 70);
        setOutlineProvider(null);
        stroke.setStyle(Paint.Style.STROKE);
        dark.setColor(0xFF000000);
    }

    /** Overlapping parts are fine to fade one by one: no offscreen buffer for the view's alpha. */
    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }

    void set(Bitmap poster, int accent, float progress) {
        this.poster = poster;
        this.progress = progress;
        setAccent(accent);
        image.setShader(poster == null ? null : shader(poster));
        invalidate();
    }

    private void setAccent(int accent) {
        this.accent = accent;
        glow.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
        barGlow.setColor(Ui.alpha(accent, .35f));
    }

    private BitmapShader shader(Bitmap b) {
        BitmapShader s = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix m = Art.scaleTo(b, Art.POSTER_W, Art.POSTER_H);
        m.postScale(Ui.S, Ui.S);
        m.postTranslate(Ui.pxf(M), Ui.pxf(M));
        s.setLocalMatrix(m);
        return s;
    }

    void setState(boolean focused, boolean ring, boolean offline) {
        if (this.focused == focused && this.ring == ring && this.offline == offline) return;
        this.focused = focused;
        this.ring = ring;
        this.offline = offline;
        invalidate();
    }

    /** Brightness of a side card: 1 for the focused one, lower the further out it sits. */
    void setShade(float target) {
        if (Math.abs(target - shadeTarget) < .001f) return;
        shadeTarget = target;
        if (shadeAnim != null) shadeAnim.cancel();
        shadeAnim = ValueAnimator.ofFloat(shade, target);
        shadeAnim.setDuration(600);
        shadeAnim.setInterpolator(Ui.EASE);
        shadeAnim.addUpdateListener(a -> {
            shade = (float) a.getAnimatedValue();
            invalidate();
        });
        shadeAnim.start();
    }

    private ColorFilter filter() {
        if (offline) return focused ? OFF_FOCUS : OFF_SIDE;
        return focused ? null : SIDE;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float l = Ui.pxf(M), t = Ui.pxf(M), r = l + Ui.pxf(Art.POSTER_W), b = t + Ui.pxf(Art.POSTER_H);
        float radius = Ui.pxf(RADIUS);
        boolean lit = focused && ring;
        if (lit && !offline) {
            soft.set(0, 0, Ui.pxf(Art.POSTER_W + 2 * M), Ui.pxf(Art.POSTER_H + 2 * M));
            glow.setAlpha(150);
            canvas.drawBitmap(glowShape, null, soft, glow);
        }

        rect.set(l, t, r, b);
        ColorFilter f = filter();
        image.setColorFilter(f);
        if (poster != null) canvas.drawRoundRect(rect, radius, radius, image);

        // Progress along the bottom edge, inside the rounded corners.
        if (progress > 0) {
            clip.rewind();
            clip.addRoundRect(rect, radius, radius, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            bar.setColor(Ui.rgba(0, 0, 0, .55f));
            canvas.drawRect(l, b - Ui.pxf(6), r, b, bar);
            float end = l + (r - l) * progress;
            if (!offline) canvas.drawRect(l, b - Ui.pxf(12), end, b, barGlow);
            bar.setColor(offline ? Ui.rgba(214, 228, 255, .45f) : accent);
            canvas.drawRect(l, b - Ui.pxf(6), end, b, bar);
            canvas.restore();
        }

        // Side cards darken toward the edges.
        if (shade < .999f) {
            dark.setAlpha(Math.round(255 * (1f - shade)));
            canvas.drawRoundRect(rect, radius, radius, dark);
        }

        if (lit) {
            stroke.setStrokeWidth(Ui.pxf(3));
            stroke.setColor(offline ? Ui.rgba(214, 228, 255, .5f) : Ui.rgba(255, 255, 255, .92f));
            float inset = Ui.pxf(1.5f);
            rect.inset(-inset, -inset);
            canvas.drawRoundRect(rect, radius + inset, radius + inset, stroke);
        }

    }

    static int width() {
        return Art.POSTER_W + 2 * M;
    }

    static int height() {
        return Art.POSTER_H + 2 * M;
    }
}
