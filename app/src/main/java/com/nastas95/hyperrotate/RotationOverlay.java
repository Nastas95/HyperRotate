package com.nastas95.hyperrotate;

import android.content.Context;
import android.content.res.ColorStateList;
import android.annotation.SuppressLint;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.Log;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

public final class RotationOverlay {
    private static final String TAG = "HyperRotateOverlay";
    private static final int BASE_TIMEOUT_MS = 3_000;
    private final Context context;
    private final WindowManager windowManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideRunnable = this::hide;
    private FrameLayout button;
    private ImageView icon;
    private int suggestedRotation = -1;
    private long animationGeneration;
    private boolean hiding;
    private final RotationClickListener clickListener;

    public interface RotationClickListener {
        void onRotationChosen(int surfaceRotation);
    }

    public RotationOverlay(Context context, WindowManager windowManager,
                           RotationClickListener clickListener) {
        this.context = context;
        this.windowManager = windowManager;
        this.clickListener = clickListener;
    }

    @SuppressLint("RtlHardcoded")
    public boolean show(int currentRotation, int targetRotation) {
        if (targetRotation < 0 || targetRotation > 3) return false;
        if (button == null) createButton();
        hiding = false;

        int delta = (targetRotation - currentRotation + 4) % 4;
        float iconRotation = delta == 3 ? -90f : delta * 90f;

        if (isVisible()) {
            if (suggestedRotation == targetRotation) {
                button.setVisibility(View.VISIBLE);
                button.animate().cancel();
                icon.animate().cancel();
                icon.setRotation(iconRotation);
                button.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start();
                handler.removeCallbacks(hideRunnable);
                handler.postDelayed(hideRunnable, recommendedTimeout());
                return true;
            }
            suggestedRotation = targetRotation;
            animationGeneration++;
            button.setVisibility(View.VISIBLE);
            button.animate().cancel();
            icon.animate().cancel();
            button.setContentDescription(context.getString(R.string.rotation_button_description));
            button.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start();
            icon.animate().rotation(iconRotation).setDuration(380).start();
            handler.removeCallbacks(hideRunnable);
            handler.postDelayed(hideRunnable, recommendedTimeout());
            return true;
        }

        animationGeneration++;
        button.setVisibility(View.VISIBLE);
        button.setAlpha(0f);
        button.setScaleX(0.88f);
        button.setScaleY(0.88f);
        button.animate().cancel();
        icon.animate().cancel();
        suggestedRotation = targetRotation;
        icon.setRotation(0f);
        button.setContentDescription(context.getString(R.string.rotation_button_description));

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                dp(48), dp(48), type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        // Pin the affordance to the physical lower-left corner across display rotations.
        int gravity;
        switch (currentRotation) {
            case Surface.ROTATION_90:
                gravity = Gravity.BOTTOM | Gravity.RIGHT;
                break;
            case Surface.ROTATION_180:
                gravity = Gravity.TOP | Gravity.RIGHT;
                break;
            case Surface.ROTATION_270:
                gravity = Gravity.TOP | Gravity.LEFT;
                break;
            case Surface.ROTATION_0:
            default:
                gravity = Gravity.BOTTOM | Gravity.LEFT;
                break;
        }
        params.gravity = gravity;
        params.x = dp(16);
        params.y = dp(16);
        params.setTitle("HyperRotate suggestion");
        try {
            windowManager.addView(button, params);
        } catch (RuntimeException exception) {
            suggestedRotation = -1;
            Log.e(TAG, "WindowManager refused the rotation suggestion overlay", exception);
            return false;
        }

        button.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start();
        icon.animate().rotation(iconRotation).setDuration(380).start();
        handler.removeCallbacks(hideRunnable);
        handler.postDelayed(hideRunnable, recommendedTimeout());
        return true;
    }

    public void hide() {
        handler.removeCallbacks(hideRunnable);
        if (!isVisible()) {
            hiding = false;
            suggestedRotation = -1;
            return;
        }
        if (hiding) return;
        hiding = true;
        final long generation = ++animationGeneration;
        button.animate().cancel();
        icon.animate().cancel();
        button.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f)
                .setDuration(120).withEndAction(() -> {
                    hiding = false;
                    if (generation == animationGeneration && isVisible()) {
                        try {
                            button.setAlpha(0f);
                            button.setVisibility(View.INVISIBLE);
                            windowManager.removeView(button);
                        } catch (IllegalArgumentException | SecurityException ignored) {
                            // The window may already have been removed or its permission revoked.
                        }
                        suggestedRotation = -1;
                    }
                }).start();
    }

    /** Removes the overlay immediately when the owning service is destroyed. */
    public void dispose() {
        handler.removeCallbacks(hideRunnable);
        animationGeneration++;
        hiding = false;
        if (button != null) {
            button.animate().cancel();
            if (isVisible()) {
                try {
                    windowManager.removeViewImmediate(button);
                } catch (IllegalArgumentException | SecurityException ignored) {
                    // The window may already have been removed or its permission revoked.
                }
            }
        }
        suggestedRotation = -1;
    }

    public boolean isVisible() {
        return button != null && button.getParent() != null;
    }

    public int getSuggestedRotation() {
        return suggestedRotation;
    }

    private void createButton() {
        button = new FrameLayout(context);
        button.setClickable(true);
        button.setFocusable(false);
        button.setElevation(dp(6));
        int surface = 0x80000000; // Semi-transparent black (50% black)
        int iconColor = 0xFFFFFFFF; // Pure white
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        background.setColor(surface);
        background.setStroke(dp(1), 0x33FFFFFF);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(0xFFFFFFFF);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), background, mask));

        icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_rotation_suggestion);
        icon.setColorFilter(iconColor, android.graphics.PorterDuff.Mode.SRC_IN);
        button.addView(icon, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        button.setOnClickListener(view -> {
            int chosen = suggestedRotation;
            hide();
            if (chosen >= 0) clickListener.onRotationChosen(chosen);
        });
    }

    private int recommendedTimeout() {
        AccessibilityManager manager = (AccessibilityManager)
                context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return manager.getRecommendedTimeoutMillis(BASE_TIMEOUT_MS,
                    AccessibilityManager.FLAG_CONTENT_CONTROLS);
        }
        return BASE_TIMEOUT_MS;
    }

    private int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
