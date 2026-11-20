package org.schabi.newpipe.player.gesture;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.coordinatorlayout.widget.CoordinatorLayout;

import com.google.android.material.bottomsheet.BottomSheetBehavior;

import org.schabi.newpipe.R;

public class CustomBottomSheetBehavior extends BottomSheetBehavior<FrameLayout> {

    public CustomBottomSheetBehavior(@NonNull final Context context,
                                     @Nullable final AttributeSet attrs) {
        super(context, attrs);
    }

    Rect globalRect = new Rect();
    private boolean skippingInterception = false;
    @Override
    public boolean onInterceptTouchEvent(@NonNull final CoordinatorLayout parent,
                                         @NonNull final FrameLayout child,
                                         @NonNull final MotionEvent event) {
        // Gesture insets give the empty holder a touchable peek on some devices.
        if (child.getChildCount() == 0 || getState() == STATE_HIDDEN) {
            skippingInterception = false;
            return false;
        }

        // Drop following when action ends
        if (event.getAction() == MotionEvent.ACTION_CANCEL
                || event.getAction() == MotionEvent.ACTION_UP) {
            skippingInterception = false;
        }

        // Found that user still swiping, continue following
        if (skippingInterception || getState() == BottomSheetBehavior.STATE_SETTLING) {
            return false;
        }

        if (getState() == BottomSheetBehavior.STATE_EXPANDED
                && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            final View handle = child.findViewById(R.id.playback_drag_handle);
            skippingInterception = handle == null || !handle.isShown()
                    || !handle.getGlobalVisibleRect(globalRect)
                    || !globalRect.contains((int) event.getRawX(), (int) event.getRawY());
            if (skippingInterception) {
                return false;
            }
        }

        if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                && parent.isPointInChildBounds(child, (int) event.getX(), (int) event.getY())) {
            // Dragging changes presentation. Closing is an explicit mini-player action.
            setHideable(false);
        }
        return super.onInterceptTouchEvent(parent, child, event);
    }

    @Override
    public boolean onTouchEvent(@NonNull final CoordinatorLayout parent,
                                @NonNull final FrameLayout child,
                                @NonNull final MotionEvent event) {
        return child.getChildCount() != 0 && getState() != STATE_HIDDEN
                && super.onTouchEvent(parent, child, event);
    }

    @Override
    public boolean onStartNestedScroll(@NonNull final CoordinatorLayout parent,
                                       @NonNull final FrameLayout child,
                                       @NonNull final View directTargetChild,
                                       @NonNull final View target,
                                       final int axes,
                                       final int type) {
        return child.getChildCount() != 0
                && getState() != STATE_EXPANDED && getState() != STATE_HIDDEN
                && super.onStartNestedScroll(parent, child, directTargetChild, target, axes, type);
    }
}
