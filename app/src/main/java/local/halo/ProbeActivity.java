package local.halo;

import android.app.Activity;
import android.os.Bundle;

/**
 * An invisible activity that closes at once. HomeKeyService opens it once per boot: whatever was on screen comes back
 * to the front when it closes and reports itself, so the stock home shown at boot is sent back to Halo.
 */
public class ProbeActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().getDecorView().post(this::close);
    }

    @SuppressWarnings("deprecation")
    private void close() {
        finish();
        overridePendingTransition(0, 0);
    }
}
