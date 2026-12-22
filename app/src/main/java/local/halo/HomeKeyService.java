package local.halo;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Halo's remote helper, an accessibility service, ported from the cleanyourtv launcher's HomeKeyService with only what
 * this TV uses (its config there: home_long_press_home, stock_home_redirect, app_keys, volume_pauses_filter).
 *
 * Google's launcher (launcherx) stays enabled because voice search asks it which account is in use, so Android
 * still treats it as Home. This helper:
 *  - takes the Home button and opens Halo instead, on release, held or not;
 *  - opens an app for the remote's app buttons (app_keys in config.xml);
 *  - sends launcherx's home screen back to Halo when it comes up anyway (at boot, after waking, from Back), except
 *    for a few seconds after voice search, which shows its results there. Waking, launcherx first shows its boot-mode
 *    screen, which would otherwise pass for voice search;
 *  - stops filtering keys for 4 s after each volume change, so a held volume key keeps repeating;
 *  - presses Retry when Plex, started cold by Halo's Resume, says "Can't Reach Server" before it has found the server.
 *    It reads Plex's screen only then, for 25 s after a Resume, and nothing else on screen ever.
 *
 * Enable over adb (tv.cmd apply does it):
 *   settings put secure enabled_accessibility_services local.halo/.HomeKeyService
 *   settings put secure accessibility_enabled 1
 */
