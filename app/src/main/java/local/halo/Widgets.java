package local.halo;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

/** The small drawn parts of the screen. */
final class Widgets {
    private Widgets() {
    }

    /** The progress ring: how far into the title you are. */
    static final class Gauge extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), value = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private float shown, target = -1;
        private int accent = Ui.HUD;
        private ValueAnimator anim;

        Gauge(Context c) {
            super(c);
            for (Paint p : new Paint[]{track, value}) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Ui.pxf(6));
            }
            value.setStrokeCap(Paint.Cap.ROUND);
            halo.setStyle(Paint.Style.STROKE);
            halo.setStrokeWidth(Ui.pxf(14));
            halo.setStrokeCap(Paint.Cap.ROUND);
            track.setColor(Ui.rgba(214, 228, 255, .1f));
            label.setTypeface(Ui.MONO_500);
            label.setTextSize(Ui.pxf(22));
            label.setColor(Ui.TEXT);
            label.setTextAlign(Paint.Align.CENTER);
        }

        void set(float progress, int accent) {
            if (anim != null && accent == this.accent && Math.abs(progress - target) < 1e-4f) return;
            target = progress;
            this.accent = accent;
            value.setColor(accent);
            halo.setColor(Ui.alpha(accent, .18f));
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(shown, progress);
            anim.setDuration(1000);
            anim.setInterpolator(Ui.EASE);
            anim.addUpdateListener(a -> {
                shown = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            float r = Ui.pxf(48), cx = getWidth() / 2f, cy = getHeight() / 2f;
            oval.set(cx - r, cy - r, cx + r, cy + r);
            c.drawCircle(cx, cy, r, track);
            float sweep = 360 * Math.max(.005f, shown);
            c.drawArc(oval, -90, sweep, false, halo);
            c.drawArc(oval, -90, sweep, false, value);
            Paint.FontMetrics fm = label.getFontMetrics();
            c.drawText(Math.round(shown * 100) + "%", cx, cy - (fm.ascent + fm.descent) / 2, label);
        }
    }

    /** Forty segments, lit up to the progress. */
    static final class Segments extends View {
        private final Paint off = new Paint(Paint.ANTI_ALIAS_FLAG), on = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int lit;

        Segments(Context c) {
            super(c);
            off.setColor(Ui.rgba(214, 228, 255, .09f));
        }

        void set(float progress, int accent) {
            if (lit == Math.round(progress * 40) && on.getColor() == accent) return;
            lit = Math.round(progress * 40);
            on.setColor(accent);
            halo.setColor(Ui.alpha(accent, .22f));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float gap = Ui.pxf(4), w = (getWidth() - gap * 39) / 40f, rad = Ui.pxf(2), top = Ui.pxf(3);
            float bottom = getHeight() - Ui.pxf(3);
            if (lit > 0) {
                r.set(0, 0, (lit - 1) * (w + gap) + w + Ui.pxf(2), getHeight());
                c.drawRoundRect(r, Ui.pxf(4), Ui.pxf(4), halo);
            }
            for (int i = 0; i < 40; i++) {
                r.set(i * (w + gap), top, i * (w + gap) + w, bottom);
                c.drawRoundRect(r, rad, rad, i < lit ? on : off);
            }
        }
    }

    /** The play triangle, or a pulsing amber dot while the server is offline. */
    static final class CtaMark extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tri = new Path();
        private boolean waiting;
        private ObjectAnimator pulse;

        CtaMark(Context c) {
            super(c);
        }

        @Override
        public boolean hasOverlappingRendering() {
            return false;
        }

        void setWaiting(boolean on) {
            waiting = on;
            if (on && pulse == null) {
                pulse = ObjectAnimator.ofFloat(this, ALPHA, 1f, .45f);
                pulse.setDuration(800);
                pulse.setRepeatCount(ValueAnimator.INFINITE);
                pulse.setRepeatMode(ValueAnimator.REVERSE);
                pulse.start();
            } else if (!on && pulse != null) {
                pulse.cancel();
                pulse = null;
                setAlpha(1f);
            }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (waiting) {
                p.setColor(Ui.alpha(Ui.AMBER, .25f));
                c.drawCircle(w / 2, h / 2, Ui.pxf(10), p);
                p.setColor(Ui.AMBER);
                c.drawCircle(w / 2, h / 2, Ui.pxf(5), p);
            } else {
                p.setColor(Ui.TEXT);
                tri.reset();
                tri.moveTo(w / 2 - Ui.pxf(6), h / 2 - Ui.pxf(9));
                tri.lineTo(w / 2 + Ui.pxf(8), h / 2);
                tri.lineTo(w / 2 - Ui.pxf(6), h / 2 + Ui.pxf(9));
                tri.close();
                c.drawPath(tri, p);
            }
        }
    }

    /** One app in the dock. Focused: lifted, brighter, the icon larger and glowing in the app's colour. */
    static final class Capsule extends View {
        final Apps.App app;
        private boolean focused;
        private float lift;   // 0..1
        private ValueAnimator liftAnim;
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint well = new Paint(Paint.ANTI_ALIAS_FLAG), name = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path clip = new Path();
        private final Paint wellGlow = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF glowBox = new RectF();
        private final Paint.FontMetrics metrics = new Paint.FontMetrics();
        private static Bitmap glowShape;

        Capsule(Context c, Apps.App app) {
            super(c);
            this.app = app;
            if (glowShape == null) glowShape = Art.soft(64, 64, 32, 20, 36);
            wellGlow.setColorFilter(new android.graphics.PorterDuffColorFilter(app.accent, android.graphics.PorterDuff.Mode.SRC_IN));
            setOutlineProvider(null);
            name.setTypeface(Ui.SORA_600);
            name.setTextSize(Ui.pxf(20));
            name.setLetterSpacing(.02f);
        }

        void setFocused(boolean on) {
            if (focused == on) return;
            focused = on;
            if (liftAnim != null) liftAnim.cancel();
            liftAnim = ValueAnimator.ofFloat(lift, on ? 1f : 0f);
            liftAnim.setDuration(450);
            liftAnim.setInterpolator(Ui.EASE);
            liftAnim.addUpdateListener(a -> {
                lift = (float) a.getAnimatedValue();
                setTranslationY(-Ui.pxf(6) * lift);
                setScaleX(1f + .05f * lift);
                setScaleY(1f + .05f * lift);
                invalidate();
            });
            liftAnim.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = Ui.pxf(26);
            r.set(0, 0, w, h);
            bg.setColor(Ui.mix(Ui.rgba(4, 6, 12, .55f), Ui.rgba(10, 14, 26, .82f), lift));
            c.drawRoundRect(r, rad, rad, bg);
            // The icon well.
            float ws = Ui.pxf(64), wl = Ui.pxf(14), wt = (h - ws) / 2, wr = Ui.pxf(20);
            r.set(wl, wt, wl + ws, wt + ws);
            well.setColor(Ui.mix(Ui.rgba(214, 228, 255, .06f), Ui.alpha(app.accent, .18f), lift));
            if (lift > 0) {
                wellGlow.setAlpha(Math.round(115 * lift));
                float g = Ui.pxf(32);
                glowBox.set(r.left - g, r.top - g, r.right + g, r.bottom + g);
                c.drawBitmap(glowShape, null, glowBox, wellGlow);
            }
            c.drawRoundRect(r, wr, wr, well);
            Drawable icon = app.icon;
            if (icon != null) {
                float is = Ui.pxf(44) * (1f + .12f * lift), cx = wl + ws / 2, cy = wt + ws / 2;
                r.set(cx - is / 2, cy - is / 2, cx + is / 2, cy + is / 2);
                clip.reset();
                clip.addRoundRect(r, Ui.pxf(11), Ui.pxf(11), Path.Direction.CW);
                c.save();
                c.clipPath(clip);
                icon.setBounds(Math.round(r.left), Math.round(r.top), Math.round(r.right), Math.round(r.bottom));
                icon.draw(c);
                c.restore();
            }
            float tx = wl + ws + Ui.pxf(18);
            name.setColor(Ui.mix(Ui.DIM, Ui.TEXT, lift));
            name.getFontMetrics(metrics);
            c.drawText(app.name, tx, h / 2 - (metrics.ascent + metrics.descent) / 2, name);
        }
    }

    /** A small round button with a gear, top right: Android's Settings. */
    static final class Gear extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path gear = new Path();
        private boolean focused;

        Gear(Context c) {
            super(c);
            ringPaint.setStyle(Paint.Style.STROKE);
            setOutlineProvider(null);
        }

        void setFocused(boolean on) {
            focused = on;
            animate().scaleX(on ? 1.12f : 1f).scaleY(on ? 1.12f : 1f).setDuration(350).setInterpolator(Ui.EASE).start();
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            gear.reset();
            float cx = w / 2f, cy = h / 2f, ro = Ui.pxf(11), ri = Ui.pxf(8.2f);
            int teeth = 8;
            for (int i = 0; i < teeth * 2; i++) {
                double a0 = Math.PI * 2 * i / (teeth * 2) - Math.PI / (teeth * 4), a1 = a0 + Math.PI / (teeth * 2);
                float r = i % 2 == 0 ? ro : ri;
                if (i == 0) gear.moveTo(cx + r * (float) Math.cos(a0), cy + r * (float) Math.sin(a0));
                else gear.lineTo(cx + r * (float) Math.cos(a0), cy + r * (float) Math.sin(a0));
                gear.lineTo(cx + r * (float) Math.cos(a1), cy + r * (float) Math.sin(a1));
            }
            gear.close();
            gear.addCircle(cx, cy, Ui.pxf(4), Path.Direction.CCW);
            gear.setFillType(Path.FillType.EVEN_ODD);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f - Ui.pxf(2);
            p.setStyle(Paint.Style.FILL);
            p.setColor(focused ? Ui.rgba(143, 232, 255, .16f) : Ui.rgba(143, 232, 255, .06f));
            c.drawCircle(w / 2, h / 2, r, p);
            if (focused) {
                ringPaint.setStrokeWidth(Ui.pxf(8));
                ringPaint.setColor(Ui.rgba(143, 232, 255, .2f));
                c.drawCircle(w / 2, h / 2, r, ringPaint);
            }
            ringPaint.setStrokeWidth(Ui.pxf(focused ? 2.5f : 1));
            ringPaint.setColor(focused ? Ui.TEXT : Ui.LINE);
            c.drawCircle(w / 2, h / 2, r, ringPaint);
            p.setColor(focused ? Ui.TEXT : Ui.DIM);
            c.drawPath(gear, p);
        }
    }

    /** Three rings that open outward behind the launch picture. */
    static final class Waves extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator anim;
        private float t;
        private int accent = Ui.HUD;

        Waves(Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, Ui.pxf(1.5f)));
        }

        void start(int accent) {
            this.accent = accent;
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(2000);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setInterpolator(null);
            anim.addUpdateListener(a -> {
                t = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        void stop() {
            if (anim != null) anim.cancel();
        }

        @Override
        protected void onDraw(Canvas c) {
            float base = Math.min(getWidth(), getHeight()) / 2f;
            for (int i = 0; i < 3; i++) {
                float k = (t + i / 3f) % 1f, e = Ui.EASE.getInterpolation(k);
                p.setColor(Ui.alpha(accent, .6f * (1f - e)));
                c.drawCircle(getWidth() / 2f, getHeight() / 2f, base * (.55f + .95f * e), p);
            }
        }
    }
}
