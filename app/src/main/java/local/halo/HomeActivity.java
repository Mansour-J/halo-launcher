package local.halo;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Halo's home screen: Plex's Continue Watching as a 3D carousel with the focused title's details beside it, and the
 * four apps in a dock below. While the feed's computer or Plex is off it shows the last saved list, greyed; with no saved list at
 * all, the apps take the carousel's place.
 */
public class HomeActivity extends Activity implements Feed.Listener {
    /** True while Home is on screen: HomeKeyService stops sending the stock home back once it is. */
    static boolean inFront;

    private static final String PLEX = "com.plexapp.android";
    private static final long REFRESH_MS = 3 * 60_000L, RETRY_MS = 30_000L, LAUNCH_DELAY_MS = 420L;

    private enum Mode { NONE, POSTERS, APPS }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Feed feed;
    private Deck deck;
    private Feed.Link link = Feed.Link.CONNECTING;
    private List<Apps.App> apps = new ArrayList<>();
    private Mode mode = Mode.NONE;
    /** -1 the gear, 0 the carousel, 1 the dock. */
    private int row;
    private int col0, col1;
    private int infoShown = -1;
    private Mode infoMode = Mode.NONE;
    private boolean launching;

    private Atmosphere atmosphere;
    private FrameLayout ring;
    private final List<PosterView> cards = new ArrayList<>();
    private Widgets.Gear gear;
    private TextView clock, date, toast;
    private LinearLayout info, epRow, chips, telemetry, cta;
    private TextView idx, title, epCode, epTitle, summary, remain, ctaLabel, ctaSmall;
    private Widgets.Gauge gauge;
    private Widgets.Segments segments;
    private Widgets.CtaMark ctaMark;
    private LinearLayout dock;
    private final List<Widgets.Capsule> capsules = new ArrayList<>();
    private FrameLayout launch;
    private Widgets.Waves waves;
    private ImageView launchThumb;
    private TextView launchKicker, launchTitle;

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        feed = new Feed(this);
        setContentView(build());
        // The atmosphere paints the whole screen: the window's own background would only be drawn underneath it.
        getWindow().setBackgroundDrawable(null);
        apps = Apps.load(this);
        for (Apps.App app : apps) {
            Widgets.Capsule c = new Widgets.Capsule(this, app);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.px(250), Ui.px(92));
            if (!capsules.isEmpty()) p.leftMargin = Ui.px(22);
            dock.addView(c, p);
            capsules.add(c);
        }
        feed.loadSaved(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        inFront = true;
        hideLaunch();
        handler.post(tick);
        refreshNow();
    }

    @Override
    protected void onPause() {
        super.onPause();
        inFront = false;
        handler.removeCallbacks(tick);
        handler.removeCallbacks(refresh);
    }

    @Override
    protected void onStop() {
        super.onStop();
        hideLaunch();
    }

    /** Home pressed while Home is up (or opened again): back to the first title. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        hideLaunch();
        row = 0;
        col0 = 0;
        if (mode != Mode.NONE) render(true);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        // Home has nothing behind it; Back only moves focus up to the carousel.
        if (row != 0) {
            row = 0;
            render(false);
        }
    }

    private final Runnable refresh = this::refreshNow;

    private void refreshNow() {
        handler.removeCallbacks(refresh);
        feed.refresh(this);
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            // Hours and minutes only: the screen is redrawn once a minute, on the minute.
            Date now = new Date();
            clock.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(now));
            date.setText(new SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault()).format(now).toUpperCase(Locale.getDefault()));
            handler.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000);
        }
    };

    // ---------------------------------------------------------------- data

    @Override
    public void onDeck(Deck fresh, Feed.Link state) {
        if (state == Feed.Link.CONNECTING) {
            // The saved copy at start, shown in colour until the feed answers.
            if (fresh != null && !fresh.items.isEmpty()) showDeck(fresh);
            else if (mode == Mode.NONE) showApps();
            linkChanged();
            return;
        }
        link = state;
        if (fresh != null && !fresh.items.isEmpty()) showDeck(fresh);
        else showApps();
        linkChanged();
        handler.removeCallbacks(refresh);
        if (inFront) handler.postDelayed(refresh, link == Feed.Link.LIVE ? REFRESH_MS : RETRY_MS);
    }

    private boolean offline() {
        return link == Feed.Link.FEED_DOWN || link == Feed.Link.PLEX_DOWN;
    }

    private void showDeck(Deck fresh) {
        if (mode == Mode.POSTERS && fresh.sameAs(deck)) {
            deck = fresh.savedAt != deck.savedAt ? keepArt(fresh, deck) : deck;
            render(false);
            return;
        }
        String focusedId = mode == Mode.POSTERS && deck != null && col0 < deck.items.size() ? deck.items.get(col0).id : null;
        deck = fresh;
        mode = Mode.POSTERS;
        col0 = 0;
        for (int i = 0; focusedId != null && i < deck.items.size(); i++) {
            if (deck.items.get(i).id.equals(focusedId)) col0 = i;
        }
        List<Bitmap> art = new ArrayList<>();
        for (Deck.Item it : deck.items) art.add(it.posterBitmap);
        List<Integer> accents = new ArrayList<>();
        List<Float> progress = new ArrayList<>();
        for (Deck.Item it : deck.items) {
            accents.add(it.accent);
            progress.add(it.progress());
        }
        setCards(art, accents, progress);
        infoShown = -1;
        if (row == 1 && capsules.isEmpty()) row = 0;
        render(true);
    }

    /** A fresh copy of the same list: keep the artwork already decoded. */
    private static Deck keepArt(Deck fresh, Deck old) {
        for (int i = 0; i < fresh.items.size(); i++) {
            Deck.Item n = fresh.items.get(i), o = old.items.get(i);
            n.posterBitmap = o.posterBitmap;
            n.wash = o.wash;
            n.accent = o.accent;
        }
        return fresh;
    }

    private void showApps() {
        if (mode == Mode.APPS) {
            render(false);
            return;
        }
        mode = Mode.APPS;
        deck = null;
        col0 = 0;
        row = 0;
        List<Bitmap> art = new ArrayList<>();
        List<Integer> accents = new ArrayList<>();
        List<Float> progress = new ArrayList<>();
        for (Apps.App a : apps) {
            art.add(a.card);
            accents.add(a.accent);
            progress.add(0f);
        }
        setCards(art, accents, progress);
        infoShown = -1;
        render(true);
    }

    private void setCards(List<Bitmap> art, List<Integer> accents, List<Float> progress) {
        for (PosterView v : cards) ring.removeView(v);
        cards.clear();
        for (int i = 0; i < art.size(); i++) {
            PosterView v = new PosterView(this);
            v.set(art.get(i), accents.get(i), progress.get(i));
            v.setPivotX(Ui.pxf(PosterView.M + Art.POSTER_W / 2f));
            v.setPivotY(Ui.pxf(PosterView.M + Art.POSTER_H / 2f));
            v.setCameraDistance(Ui.pxf(1700) * 4f);
            v.setAlpha(0f);
            ring.addView(v, Ui.at(400 - PosterView.M, 70 - PosterView.M, PosterView.width(), PosterView.height()));
            cards.add(v);
        }
    }

    // ---------------------------------------------------------------- drawing state

    private void render(boolean jump) {
        int n = cards.size();
        if (n == 0) return;
        col0 = Math.max(0, Math.min(n - 1, col0));
        col1 = Math.max(0, Math.min(capsules.size() - 1, col1));
        boolean off = offline();
        boolean dockShown = mode == Mode.POSTERS && !capsules.isEmpty();
        if (row == 1 && !dockShown) row = 0;

        for (int i = 0; i < n; i++) {
            PosterView v = cards.get(i);
            int d = i - col0, a = Math.abs(d), s = Integer.signum(d);
            float x = d == 0 ? 0 : s * (200 + (a - 1) * 150);
            float z = -a * 190f, f = 1700f / (1700f - z);
            float scale = (d == 0 ? 1.05f : 1f) * f;
            float alpha = a > 3 ? 0f : 1f - a * .16f;
            v.setTranslationZ(50 - a);
            if (alpha > 0) v.setVisibility(View.VISIBLE);
            android.view.ViewPropertyAnimator anim = v.animate().translationX(Ui.pxf(x) * f).scaleX(scale).scaleY(scale)
                    .rotationY(-s * Math.min(a, 1) * 38f).alpha(alpha)
                    .setDuration(jump && v.getAlpha() == 0f ? 500 : 650).setInterpolator(Ui.EASE);
            // Cards out of sight are not drawn at all.
            if (alpha == 0) anim.withEndAction(() -> v.setVisibility(View.INVISIBLE));
            anim.start();
            // Darkened, not faded, while the dock has focus: faded cards would show the ones behind them.
            v.setShade((d == 0 ? 1f : Math.max(.3f, .75f - a * .1f)) * (row == 1 ? .45f : 1f));
            v.setState(d == 0, row == 0, off && mode == Mode.POSTERS);
        }
        fadeInfo(row == 1 ? .45f : 1f, 450);

        dock.setVisibility(dockShown ? View.VISIBLE : View.GONE);
        dock.animate().translationY(row == 1 ? -Ui.pxf(10) : 0).setDuration(500).setInterpolator(Ui.EASE).start();
        for (int i = 0; i < capsules.size(); i++) capsules.get(i).setFocused(row == 1 && i == col1);
        gear.setFocused(row == -1);

        if (infoShown != col0 || infoMode != mode || jump) showInfo();
        else fillInfo();
    }

    private int accent() {
        if (offline() && mode == Mode.POSTERS) return Ui.OFFLINE_ACCENT;
        if (mode == Mode.POSTERS && deck != null && col0 < deck.items.size()) return deck.items.get(col0).accent;
        if (mode == Mode.APPS && col0 < apps.size()) return apps.get(col0).accent;
        return Ui.HUD;
    }

    /** The details panel slides out and back in with the newly focused card's details. */
    private void showInfo() {
        infoShown = col0;
        infoMode = mode;
        if (mode == Mode.POSTERS && deck != null) {
            Deck.Item it = deck.items.get(col0);
            atmosphere.setOffline(offline(), it.accent);
            atmosphere.show(it.wash, it.accent);
        } else if (mode == Mode.APPS && col0 < apps.size()) {
            Apps.App a = apps.get(col0);
            atmosphere.setOffline(false, a.accent);
            atmosphere.show(appWash(a), a.accent);
        }
        // The new details at once, sliding in: fast presses never leave the panel blank.
        fillInfo();
        float target = row == 1 ? .45f : 1f;
        info.animate().cancel();
        info.setAlpha(Math.min(info.getAlpha(), target * .3f));
        info.setTranslationX(Ui.pxf(14));
        fadeInfo(target, 380);
    }

    /** Fades the panel through a GPU layer, drawn once rather than every frame; kept while it stays dimmed. */
    private void fadeInfo(float to, long ms) {
        if (info.getLayerType() != View.LAYER_TYPE_HARDWARE) info.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        info.animate().alpha(to).translationX(0).setDuration(ms).setInterpolator(Ui.EASE).withEndAction(() -> {
            if (info.getAlpha() >= .999f) info.setLayerType(View.LAYER_TYPE_NONE, null);
        }).start();
    }

    private final java.util.Map<String, Bitmap> appWashes = new java.util.HashMap<>();

    private Bitmap appWash(Apps.App a) {
        Bitmap w = appWashes.get(a.pkg);
        if (w == null && a.card != null) {
            w = Art.wash(a.card);
            appWashes.put(a.pkg, w);
        }
        return w;
    }

    private void fillInfo() {
        int acc = accent();
        boolean off = offline();
        atmosphere.setOffline(off && mode == Mode.POSTERS, acc);
        if (mode == Mode.POSTERS && deck != null && col0 < deck.items.size()) {
            Deck.Item it = deck.items.get(col0);
            idx.setText(index(off ? "SAVED" : "RESUME", col0, deck.items.size()));
            title.setText(it.title);
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.pxf(it.title.length() > 20 ? 58 : 74));
            title.setLineHeight(Ui.px(it.title.length() > 20 ? 60 : 76));
            epRow.setVisibility(it.isEpisode() ? View.VISIBLE : View.GONE);
            if (it.isEpisode()) {
                epCode.setText(String.format(Locale.US, "S%02d·E%02d", it.season, it.episode));
                epCode.setTextColor(acc);
                epTitle.setText(it.episodeTitle);
            }
            List<String> tags = new ArrayList<>();
            tags.add(it.isEpisode() ? "SERIES" : it.year > 0 ? String.valueOf(it.year) : "FILM");
            for (String g : it.genres) tags.add(g);
            if (!it.rating.isEmpty()) tags.add(it.rating);
            setChips(tags);
            summary.setText(it.summary);
            summary.setVisibility(it.summary.isEmpty() ? View.GONE : View.VISIBLE);
            telemetry.setVisibility(View.VISIBLE);
            gauge.set(it.progress(), acc);
            SpannableStringBuilder r = new SpannableStringBuilder(clockText(it.duration - it.offset));
            int s = r.length();
            r.append("  /  ").append(clockText(it.duration));
            r.setSpan(new AbsoluteSizeSpan(Ui.px(16)), s, r.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            r.setSpan(new ForegroundColorSpan(Ui.FAINT), s, r.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            remain.setText(r);
            segments.set(it.progress(), acc);
            ctaMark.setWaiting(off);
            ctaLabel.setText(off ? (link == Feed.Link.PLEX_DOWN ? "Plex offline" : "Server offline") : "Resume");
            ctaSmall.setText((off ? "STOPPED AT " : "FROM ") + clockText(it.offset));
            ctaSmall.setVisibility(View.VISIBLE);
            setCta(off ? Ui.AMBER : acc, off ? .08f : .14f);
        } else if (mode == Mode.APPS && col0 < apps.size()) {
            Apps.App a = apps.get(col0);
            idx.setText(index("APPS", col0, apps.size()));
            title.setText(a.name);
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.pxf(74));
            title.setLineHeight(Ui.px(76));
            epRow.setVisibility(View.GONE);
            setChips(new ArrayList<>());
            summary.setVisibility(View.VISIBLE);
            summary.setText(offline()
                    ? "Continue Watching shows up here once your Plex server can be reached. Until then, everything starts from the apps."
                    : "Nothing to resume right now. Start something in Plex and it shows up here.");
            telemetry.setVisibility(View.GONE);
            ctaMark.setWaiting(false);
            ctaLabel.setText("Open");
            ctaSmall.setVisibility(View.GONE);
            setCta(a.accent, .14f);
        }
    }

    private static CharSequence index(String word, int i, int n) {
        SpannableStringBuilder b = new SpannableStringBuilder(String.format(Locale.US, "%s %02d", word, i + 1));
        int s = b.length();
        b.append(String.format(Locale.US, "  /  %02d", n));
        b.setSpan(new ForegroundColorSpan(Ui.FAINT), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    static String clockText(long ms) {
        long s = Math.max(0, ms / 1000), h = s / 3600, m = s % 3600 / 60, x = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, x) : String.format(Locale.US, "%02d:%02d", m, x);
    }

    /** The tag chips: made once and reused, only their text changes. */
    private void setChips(List<String> tags) {
        chips.setVisibility(tags.isEmpty() ? View.GONE : View.VISIBLE);
        while (chips.getChildCount() < tags.size()) {
            TextView t = Ui.text(this, Ui.MONO_400, 14, Ui.DIM, .12f);
            t.setPadding(Ui.px(14), Ui.px(7), Ui.px(14), Ui.px(7));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Ui.pxf(8));
            bg.setColor(Ui.rgba(214, 228, 255, .05f));
            bg.setStroke(Math.max(1, Ui.px(1)), Ui.rgba(214, 228, 255, .12f));
            t.setBackground(bg);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            if (chips.getChildCount() > 0) p.leftMargin = Ui.px(10);
            chips.addView(t, p);
        }
        for (int i = 0; i < chips.getChildCount(); i++) {
            TextView t = (TextView) chips.getChildAt(i);
            boolean used = i < tags.size();
            if (used) t.setText(tags.get(i).toUpperCase(Locale.getDefault()));
            t.setVisibility(used ? View.VISIBLE : View.GONE);
        }
    }

    private void setCta(int color, float fill) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.pxf(40));
        bg.setColor(Ui.alpha(color, fill));
        bg.setStroke(Math.max(1, Ui.px(1)), Ui.alpha(color, .45f));
        cta.setBackground(bg);
    }

    private void linkChanged() {
        if (!offline()) hideToast.run();
        if (mode != Mode.NONE) render(false);
    }

    // ---------------------------------------------------------------- keys

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        boolean ours = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN || isSelect(code);
        if (!ours) return super.dispatchKeyEvent(e);
        if (e.getAction() != KeyEvent.ACTION_DOWN || launching || mode == Mode.NONE) return true;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                move(-1);
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                move(1);
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (row > -1) {
                    row--;
                    render(false);
                }
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (row < (mode == Mode.POSTERS && !capsules.isEmpty() ? 1 : 0)) {
                    row++;
                    render(false);
                }
                break;
            default:
                if (e.getRepeatCount() == 0) select();
        }
        return true;
    }

    private static boolean isSelect(int code) {
        return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A;
    }

    private void move(int by) {
        if (row == 0 && col0 + by >= 0 && col0 + by < cards.size()) {
            col0 += by;
            render(false);
        } else if (row == 1 && col1 + by >= 0 && col1 + by < capsules.size()) {
            col1 += by;
            render(false);
        }
    }

    private void select() {
        if (row == -1) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (ActivityNotFoundException e) {
                say("Settings can't be opened on this TV.");
            }
        } else if (row == 1) {
            openApp(apps.get(col1));
        } else if (mode == Mode.APPS) {
            openApp(apps.get(col0));
        } else if (deck != null) {
            Deck.Item it = deck.items.get(col0);
            if (offline()) {
                String server = deck.server.isEmpty() ? "your Plex server" : deck.server;
                say(link == Feed.Link.PLEX_DOWN
                        ? "Plex isn't running on " + server + ", so this can't play yet. Your other apps still work."
                        : Character.toUpperCase(server.charAt(0)) + server.substring(1)
                        + " is offline, so Plex can't play this yet. Your other apps still work.");
                return;
            }
            if (!it.open.startsWith("plex://")) {
                say("This title has no Plex link, so it can't be resumed from here.");
                return;
            }
            showLaunch(it.posterBitmap, null, it.accent, "RESUMING  ·  " + clockText(it.offset), it.title);
            handler.postDelayed(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(it.open)).setPackage(PLEX)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    HomeKeyService.watchPlexResume();
                } catch (ActivityNotFoundException | SecurityException e) {
                    hideLaunch();
                    say("Plex isn't installed on this TV.");
                }
            }, LAUNCH_DELAY_MS);
        }
    }

    private void openApp(Apps.App app) {
        showLaunch(null, app, app.accent, "LAUNCHING", app.name);
        handler.postDelayed(() -> {
            if (!Apps.launch(this, app.pkg)) {
                hideLaunch();
                say(app.name + " can't be opened.");
            }
        }, LAUNCH_DELAY_MS);
    }

    // ---------------------------------------------------------------- overlays

    private final Runnable hideToast = () -> toast.animate().alpha(0f).translationY(-Ui.pxf(10)).setDuration(350).start();

    private void say(String message) {
        toast.setText(message);
        toast.animate().cancel();
        toast.animate().alpha(1f).translationY(0).setDuration(450).setInterpolator(Ui.EASE).start();
        handler.removeCallbacks(hideToast);
        handler.postDelayed(hideToast, 3600);
    }

    private void showLaunch(Bitmap poster, Apps.App app, int accent, String kicker, String name) {
        launching = true;
        ViewGroup.LayoutParams p = launchThumb.getLayoutParams();
        if (poster != null) {
            p.width = Ui.px(200);
            p.height = Ui.px(300);
            launchThumb.setImageBitmap(poster);
            launchThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            launchThumb.setBackground(null);
            launchThumb.setPadding(0, 0, 0, 0);
        } else if (app != null) {
            p.width = Ui.px(180);
            p.height = Ui.px(180);
            launchThumb.setImageDrawable(app.icon);
            launchThumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Ui.pxf(50));
            bg.setColor(Ui.alpha(accent, .16f));
            bg.setStroke(Math.max(1, Ui.px(1)), Ui.alpha(accent, .5f));
            launchThumb.setBackground(bg);
            launchThumb.setPadding(Ui.px(38), Ui.px(38), Ui.px(38), Ui.px(38));
        }
        launchThumb.setLayoutParams(p);
        launchKicker.setText(kicker);
        launchKicker.setTextColor(accent);
        launchTitle.setText(name);
        waves.start(accent);
        launch.setVisibility(View.VISIBLE);
        launch.setAlpha(0f);
        launchThumb.setScaleX(.9f);
        launchThumb.setScaleY(.9f);
        launch.animate().alpha(1f).setDuration(300).setInterpolator(Ui.EASE).start();
        launchThumb.animate().scaleX(1f).scaleY(1f).setDuration(600).setInterpolator(Ui.EASE).start();
    }

    private void hideLaunch() {
        launching = false;
        if (launch == null || launch.getVisibility() != View.VISIBLE) return;
        waves.stop();
        launch.animate().cancel();
        launch.setVisibility(View.GONE);
    }

    // ---------------------------------------------------------------- layout

    private View build() {
        FrameLayout stage = new FrameLayout(this);
        stage.setClipChildren(false);
        atmosphere = new Atmosphere(this);
        stage.addView(atmosphere, new FrameLayout.LayoutParams(-1, -1));

        // Top bar, on the right: settings and the clock.

        LinearLayout right = new LinearLayout(this);
        right.setGravity(Gravity.CENTER_VERTICAL);
        gear = new Widgets.Gear(this);
        right.addView(gear, new LinearLayout.LayoutParams(Ui.px(46), Ui.px(46)));
        LinearLayout time = new LinearLayout(this);
        time.setOrientation(LinearLayout.VERTICAL);
        time.setGravity(Gravity.END);
        clock = Ui.text(this, Ui.SORA_300, 44, Ui.TEXT, .02f);
        clock.setFontFeatureSettings("tnum");
        clock.setGravity(Gravity.END);
        // A fixed size: the time changes every second, and a fixed TextView redraws without a layout pass.
        time.addView(clock, new LinearLayout.LayoutParams(Ui.px(172), Ui.px(58)));
        date = Ui.text(this, Ui.MONO_400, 12, Ui.FAINT, .28f);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-2, -2);
        dp.topMargin = Ui.px(6);
        time.addView(date, dp);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = Ui.px(28);
        right.addView(time, tp);
        stage.addView(right, Ui.fromRight(80, 46));


        ring = new FrameLayout(this);
        ring.setClipChildren(false);
        stage.addView(ring, Ui.at(0, 160, 1120, 620));

        stage.addView(buildInfo(), Ui.at(1140, 230, 700, -2));

        dock = new LinearLayout(this);
        dock.setPadding(Ui.px(18), Ui.px(18), Ui.px(18), Ui.px(18));
        dock.setClipChildren(false);
        dock.setClipToPadding(false);
        GradientDrawable dockBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Ui.rgba(214, 228, 255, .07f), Ui.rgba(214, 228, 255, .025f)});
        dockBg.setCornerRadius(Ui.pxf(40));
        dockBg.setStroke(Math.max(1, Ui.px(1)), Ui.rgba(214, 228, 255, .1f));
        dock.setBackground(dockBg);
        FrameLayout.LayoutParams dk = new FrameLayout.LayoutParams(-2, Ui.px(128), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dk.bottomMargin = Ui.px(58);
        stage.addView(dock, dk);

        toast = Ui.text(this, Ui.SORA_400, 18, Ui.TEXT, 0f);
        toast.setPadding(Ui.px(26), Ui.px(14), Ui.px(26), Ui.px(14));
        toast.setCompoundDrawablePadding(Ui.px(14));
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(Ui.AMBER);
        dot.setSize(Ui.px(9), Ui.px(9));
        toast.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null);
        GradientDrawable toastBg = new GradientDrawable();
        toastBg.setCornerRadius(Ui.pxf(30));
        toastBg.setColor(Ui.rgba(22, 17, 8, .92f));
        toastBg.setStroke(Math.max(1, Ui.px(1)), Ui.rgba(255, 181, 71, .45f));
        toast.setBackground(toastBg);
        toast.setAlpha(0f);
        toast.setTranslationY(-Ui.pxf(10));
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        tl.topMargin = Ui.px(60);
        stage.addView(toast, tl);

        stage.addView(buildLaunch(), new FrameLayout.LayoutParams(-1, -1));
        return stage;
    }

    private View buildInfo() {
        info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        idx = Ui.text(this, Ui.MONO_400, 14, Ui.HUD, .3f);
        info.addView(idx);

        title = Ui.text(this, Ui.SORA_700, 74, Ui.TEXT, -.02f);
        title.setSingleLine(false);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLineHeight(Ui.px(76));
        info.addView(title, margins(-1, 18));

        epRow = new LinearLayout(this);
        epRow.setBaselineAligned(true);
        epCode = Ui.text(this, Ui.MONO_500, 18, Ui.HUD, .1f);
        epRow.addView(epCode);
        epTitle = Ui.text(this, Ui.SORA_300, 30, Ui.rgba(234, 242, 255, .85f), 0f);
        epTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams et = new LinearLayout.LayoutParams(-2, -2);
        et.leftMargin = Ui.px(14);
        epRow.addView(epTitle, et);
        info.addView(epRow, margins(-1, 14));

        chips = new LinearLayout(this);
        info.addView(chips, margins(-1, 24));

        summary = Ui.text(this, Ui.SORA_300, 19, Ui.DIM, 0f);
        summary.setSingleLine(false);
        summary.setMaxLines(3);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        summary.setLineHeight(Ui.px(30));
        info.addView(summary, margins(-1, 22));

        telemetry = new LinearLayout(this);
        telemetry.setGravity(Gravity.CENTER_VERTICAL);
        gauge = new Widgets.Gauge(this);
        telemetry.addView(gauge, new LinearLayout.LayoutParams(Ui.px(112), Ui.px(112)));
        LinearLayout readout = new LinearLayout(this);
        readout.setOrientation(LinearLayout.VERTICAL);
        TextView k = Ui.text(this, Ui.MONO_400, 12, Ui.FAINT, .3f);
        k.setText("REMAINING");
        readout.addView(k);
        remain = Ui.text(this, Ui.MONO_400, 26, Ui.TEXT, .04f);
        readout.addView(remain, margins(-2, 6));
        segments = new Widgets.Segments(this);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, Ui.px(14));
        sp.topMargin = Ui.px(11);
        readout.addView(segments, sp);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, -2, 1f);
        rp.leftMargin = Ui.px(30);
        telemetry.addView(readout, rp);
        info.addView(telemetry, margins(-1, 30));

        cta = new LinearLayout(this);
        cta.setGravity(Gravity.CENTER_VERTICAL);
        cta.setPadding(Ui.px(18), Ui.px(14), Ui.px(26), Ui.px(14));
        ctaMark = new Widgets.CtaMark(this);
        cta.addView(ctaMark, new LinearLayout.LayoutParams(Ui.px(22), Ui.px(22)));
        ctaLabel = Ui.text(this, Ui.SORA_600, 18, Ui.TEXT, .06f);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
        cl.leftMargin = Ui.px(12);
        cta.addView(ctaLabel, cl);
        ctaSmall = Ui.text(this, Ui.MONO_400, 14, Ui.DIM, .14f);
        LinearLayout.LayoutParams cs = new LinearLayout.LayoutParams(-2, -2);
        cs.leftMargin = Ui.px(12);
        cta.addView(ctaSmall, cs);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
        cp.topMargin = Ui.px(30);
        info.addView(cta, cp);
        return info;
    }

    private static LinearLayout.LayoutParams margins(int width, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, -2);
        p.topMargin = Ui.px(top);
        return p;
    }

    private View buildLaunch() {
        launch = new FrameLayout(this);
        launch.setBackgroundColor(Ui.rgba(4, 6, 12, .9f));
        launch.setVisibility(View.GONE);
        launch.setClickable(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout core = new FrameLayout(this);
        waves = new Widgets.Waves(this);
        core.addView(waves, new FrameLayout.LayoutParams(-1, -1));
        launchThumb = new ImageView(this);
        launchThumb.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                        view.getWidth() == view.getHeight() ? Ui.pxf(50) : Ui.pxf(16));
            }
        });
        launchThumb.setClipToOutline(true);
        core.addView(launchThumb, new FrameLayout.LayoutParams(Ui.px(200), Ui.px(300), Gravity.CENTER));
        col.addView(core, new LinearLayout.LayoutParams(Ui.px(340), Ui.px(340)));
        launchKicker = Ui.text(this, Ui.MONO_400, 14, Ui.HUD, .4f);
        col.addView(launchKicker, margins(-2, 30));
        launchTitle = Ui.text(this, Ui.SORA_600, 52, Ui.TEXT, 0f);
        col.addView(launchTitle, margins(-2, 12));
        launch.addView(col, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        return launch;
    }
}
