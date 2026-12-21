package su.xash.engine;

import android.annotation.SuppressLint;
import android.content.pm.ActivityInfo;
import android.content.res.AssetManager;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings.Secure;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import org.libsdl.app.SDLActivity;

public class XashActivity extends SDLActivity {
    private boolean mUseVolumeKeys;
    private String mPackageName;
    private static final String TAG = "XashActivity";

    private int mFixedW = 800;
    private int mFixedH = 600;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            //getWindow().addFlags(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES);
            getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        AndroidBug5497Workaround.assistActivity(this);

        mFixedW = getIntent().getIntExtra("fixedwidth", 800);
        mFixedH = getIntent().getIntExtra("fixedheight", 600);

        if (mFixedW > 0 && mFixedH > 0 && !SDLActivity.mBrokenLibraries && SDLActivity.mSurface != null) {
            // Fixed-size buffer: the compositor stretches it to fill the whole view
            SDLActivity.mSurface.getHolder().setFixedSize(mFixedW, mFixedH);
            installTouchScaling();
        }
    }

    // SDLSurface normalizes touches by its buffer size (now 800x600), but Android
    // reports touch coordinates in real view pixels. Rescale them before SDL sees them.
    @SuppressLint("ClickableViewAccessibility")
    private void installTouchScaling() {
        final View surface = SDLActivity.mSurface;
        if (!(surface instanceof View.OnTouchListener)) {
            Log.w(TAG, "SDL surface is not a touch listener, touch scaling not installed");
            return;
        }

        final View.OnTouchListener original = (View.OnTouchListener) surface;
        final int bufW = mFixedW;
        final int bufH = mFixedH;

        surface.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int viewW = v.getWidth();
                int viewH = v.getHeight();
                if (viewW <= 0 || viewH <= 0) {
                    return original.onTouch(v, event);
                }

                Matrix m = new Matrix();
                m.setScale((float) bufW / viewW, (float) bufH / viewH);

                MotionEvent copy = MotionEvent.obtain(event);
                copy.transform(m);
                boolean handled = original.onTouch(v, copy);
                copy.recycle();
                return handled;
            }
        });
    }

    @Override
    protected String[] getLibraries() {
        return new String[]{"SDL2", "xash"};
    }

    @SuppressLint("HardwareIds")
    private String getAndroidID() {
        return Secure.getString(getContentResolver(), Secure.ANDROID_ID);
    }

    @SuppressLint("ApplySharedPref")
    private void saveAndroidID(String id) {
        getSharedPreferences("xash_preferences", MODE_PRIVATE).edit().putString("xash_id", id).commit();
    }

    private String loadAndroidID() {
        return getSharedPreferences("xash_preferences", MODE_PRIVATE).getString("xash_id", "");
    }

    @Override
    public String getCallingPackage() {
        if (mPackageName != null) {
            return mPackageName;
        }

        return super.getCallingPackage();
    }

    private AssetManager getAssets(boolean isEngine) {
        AssetManager am = null;

        if (isEngine) {
            am = getAssets();
        } else {
            try {
                am = getPackageManager().getResourcesForApplication(getCallingPackage()).getAssets();
            } catch (Exception e) {
                Log.e(TAG, "Unable to load mod assets!");
                e.printStackTrace();
            }
        }

        return am;
    }

    private String[] getAssetsList(boolean isEngine, String path) {
        AssetManager am = getAssets(isEngine);

        try {
            return am.list(path);
        } catch (Exception e) {
            e.printStackTrace();
        }

        return new String[]{};
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (SDLActivity.mBrokenLibraries) {
            return false;
        }

        int keyCode = event.getKeyCode();
        if (!mUseVolumeKeys) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                    keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                    keyCode == KeyEvent.KEYCODE_CAMERA ||
                    keyCode == KeyEvent.KEYCODE_ZOOM_IN ||
                    keyCode == KeyEvent.KEYCODE_ZOOM_OUT) {
                return false;
            }
        }

        return getWindow().superDispatchKeyEvent(event);
    }

    // TODO: REMOVE LATER, temporary launchers support?
    @Override
    protected String[] getArguments() {
        String gamedir = getIntent().getStringExtra("gamedir");
        if (gamedir == null) gamedir = "valve";
        nativeSetenv("XASH3D_GAME", gamedir);

        String gamelibdir = getIntent().getStringExtra("gamelibdir");
        if (gamelibdir != null) nativeSetenv("XASH3D_GAMELIBDIR", gamelibdir);

        String pakfile = getIntent().getStringExtra("pakfile");
        if (pakfile != null) nativeSetenv("XASH3D_EXTRAS_PAK2", pakfile);

        mUseVolumeKeys = getIntent().getBooleanExtra("usevolume", false);
        mPackageName = getIntent().getStringExtra("package");

        // read here too, in case this runs before onCreate has finished
        int fixedW = getIntent().getIntExtra("fixedwidth", 800);
        int fixedH = getIntent().getIntExtra("fixedheight", 600);
        if (fixedW > 0 && fixedH > 0) {
            nativeSetenv("XASH3D_FIXED_WIDTH", Integer.toString(fixedW));
            nativeSetenv("XASH3D_FIXED_HEIGHT", Integer.toString(fixedH));
        }

        String[] env = getIntent().getStringArrayExtra("env");
        if (env != null) {
            for (int i = 0; i < env.length; i += 2)
                nativeSetenv(env[i], env[i + 1]);
        }

        String argv = getIntent().getStringExtra("argv");
        if (argv == null) argv = "-dev 2 -log";
        return argv.split(" ");
    }
}
