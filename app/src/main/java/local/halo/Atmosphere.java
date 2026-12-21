package local.halo;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;


/**
 * Everything behind the content, all of it still: the focused title's blurred artwork and two soft colour fields.
 *
 * Kept cheap for the TV's GPU: nothing here needs an offscreen buffer (each faded view draws its alpha straight
 * through), the colour filters are made once, and the moving parts move as view properties, not redraws.
 */
final class Atmosphere extends FrameLayout {
    private static final android.graphics.ColorFilter LIVE = Ui.tone(1.3f, .42f), GREY = Ui.tone(.15f, .32f);

    private final ImageView[] wash = new ImageView[2];
    private int front;
    private final View auroraA, auroraB;
    private final GradientDrawable fieldA = new GradientDrawable(), fieldB = new GradientDrawable();
    private int accent = Ui.HUD;
    private ValueAnimator colorShift;
    private boolean offline;

    /** The soft layers, drawn together at a quarter of the screen's resolution. */
    private final FrameLayout soft;
    /** 1/LOW_RES of the screen in each direction: the soft layers have no detail to lose. */
    private static final int LOW_RES = 4;

    /**
     * The artwork wash, the colour fields and the vignette are smooth gradients, and each one drawn full screen
     * is a full-screen fill for the GPU: together they halved the frame rate on the Streamer. So they are drawn into
     * one GPU layer at a quarter of the resolution (1/16 of the pixels) and that layer is scaled up once.
     */
    Atmosphere(Context c) {
        super(c);
        setClipChildren(false);
        FrameLayout low = new FrameLayout(c);
        low.setPivotX(0);
        low.setPivotY(0);
        low.setScaleX(LOW_RES);
        low.setScaleY(LOW_RES);
        low.setLayerType(LAYER_TYPE_HARDWARE, null);
        addView(low, new LayoutParams(Ui.px(1920) / LOW_RES, Ui.px(1080) / LOW_RES));
        soft = new FrameLayout(c);
        soft.setBackgroundColor(Ui.VOID);
        soft.setClipChildren(false);
        soft.setPivotX(0);
        soft.setPivotY(0);
        soft.setScaleX(1f / LOW_RES);
        soft.setScaleY(1f / LOW_RES);
        low.addView(soft, new LayoutParams(Ui.px(1920), Ui.px(1080)));
        for (int i = 0; i < 2; i++) {
            ImageView v = new ImageView(c);
            v.setScaleType(ImageView.ScaleType.FIT_XY);
            v.setAlpha(0f);
            soft.addView(v, Ui.at(-80, -80, 1920 + 160, 1080 + 160));
            wash[i] = v;
        }
        for (GradientDrawable g : new GradientDrawable[]{fieldA, fieldB}) {
            g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
            g.setGradientRadius(Ui.pxf(620));
        }
        auroraA = new Plain(c);
        auroraA.setBackground(fieldA);
        auroraA.setAlpha(.5f);
        // Square, and larger than the gradient's circle, so a field fades out completely before its edge.
        soft.addView(auroraA, Ui.at(-300, -560, 1400, 1400));
        auroraB = new Plain(c);
        auroraB.setBackground(fieldB);
        auroraB.setAlpha(.32f);
        soft.addView(auroraB, Ui.at(940, 400, 1400, 1400));
        paintFields(accent);
        soft.addView(new Vignette(c), Ui.at(0, 0, 1920, 1080));
    }

    /** A view whose alpha is drawn straight through, with no offscreen buffer. */
    private static class Plain extends View {
        Plain(Context c) {
            super(c);
        }

        @Override
        public boolean hasOverlappingRendering() {
            return false;
        }
    }

    /** The focused title's backdrop and colour; a null wash leaves the last one up. */
    void show(Bitmap art, int color) {
        if (art != null) {
            ImageView next = wash[1 - front], old = wash[front];
            BitmapDrawable d = new BitmapDrawable(getResources(), art);
            d.setFilterBitmap(true);
            next.setImageDrawable(d);
            next.setColorFilter(offline ? GREY : LIVE);
            next.animate().cancel();
            old.animate().cancel();
            next.animate().alpha(1f).setDuration(1200).setInterpolator(Ui.EASE).start();
            old.animate().alpha(0f).setDuration(1200).setInterpolator(Ui.EASE).start();
            front = 1 - front;
        }
        shiftTo(offline ? Ui.OFFLINE_ACCENT : color);
    }

    void setOffline(boolean on, int color) {
        if (offline == on) return;
        offline = on;
        for (ImageView v : wash) v.setColorFilter(on ? GREY : LIVE);
        Ui.fade(auroraA, on ? .12f : .5f, 900);
        Ui.fade(auroraB, on ? .12f : .32f, 900);
        shiftTo(on ? Ui.OFFLINE_ACCENT : color);
    }

    private void shiftTo(int color) {
        if (colorShift != null) colorShift.cancel();
        int from = accent;
        colorShift = ValueAnimator.ofFloat(0f, 1f);
        colorShift.setDuration(1400);
        colorShift.setInterpolator(Ui.EASE);
        colorShift.addUpdateListener(x -> paintFields(Ui.mix(from, color, (float) x.getAnimatedValue())));
        colorShift.start();
        accent = color;
    }

    private void paintFields(int c) {
        fieldA.setColors(new int[]{Ui.alpha(c, .9f), Ui.alpha(c, 0f)});
        fieldB.setColors(new int[]{Ui.alpha(c, .8f), Ui.rgba(143, 232, 255, .2f), Ui.alpha(c, 0f)});
    }

    /** Darkens the edges so the content stays readable over any artwork. */
    private static final class Vignette extends View {
        private final Paint paint = new Paint();

        Vignette(Context c) {
            super(c);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            float r = 1400f * Ui.S;
            RadialGradient g = new RadialGradient(0, 0, r,
                    new int[]{0x00000000, Ui.rgba(4, 6, 12, .55f), Ui.rgba(4, 6, 12, .94f)},
                    new float[]{0f, .6f, 1f}, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            m.setScale(1f, 900f / 1400f);
            m.postTranslate(w / 2f, h * .42f);
            g.setLocalMatrix(m);
            paint.setShader(g);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        }
    }
}
