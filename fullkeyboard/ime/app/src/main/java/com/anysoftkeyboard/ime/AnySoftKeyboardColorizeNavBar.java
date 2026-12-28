package com.anysoftkeyboard.ime;

import android.graphics.Color;
import android.os.Build;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.anysoftkeyboard.base.utils.CompatUtils;
import com.anysoftkeyboard.base.utils.Logger;
import com.anysoftkeyboard.keyboards.views.KeyboardViewContainerView;
import com.anysoftkeyboard.rx.GenericOnError;
import com.menny.android.anysoftkeyboard.R;

public abstract class AnySoftKeyboardColorizeNavBar extends AnySoftKeyboardIncognito {

  private boolean mPrefsToShow;

  @Override
  public void onCreate() {
    super.onCreate();
    Logger.d(TAG, "Colorized nav-bar using WindowInsets (modern approach)");

    if (Build.VERSION.SDK_INT >= 35) {
      // Edge-to-edge is enforced on Android 15+, always enable colorized nav bar
      mPrefsToShow = true;
    } else {
      addDisposable(
          prefs()
              .getBoolean(
                  R.string.settings_key_colorize_nav_bar, R.bool.settings_default_colorize_nav_bar)
              .asObservable()
              .subscribe(
                  val -> {
                    mPrefsToShow = val;
                    // Re-setup WindowInsets when preference changes, but only if window is
                    // available
                    // This prevents issues in test environments or during initialization
                    if (getWindow() != null
                        && getWindow().getWindow() != null
                        && getInputViewContainer() != null) {
                      setupWindowInsets();
                    }
                  },
                  GenericOnError.onError("settings_key_colorize_nav_bar")));
    }
  }

  /**
   * The space under the keys: exactly the system's bottom inset, with no minimum and no extra (Mirza, owner
   * 11 Dec 2026). A minimum left an empty bar under the keys on a gesture-navigation phone where Gboard shows none.
   */
  static int bottomPaddingFor(int systemBottomInset) {
    return Math.max(0, systemBottomInset);
  }

  @Override
  public void onStartInputView(EditorInfo info, boolean restarting) {
    super.onStartInputView(info, restarting);
    setupWindowInsets();
  }

  private void setupWindowInsets() {
    final var w = getWindow().getWindow();
    final var inputContainer = getInputViewContainer();

    if (w == null || inputContainer == null) {
      Logger.w(TAG, "Window or container null, skipping WindowInsets setup");
      return;
    }

    if (mPrefsToShow) {
      Logger.d(TAG, "Setting up WindowInsets-based colorized nav-bar");

      // Configure window for edge-to-edge on all API levels
      w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
      w.setNavigationBarColor(Color.TRANSPARENT);

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        // API 30+: Use modern WindowCompat API
        WindowCompat.setDecorFitsSystemWindows(w, false);
      } else {
        // API 29 and below: Use legacy system UI flags for edge-to-edge
        w.getDecorView()
            .setSystemUiVisibility(
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
      }

      // Set up WindowInsets listener on the decor view
      ViewCompat.setOnApplyWindowInsetsListener(
          w.getDecorView(),
          (v, windowInsets) -> {
            if (windowInsets == null) {
              Logger.w(TAG, "WindowInsets is null, skipping padding update");
              return WindowInsetsCompat.CONSUMED;
            }

            try {
              // Get navigation bar insets from the system
              // We use systemBars() to get the most comprehensive insets (including caption
              // bar, etc.)
              // and displayCutout() to handle notches.
              final androidx.core.graphics.Insets navBarInsets =
                  windowInsets.getInsets(
                      WindowInsetsCompat.Type.systemBars()
                          | WindowInsetsCompat.Type.displayCutout());

              // Mirza: the floating box keeps clear of the bar as a whole, not by room inside it.
              final int bottomPadding =
                  com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase.sMirzaBoxWidth > 0
                      ? 0
                      : bottomPaddingFor(navBarInsets.bottom);

              Logger.d(
                  TAG,
                  "WindowInsets applied: navBar.bottom=%d, final padding=%d",
                  navBarInsets.bottom,
                  bottomPadding);

              // Apply padding to the container
              inputContainer.setBottomPadding(bottomPadding);

              // Return insets unconsumed to allow other views to handle them if needed
              return windowInsets;
            } catch (Exception e) {
              Logger.w(TAG, "Error processing WindowInsets, applying no padding", e);
              inputContainer.setBottomPadding(0);
              return WindowInsetsCompat.CONSUMED;
            }
          });

      // Request insets to be applied immediately to ensure the listener is called
      // This fixes a potential race condition where the initial insets might be
      // missed
      // We post this to avoid potential recursion or layout issues during setup
      w.getDecorView()
          .post(
              () -> {
                try {
                  // Robolectric has issues with dispatching insets in some configurations
                  // (causing NPE in ViewGroup.dispatchApplyWindowInsets).
                  // We skip this explicit request in tests.
                  if (!CompatUtils.isRobolectric()) {
                    // Fetch the window again to ensure it's still valid and attached
                    final var currentWindow = getWindow().getWindow();
                    if (currentWindow != null) {
                      ViewCompat.requestApplyInsets(currentWindow.getDecorView());
                    }
                  }
                } catch (Exception e) {
                  Logger.w(TAG, "Failed to apply insets", e);
                }
              });

    } else {
      Logger.d(TAG, "Clearing colorized nav-bar (prefs disabled)");
      // Remove the insets listener FIRST before clearing window settings
      ViewCompat.setOnApplyWindowInsetsListener(w.getDecorView(), null);
      clearColorizedNavBar(w, inputContainer);
    }
  }

  private void clearColorizedNavBar(
      @NonNull Window w, @NonNull KeyboardViewContainerView containerView) {
    // Clear flags on all API levels

    w.clearFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      // API 30+: Clear modern WindowCompat setting
      WindowCompat.setDecorFitsSystemWindows(w, true);
    } else {
      // API 29 and below: Clear legacy system UI flags
      w.getDecorView().setSystemUiVisibility(0);
    }
    containerView.setBottomPadding(0);
  }
}
