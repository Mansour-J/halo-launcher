package local.halo;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import java.util.ArrayList;
import java.util.List;

/** The four apps on Home, from config.xml's dock_apps: name, colour and icon. */
final class Apps {
    private Apps() {
    }

    static final class App {
        final String pkg, name;
        final int accent;
        Drawable icon;
        Bitmap card;

        App(String pkg, String name, int accent) {
            this.pkg = pkg;
            this.name = name;
            this.accent = accent;
        }
    }

    static List<App> load(Context c) {
        List<App> apps = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        for (String entry : c.getResources().getStringArray(R.array.dock_apps)) {
            String[] parts = entry.split("\\|");
            if (parts.length < 3) continue;
            App app = new App(parts[0].trim(), parts[1].trim(), (int) Long.parseLong(parts[2].trim().replace("#", ""), 16) | 0xFF000000);
            try {
                pm.getPackageInfo(app.pkg, 0);
                app.icon = pm.getApplicationIcon(app.pkg);
            } catch (PackageManager.NameNotFoundException notInstalled) {
                continue;
            }
            app.card = card(app);
            apps.add(app);
        }
        return apps;
    }

    /** Opens an app: its TV entry, else its phone one. False if it has neither. */
    static boolean launch(Context c, String pkg) {
        PackageManager pm = c.getPackageManager();
        Intent open = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (open == null) open = pm.getLaunchIntentForPackage(pkg);
        if (open == null) return false;
        try {
            c.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    /** The poster-shaped card an app gets in the carousel while there is nothing to resume. */
    private static Bitmap card(App app) {
        int w = Art.POSTER_W, h = Art.POSTER_H;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, h, 0xFF0B1020, Ui.mix(0xFF0B1020, app.accent, .38f), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new RadialGradient(w / 2f, h * .4f, w * .75f, Ui.alpha(app.accent, .45f), Ui.alpha(app.accent, 0f), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        // Faint scan lines, the HUD's texture.
        p.setColor(0x0DFFFFFF);
        for (int y = 0; y < h; y += 6) c.drawRect(0, y, w, y + 1, p);
        int size = 150;
        RectF box = new RectF((w - size) / 2f, h * .4f - size / 2f, (w + size) / 2f, h * .4f + size / 2f);
        Path round = new Path();
        round.addRoundRect(box, 36, 36, Path.Direction.CW);
        p.setColor(0x66000000);
        p.setShadowLayer(24, 0, 12, 0x99000000);
        c.drawRoundRect(box, 36, 36, p);
        p.setShadowLayer(0, 0, 0, 0);
        c.save();
        c.clipPath(round);
        app.icon.setBounds((int) box.left, (int) box.top, (int) box.right, (int) box.bottom);
        app.icon.draw(c);
        c.restore();
        p.setColor(0xFFEAF2FF);
        p.setTypeface(Ui.SORA_600);
        p.setTextSize(34);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText(app.name, w / 2f, h * .4f + size / 2f + 70, p);
        p.setTypeface(Ui.MONO_400);
        p.setTextSize(13);
        p.setLetterSpacing(.3f);
        p.setColor(Ui.alpha(app.accent, 1f));
        c.drawText("OPEN", w / 2f, h * .4f + size / 2f + 104, p);
        return b;
    }
}
