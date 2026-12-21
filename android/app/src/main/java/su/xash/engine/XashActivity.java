package su.xash.engine;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.AssetManager;
import android.graphics.Matrix;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings.Secure;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.DisplayCutout;
import android.view.WindowManager;

import org.libsdl.app.SDLActivity;

import su.xash.engine.util.CrashReports;
import su.xash.engine.util.Prefs;
import su.xash.engine.util.SoftKeyboardPan;

import java.io.File;
import java.util.Arrays;
import java.util.List;

public class XashActivity extends SDLActivity {
	private boolean mUseVolumeKeys;
	private volatile float[] mWindowInsets = new float[4];
	private String mPackageName;
	private static final String TAG = "XashActivity";

	// FIXED-SIZE: buffer size the compositor stretches to the whole screen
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

		SoftKeyboardPan.assistActivity(this);

		// mSurface is null if SDL failed to start and shows its error dialog
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && mSurface != null) {
			mSurface.setOnApplyWindowInsetsListener((view, insets) -> {
				updateWindowInsets(view, insets);
				return insets;
			});
			mSurface.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) ->
				updateWindowInsets(view, view.getRootWindowInsets()));
			mSurface.requestApplyInsets();
		}

		// FIXED-SIZE
		mFixedW = getIntent().getIntExtra("fixedwidth", 800);
		mFixedH = getIntent().getIntExtra("fixedheight", 600);
		if (mSurface != null && mFixedW > 0 && mFixedH > 0) {
			try {
				applyFixedSize();
				installTouchScaling();
			} catch (Throwable t) {
				Log.e(TAG, "Failed to apply fixed surface size", t);
			}
		}
	}

	// FIXED-SIZE: SurfaceView measures itself as the requested fixed size when its
	// layout params are WRAP_CONTENT (SDL's default), which shrinks the view to the
	// top-left corner. Force MATCH_PARENT so the view fills the screen and the
	// compositor scales the fixed-size buffer up to it.
	private void applyFixedSize() {
		ViewGroup.LayoutParams lp = mSurface.getLayoutParams();
		if (lp != null) {
			lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
			lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
			mSurface.setLayoutParams(lp);
		}

		mSurface.getHolder().setFixedSize(mFixedW, mFixedH);
		mSurface.requestLayout();
	}

	// FIXED-SIZE: SDLSurface normalizes touches by its buffer size (now fixed),
	// but Android reports touches in real view pixels, so rescale them first
	@SuppressLint("ClickableViewAccessibility")
	private void installTouchScaling() {
		final View surface = mSurface;
		if (!(surface instanceof View.OnTouchListener)) {
			Log.w(TAG, "SDL surface is not a touch listener, touch scaling not installed");
			return;
		}

		final View.OnTouchListener original = (View.OnTouchListener) surface;
		final int bufW = mFixedW;
		final int bufH = mFixedH;

		surface.setOnTouchListener((v, event) -> {
			int viewW = v.getWidth();
			int viewH = v.getHeight();
			if (viewW <= 0 || viewH <= 0)
				return original.onTouch(v, event);

			Matrix m = new Matrix();
			m.setScale((float) bufW / viewW, (float) bufH / viewH);

			MotionEvent copy = MotionEvent.obtain(event);
			copy.transform(m);
			boolean handled = original.onTouch(v, copy);
			copy.recycle();
			return handled;
		});
	}

	// JNI reads a snapshot; all View access stays on Android's UI thread.
	private float[] getWindowInsets() {
		return mWindowInsets;
	}

	private void updateWindowInsets(View surface, WindowInsets insets) {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P)
			return;

		if (insets == null || surface.getWidth() <= 0 || surface.getHeight() <= 0)
			return;

		// Only the display cutout: system bars are hidden in immersive mode and reporting them while they're swiped in would shift the game's UI around.
		DisplayCutout cutout = insets.getDisplayCutout();
		float[] result = new float[4];

		if (cutout != null) {
			// Scale from real view pixels into the fixed-size buffer's coordinates
			float sx = 1.0f;
			float sy = 1.0f;
			if (mFixedW > 0 && mFixedH > 0) {
				sx = (float) mFixedW / surface.getWidth();
				sy = (float) mFixedH / surface.getHeight();
			}

			result[0] = cutout.getSafeInsetLeft() * sx;
			result[1] = cutout.getSafeInsetTop() * sy;
			result[2] = cutout.getSafeInsetRight() * sx;
			result[3] = cutout.getSafeInsetBottom() * sy;
		}

		mWindowInsets = result;
	}

	@Override
	protected String[] getLibraries() {
		return new String[]{"SDL2", "xash"};
	}

	@Override
	protected String getMainSharedObject() {
		String libraryPath = getIntent().getStringExtra("enginelib");
		if (libraryPath != null && !libraryPath.isEmpty())
			return libraryPath;

		return super.getMainSharedObject();
	}

	@Override
	protected String[] getArguments() {
		String argv = getIntent().getStringExtra("argv");
		if (argv == null || argv.trim().isEmpty())
			argv = "-dev 5 -log";

		List<String> args = Arrays.asList(argv.trim().split("\\s+"));
		return args.toArray(new String[0]);
	}

	@Override
	protected void onStart() {
		super.onStart();

		mPackageName = getIntent().getStringExtra("package");
		if (mPackageName == null)
			mPackageName = getPackageName();
	}

	@Override
	protected void onResume() {
		super.onResume();

		mUseVolumeKeys = Prefs.getBoolean(this, "use_volume_keys", false);
		if (mSurface != null)
			mSurface.requestApplyInsets();
	}

	@Override
	public boolean onKeyDown(int keyCode, KeyEvent event) {
		if (!mUseVolumeKeys && (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP))
			return false; // let the system adjust the volume

		return super.onKeyDown(keyCode, event);
	}

	@Override
	public boolean onKeyUp(int keyCode, KeyEvent event) {
		if (!mUseVolumeKeys && (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP))
			return false;

		return super.onKeyUp(keyCode, event);
	}

	@Override
	protected void onDestroy() {
		super.onDestroy();
	}

	// ---- Methods called from native code (JNI) ----

	public String getCallingPackage2() {
		return mPackageName;
	}

	public String getAndroidId() {
		return Secure.getString(getContentResolver(), Secure.ANDROID_ID);
	}

	public AssetManager getAssets2() {
		return getAssets();
	}

	public static void reportCrash(File dumpFile) {
		try {
			CrashReports.report(dumpFile);
		} catch (Throwable t) {
			Log.e(TAG, "Failed to report crash", t);
		}
	}

	public void restartWith(Intent intent) {
		finish();
		startActivity(intent);
	}
}