public class HomeKeyService extends AccessibilityService {
    static final String ASSISTANT = "com.google.android.katniss";
    static final long STOCK_HOME_DELAY_MS = 150L, DEEP_LINK_WINDOW_MS = 5_000L, DEEP_LINK_BURST_MS = 1_500L;
    static final long REDIRECT_RECHECK_MS = 1200L, VOLUME_PAUSE_MS = 4000L, BOOT_WINDOW_MS = 3 * 60_000L;
    static final long WAKE_WINDOW_MS = 10_000L;
    static final int REDIRECT_RECHECKS = 2;
    static final String PLEX = "com.plexapp.android";
    static final long PLEX_WATCH_MS = 25_000L, PLEX_SETTLE_MS = 1200L, PLEX_POLL_MS = 600L, PLEX_AFTER_RETRY_MS = 2500L;
    static final int PLEX_RETRIES = 3;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<Integer, String> appKeys = new HashMap<>();
    private final Set<String> stockHome = new HashSet<>();
    private String stockPackage = "";
    private long deepLinkUntil;
    private boolean otherWindowSinceRedirect;
    private int rechecksLeft;
    private BroadcastReceiver volume, screen;
    private PowerManager power;
    private boolean slept;
    private long wakeUntil;
    private long plexWatchUntil, plexErrorSince;
    private int plexRetries;
    static HomeKeyService running;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        running = this;
        appKeys.clear();
        for (String entry : getResources().getStringArray(R.array.app_keys)) {
            String[] kv = entry.split(":", 2);
            if (kv.length == 2) appKeys.put(Integer.parseInt(kv[0].trim()), kv[1].trim());
        }
        stockPackage = getString(R.string.stock_home);
        stockHome.clear();
        if (!stockPackage.isEmpty()) {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(stockPackage);
            // After a restart this runs before Android unlocks, when apps that can't start yet, launcherx's home among
            // them, are left out unless asked for.
            int all = PackageManager.MATCH_DISABLED_COMPONENTS | PackageManager.MATCH_DIRECT_BOOT_AWARE
                    | PackageManager.MATCH_DIRECT_BOOT_UNAWARE;
            for (ResolveInfo ri : getPackageManager().queryIntentActivities(home, all)) {
                stockHome.add(ri.activityInfo.name);
            }
        }
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            if (!stockHome.isEmpty()) info.eventTypes |= AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
            // setServiceInfo rewrites the flags, so key filtering is asked for again here; view ids and windows find
            // Plex's Retry.
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                    | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            setServiceInfo(info);
        }
        if (volume == null) {
            volume = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    pauseFilter();
                }
            };
            IntentFilter changed = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(volume, changed, Context.RECEIVER_EXPORTED);
            else registerReceiver(volume, changed);
        }
        if (!stockHome.isEmpty()) {
            power = (PowerManager) getSystemService(POWER_SERVICE);
            slept = power != null && !power.isInteractive();
            if (screen == null) {
                screen = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) asleep();
                        else waking(SystemClock.elapsedRealtime());
                    }
                };
                IntentFilter onOff = new IntentFilter(Intent.ACTION_SCREEN_OFF);
                onOff.addAction(Intent.ACTION_SCREEN_ON);
                registerReceiver(screen, onOff);
            }
            probeAtBoot();
        }
    }

    @Override
    public void onDestroy() {
        if (running == this) running = null;
        handler.removeCallbacksAndMessages(null);
        for (BroadcastReceiver r : new BroadcastReceiver[]{volume, screen}) {
            if (r == null) continue;
            try {
                unregisterReceiver(r);
            } catch (RuntimeException ignored) {
            }
        }
        volume = null;
        screen = null;
        super.onDestroy();
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean released = event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled();
        if (code == KeyEvent.KEYCODE_HOME) {
            // Android never sees Home, so a held press can't open Google's panel over Halo either.
            if (released) openHome();
            return true;
        }
        String app = appKeys.get(code);
        if (app != null) {
            if (released) Apps.launch(this, app);
            return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- Plex, started cold

    /** Called by Halo right after it sends a Resume link to Plex. */
    static void watchPlexResume() {
        HomeKeyService s = running;
        if (s == null) return;
        s.plexWatchUntil = SystemClock.elapsedRealtime() + PLEX_WATCH_MS;
        s.plexErrorSince = 0;
        s.plexRetries = 0;
        s.handler.removeCallbacks(s.plexCheck);
        s.handler.postDelayed(s.plexCheck, PLEX_POLL_MS);
    }

    private final Runnable plexCheck = this::checkPlex;

    /**
     * A Plex that was not running gets the link before it has found the server and shows "Can't Reach Server" with Retry
     * focused; a moment later Retry plays the title from the right place. This presses it for the person.
     */
    private void checkPlex() {
        long now = SystemClock.elapsedRealtime();
        if (now > plexWatchUntil || plexRetries >= PLEX_RETRIES) return;
        long next = PLEX_POLL_MS;
        // No content events reach this helper, so its copy of the screen would be stale: read it fresh.
        if (Build.VERSION.SDK_INT >= 33) clearCache();
        AccessibilityNodeInfo retry = null;
        // Plex shows the error in a window of its own, which Android doesn't report as the active one.
        for (AccessibilityWindowInfo window : getWindows()) {
            AccessibilityNodeInfo root = window.getRoot();
            if (root != null && PLEX.contentEquals(root.getPackageName())) retry = retryOnError(root);
            if (retry != null) break;
        }
        if (retry != null) {
            if (plexErrorSince == 0) plexErrorSince = now;
            if (now - plexErrorSince >= PLEX_SETTLE_MS && pressRetry(retry)) {
                plexRetries++;
                plexErrorSince = 0;
                next = PLEX_AFTER_RETRY_MS;
            }
        } else {
            plexErrorSince = 0;
        }
        handler.postDelayed(plexCheck, next);
    }

    /**
     * Plex's buttons ignore an accessibility click but answer the remote's OK, and Retry has the focus: so the
     * helper presses OK (Android 13 and later), after putting the focus on Retry if it has moved.
     */
    private boolean pressRetry(AccessibilityNodeInfo retry) {
        if (Build.VERSION.SDK_INT < 33) return retry.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        if (!retry.isFocused()) retry.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        return performGlobalAction(GLOBAL_ACTION_DPAD_CENTER);
    }

    /**
     * Plex's player error: a "Can't Reach Server" heading (React Native text, which Android's text search skips)
     * and a Retry button, id player-error-retry-button. The button, if both are on screen.
     */
    private static AccessibilityNodeInfo retryOnError(AccessibilityNodeInfo root) {
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        boolean error = false;
        AccessibilityNodeInfo retry = null;
        for (int seen = 0; !queue.isEmpty() && seen < 300; seen++) {
            AccessibilityNodeInfo n = queue.poll();
            CharSequence text = n.getText(), label = n.getContentDescription();
            String id = n.getViewIdResourceName();
            if (text != null && text.toString().contains("Reach Server")) error = true;
            if (n.isClickable() && ((id != null && id.endsWith("player-error-retry-button"))
                    || (label != null && "Retry".contentEquals(label)))) retry = n;
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo child = n.getChild(i);
                if (child != null) queue.add(child);
            }
        }
        return error ? retry : null;
    }

    // ---------------------------------------------------------------- volume

    /** Android changes volume once per press while a service filters keys; a short pause lets a held key repeat. */
    private void pauseFilter() {
        handler.removeCallbacks(resumeFilter);
        handler.postDelayed(resumeFilter, VOLUME_PAUSE_MS);
        setFilter(false);
    }

    private final Runnable resumeFilter = () -> setFilter(true);

    private void setFilter(boolean on) {
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;
        boolean filtering = (info.flags & AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) != 0;
        if (on == filtering) return;
        info.flags ^= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        setServiceInfo(info);
    }

    // ---------------------------------------------------------------- the stock home

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = event.getPackageName(), cls = event.getClassName();
        if (stockHome.isEmpty() || pkg == null || cls == null) return;
        // While the TV sleeps launcherx puts its boot-mode screen up; nothing to do until the screen is on.
        if (power != null && !power.isInteractive()) return;
        long now = SystemClock.elapsedRealtime();
        String window = pkg.toString();
        boolean waking = waking(now);
        if (stockHome.contains(cls.toString())) {
            // Voice search shows its results in launcherx's home activity; that window stays, its repeats too.
            boolean onPurpose = now < deepLinkUntil;
            if (onPurpose) deepLinkUntil = Math.min(deepLinkUntil, now + DEEP_LINK_BURST_MS);
            handler.removeCallbacks(stockHomeBack);
            if (onPurpose) {
                otherWindowSinceRedirect = true;
            } else {
                // Not at once: the Assistant can bring the stock home up a few ms before the app it opens.
                handler.postDelayed(stockHomeBack, STOCK_HOME_DELAY_MS);
            }
        } else if (waking && stockPackage.equals(window)) {
            // Waking, launcherx shows its boot-mode screen (coreservices.bootmode.DispatchActivity) and then its home,
            // twice over. Nobody asked for that home, so unlike a voice search it goes back to Halo. Voice search that
            // wakes the TV still counts: it comes through the Assistant's window, above.
            return;
        } else if ((ASSISTANT.equals(window) || stockPackage.equals(window)) && (ASSISTANT.equals(window) || isActivity(pkg, cls))) {
            deepLinkUntil = now + DEEP_LINK_WINDOW_MS;
            handler.removeCallbacks(stockHomeBack);
            otherWindowSinceRedirect = true;
        } else if (!isOwnHome(pkg, cls) && !isStockPanel(pkg, cls)) {
            otherWindowSinceRedirect = true;
            if (!stockPackage.equals(window) && isActivity(pkg, cls)) handler.removeCallbacks(stockHomeBack);
        }
    }

    /** The screen went off: what launcherx shows from here until it is on again is its sleep and wake routine. */
    private void asleep() {
        slept = true;
        wakeUntil = 0;
        deepLinkUntil = 0;
        handler.removeCallbacks(stockHomeBack);
        handler.removeCallbacks(recheck);
    }

    /**
     * True for WAKE_WINDOW_MS after the screen comes back on. Started by whichever comes first, the screen-on broadcast
     * or a window event with the screen already on, as launcherx's first window can arrive before the broadcast.
     */
    private boolean waking(long now) {
        if (slept && power != null && power.isInteractive()) {
            slept = false;
            wakeUntil = now + WAKE_WINDOW_MS;
        }
        return now < wakeUntil;
    }

    private final Runnable stockHomeBack = this::redirectFromStockHome;
    private final Runnable recheck = this::recheckRedirect;

    /** launcherx can restart its own home a few ms after the redirect; look again shortly after. */
    private void redirectFromStockHome() {
        if (running != this) return;
        otherWindowSinceRedirect = false;
        rechecksLeft = REDIRECT_RECHECKS;
        openHome();
        handler.removeCallbacks(recheck);
        handler.postDelayed(recheck, REDIRECT_RECHECK_MS);
    }

    private void recheckRedirect() {
        if (HomeActivity.inFront || otherWindowSinceRedirect || rechecksLeft <= 0) return;
        rechecksLeft--;
        openHome();
        handler.postDelayed(recheck, REDIRECT_RECHECK_MS);
    }

    private boolean isActivity(CharSequence pkg, CharSequence cls) {
        try {
            getPackageManager().getActivityInfo(new ComponentName(pkg.toString(), cls.toString()), 0);
            return true;
        } catch (PackageManager.NameNotFoundException notAnActivity) {
            return false;
        }
    }

    private boolean isStockPanel(CharSequence pkg, CharSequence cls) {
        return stockPackage.contentEquals(pkg) && !isActivity(pkg, cls);
    }

    private boolean isOwnHome(CharSequence pkg, CharSequence cls) {
        return getPackageName().contentEquals(pkg) && HomeActivity.class.getName().contentEquals(cls);
    }

    /** Once per boot: a window that closes at once, so the screen behind it reports itself (the stock home at boot). */
    private void probeAtBoot() {
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        SharedPreferences prefs = createDeviceProtectedStorageContext().getSharedPreferences("boot", MODE_PRIVATE);
        if (boot < 0 || boot == prefs.getInt("probe_boot", -1) || SystemClock.elapsedRealtime() > BOOT_WINDOW_MS) return;
        prefs.edit().putInt("probe_boot", boot).apply();
        try {
            startActivity(new Intent(this, ProbeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (ActivityNotFoundException | SecurityException ignored) {
        }
    }

    /**
     * While launcherx is still Android's Home, Halo is started like an app: a Home intent would make it the home
     * process, and launcherx could then no longer open apps for the YouTube and Netflix buttons (cleanyourtv #1274).
     * CATEGORY_HOME without ACTION_MAIN still brings Halo back to its first title.
     */
    private void openHome() {
        Intent open = stockIsHome() ? new Intent(this, HomeActivity.class)
                : new Intent(Intent.ACTION_MAIN).setPackage(getPackageName());
        try {
            startActivity(open.addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (ActivityNotFoundException | SecurityException ignored) {
        }
    }

    private boolean stockIsHome() {
        if (stockPackage.isEmpty()) return false;
        ResolveInfo home = getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        return home != null && stockPackage.equals(home.activityInfo.packageName);
    }

    @Override
    public void onInterrupt() {
    }
}
