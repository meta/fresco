/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.fresco.samples.showcase.imagepipeline.widget;

import android.content.Context;
import android.os.Build;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import androidx.annotation.AttrRes;
import androidx.annotation.RequiresApi;
import com.facebook.infer.annotation.Nullsafe;
import javax.annotation.Nullable;

@Nullsafe(Nullsafe.Mode.LOCAL)
public class ResizableFrameLayout extends FrameLayout {

  public interface SizeChangedListener {

    void onSizeChanged(int widthPx, int heightPx);
  }

  private @Nullable View mCornerIndicator;
  private boolean mResizing;
  private float mLastX;
  private float mLastY;
  private int mMaximumWidth;
  private int mMaximumHeight;
  private boolean mUpdateMaximumDimensionOnNextSizeChange;

  private @Nullable SizeChangedListener mSizeChangedListener;

  public ResizableFrameLayout(Context context) {
    super(context);
  }

  public ResizableFrameLayout(Context context, AttributeSet attrs) {
    super(context, attrs);
  }

  public ResizableFrameLayout(Context context, AttributeSet attrs, @AttrRes int defStyleAttr) {
    super(context, attrs, defStyleAttr);
  }

  public void init(View cornerIndicator) {
    mCornerIndicator = cornerIndicator;

    mMaximumWidth = getWidth();
    mMaximumHeight = getHeight();
  }

  public void setUpdateMaximumDimensionOnNextSizeChange(
      boolean updateMaximumDimensionOnNextSizeChange) {
    mUpdateMaximumDimensionOnNextSizeChange = updateMaximumDimensionOnNextSizeChange;
  }

  public void setSizeChangedListener(@Nullable SizeChangedListener sizeChangedListener) {
    mSizeChangedListener = sizeChangedListener;
  }

  @Override
  public boolean onInterceptTouchEvent(MotionEvent event) {
    if (mCornerIndicator != null
        && event.getAction() == MotionEvent.ACTION_DOWN
        && event.getX() >= mCornerIndicator.getX()
        && event.getY() >= mCornerIndicator.getY()) {
      ViewGroup.LayoutParams layoutParams = getLayoutParams();
      layoutParams.width = getWidth();
      layoutParams.height = getHeight();
      setLayoutParams(layoutParams);
      mResizing = true;
      return true;
    }

    return false;
  }

  @RequiresApi(api = Build.VERSION_CODES.JELLY_BEAN)
  @Override
  public boolean onTouchEvent(MotionEvent event) {
    if (!mResizing) {
      return false;
    }

    switch (event.getAction()) {
      case MotionEvent.ACTION_MOVE:
        ViewGroup.LayoutParams layoutParams = getLayoutParams();

        layoutParams.width += (int) (event.getX() - mLastX);
        layoutParams.width =
            Math.max(Math.min(layoutParams.width, mMaximumWidth), getMinimumWidth());

        layoutParams.height += (int) (event.getY() - mLastY);
        layoutParams.height =
            Math.max(Math.min(layoutParams.height, mMaximumHeight), getMinimumHeight());
        setLayoutParams(layoutParams);
    }

    int cornerWidth = mCornerIndicator != null ? mCornerIndicator.getWidth() : 0;
    int cornerHeight = mCornerIndicator != null ? mCornerIndicator.getHeight() : 0;
    mLastX = Math.max(Math.min(event.getX(), mMaximumWidth), getMinimumWidth() - cornerWidth);
    mLastY = Math.max(Math.min(event.getY(), mMaximumHeight), getMinimumHeight() - cornerHeight);
    return true;
  }

  @Override
  protected void onSizeChanged(int w, int h, int oldw, int oldh) {
    super.onSizeChanged(w, h, oldw, oldh);
    if (mUpdateMaximumDimensionOnNextSizeChange) {
      mMaximumWidth = w;
      mMaximumHeight = h;
      mUpdateMaximumDimensionOnNextSizeChange = false;
    }
    if (mSizeChangedListener != null) {
      mSizeChangedListener.onSizeChanged(w, h);
    }
  }
}
