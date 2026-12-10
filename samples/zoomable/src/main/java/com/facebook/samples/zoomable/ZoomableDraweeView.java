/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.samples.zoomable;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.drawable.Animatable;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import androidx.annotation.AttrRes;
import androidx.core.view.ScrollingView;
import com.facebook.common.internal.Preconditions;
import com.facebook.common.logging.FLog;
import com.facebook.drawee.controller.AbstractDraweeController;
import com.facebook.drawee.controller.BaseControllerListener;
import com.facebook.drawee.controller.ControllerListener;
import com.facebook.drawee.drawable.ScalingUtils;
import com.facebook.drawee.generic.GenericDraweeHierarchy;
import com.facebook.drawee.generic.GenericDraweeHierarchyBuilder;
import com.facebook.drawee.generic.GenericDraweeHierarchyInflater;
import com.facebook.drawee.interfaces.DraweeController;
import com.facebook.drawee.view.DraweeView;
import javax.annotation.Nullable;

/**
 * DraweeView that has zoomable capabilities.
 *
 * <p>Once the image loads, pinch-to-zoom and translation gestures are enabled.
 *
 * <p>This class has been deprecated. Please use VitoView instead.
 */
@Deprecated
public class ZoomableDraweeView extends DraweeView<GenericDraweeHierarchy>
    implements ScrollingView {

  private static final Class<?> TAG = ZoomableDraweeView.class;

  private static final float HUGE_IMAGE_SCALE_FACTOR_THRESHOLD = 1.1f;

  private final RectF mImageBounds = new RectF();
  private final RectF mViewBounds = new RectF();

  @Nullable private DraweeController mHugeImageController;
  private ZoomableController mZoomableController;
  private GestureDetector mTapGestureDetector;
  private boolean mAllowTouchInterceptionWhileZoomed = true;

  private boolean mIsDialtoneEnabled = false;
  private boolean mZoomingEnabled = true;

  private final ControllerListener<Object> mControllerListener =
      new BaseControllerListener<Object>() {
        @Override
        public void onFinalImageSet(
            String id, @Nullable Object imageInfo, @Nullable Animatable animatable) {
          ZoomableDraweeView.this.onFinalImageSet();
        }

        @Override
        public void onRelease(String id) {
          ZoomableDraweeView.this.onRelease();
        }
      };

  private final ZoomableController.Listener mZoomableListener =
      new ZoomableController.Listener() {
        @Override
        public void onTransformBegin(Matrix transform) {}

        @Override
        public void onTransformChanged(Matrix transform) {
          ZoomableDraweeView.this.onTransformChanged(transform);
        }

        @Override
        public void onTransformEnd(Matrix transform) {}
      };

  private final GestureListenerWrapper mTapListenerWrapper = new GestureListenerWrapper();

  @SuppressWarnings("this-escape")
  public ZoomableDraweeView(Context context, GenericDraweeHierarchy hierarchy) {
    super(context);
    setHierarchy(hierarchy);
    init();
  }

  @SuppressWarnings("this-escape")
  public ZoomableDraweeView(Context context) {
    super(context);
    inflateHierarchy(context, null);
    init();
  }

  @SuppressWarnings("this-escape")
  public ZoomableDraweeView(Context context, AttributeSet attrs) {
    super(context, attrs);
    inflateHierarchy(context, attrs);
    init();
  }

  @SuppressWarnings("this-escape")
  public ZoomableDraweeView(Context context, AttributeSet attrs, @AttrRes int defStyleAttr) {
    super(context, attrs, defStyleAttr);
    inflateHierarchy(context, attrs);
    init();
  }

  protected void inflateHierarchy(Context context, @Nullable AttributeSet attrs) {
    Resources resources = context.getResources();
    GenericDraweeHierarchyBuilder builder =
        new GenericDraweeHierarchyBuilder(resources)
            .setActualImageScaleType(ScalingUtils.ScaleType.FIT_CENTER);
    GenericDraweeHierarchyInflater.updateBuilder(builder, context, attrs);
    setAspectRatio(builder.getDesiredAspectRatio());
    setHierarchy(builder.build());
  }

  private void init() {
    mZoomableController = createZoomableController();
    mZoomableController.setListener(mZoomableListener);
    mTapGestureDetector = new GestureDetector(getContext(), mTapListenerWrapper);
  }

  public void setIsDialtoneEnabled(boolean isDialtoneEnabled) {
    mIsDialtoneEnabled = isDialtoneEnabled;
  }

  /**
   * Gets the original image bounds, in view-absolute coordinates.
   *
   * <p>The original image bounds are those reported by the hierarchy. The hierarchy itself may
   * apply scaling on its own (e.g. due to scale type) so the reported bounds are not necessarily
   * the same as the actual bitmap dimensions. In other words, the original image bounds correspond
   * to the image bounds within this view when no zoomable transformation is applied, but including
   * the potential scaling of the hierarchy. Having the actual bitmap dimensions abstracted away
   * from this view greatly simplifies implementation because the actual bitmap may change (e.g.
   * when a high-res image arrives and replaces the previously set low-res image). With proper
   * hierarchy scaling (e.g. FIT_CENTER), this underlying change will not affect this view nor the
   * zoomable transformation in any way.
   */
  protected void getImageBounds(RectF outBounds) {
    getHierarchy().getActualImageBounds(outBounds);
  }

  /**
   * Gets the bounds used to limit the translation, in view-absolute coordinates.
   *
   * <p>These bounds are passed to the zoomable controller in order to limit the translation. The
   * image is attempted to be centered within the limit bounds if the transformed image is smaller.
   * There will be no empty spaces within the limit bounds if the transformed image is bigger. This
   * applies to each dimension (horizontal and vertical) independently.
   *
   * <p>Unless overridden by a subclass, these bounds are same as the view bounds.
   */
  protected void getLimitBounds(RectF outBounds) {
    outBounds.set(0, 0, getWidth(), getHeight());
  }

  /** Sets a custom zoomable controller, instead of using the default one. */
  public void setZoomableController(ZoomableController zoomableController) {
    Preconditions.checkNotNull(zoomableController);
    mZoomableController.setListener(null);
    mZoomableController = zoomableController;
    mZoomableController.setListener(mZoomableListener);
  }

  /**
   * Gets the zoomable controller.
   *
   * <p>Zoomable controller can be used to zoom to point, or to map point from view to image
   * coordinates for instance.
   */
  public ZoomableController getZoomableController() {
    return mZoomableController;
  }

  /**
   * Check whether the parent view can intercept touch events while zoomed. This can be used, for
   * example, to swipe between images in a view pager while zoomed.
   *
   * @return true if touch events can be intercepted
   */
  public boolean allowsTouchInterceptionWhileZoomed() {
    return mAllowTouchInterceptionWhileZoomed;
  }

  /**
   * If this is set to true, parent views can intercept touch events while the view is zoomed. For
   * example, this can be used to swipe between images in a view pager while zoomed.
   *
   * @param allowTouchInterceptionWhileZoomed true if the parent needs to intercept touches
   */
  public void setAllowTouchInterceptionWhileZoomed(boolean allowTouchInterceptionWhileZoomed) {
    mAllowTouchInterceptionWhileZoomed = allowTouchInterceptionWhileZoomed;
  }

  /** Sets the tap listener. */
  public void setTapListener(GestureDetector.SimpleOnGestureListener tapListener) {
    mTapListenerWrapper.setListener(tapListener);
  }

  /**
   * Sets whether long-press tap detection is enabled. Unfortunately, long-press conflicts with
   * onDoubleTapEvent.
   */
  public void setIsLongpressEnabled(boolean enabled) {
    mTapGestureDetector.setIsLongpressEnabled(enabled);
  }

  public void setZoomingEnabled(boolean zoomingEnabled) {
    mZoomingEnabled = zoomingEnabled;
    mZoomableController.setEnabled(false);
  }

  /** Sets the image controller. */
  @Override
  public void setController(@Nullable DraweeController controller) {
    setControllers(controller, null);
  }

  /**
   * Sets the controllers for the normal and huge image.
   *
   * <p>The huge image controller is used after the image gets scaled above a certain threshold.
   *
   * <p>IMPORTANT: in order to avoid a flicker when switching to the huge image, the huge image
   * controller should have the normal-image-uri set as its low-res-uri.
   *
   * @param controller controller to be initially used
   * @param hugeImageController controller to be used after the client starts zooming-in
   */
  public void setControllers(
      @Nullable DraweeController controller, @Nullable DraweeController hugeImageController) {
    setControllersInternal(null, null);
    mZoomableController.setEnabled(false);
    setControllersInternal(controller, hugeImageController);
  }

  private void setControllersInternal(
      @Nullable DraweeController controller, @Nullable DraweeController hugeImageController) {
    removeControllerListener(getController());
    addControllerListener(controller);
    mHugeImageController = hugeImageController;
    super.setController(controller);
  }

  private void maybeSetHugeImageController() {
    if (mHugeImageController != null
        && mZoomableController.getScaleFactor() > HUGE_IMAGE_SCALE_FACTOR_THRESHOLD) {
      setControllersInternal(mHugeImageController, null);
    }
  }

  @SuppressWarnings("unchecked")
  private void removeControllerListener(DraweeController controller) {
    if (controller instanceof AbstractDraweeController) {
      ((AbstractDraweeController<?, ?>) controller).removeControllerListener(mControllerListener);
    }
  }

  @SuppressWarnings("unchecked")
  private void addControllerListener(DraweeController controller) {
    if (controller instanceof AbstractDraweeController) {
      ((AbstractDraweeController<?, ?>) controller).addControllerListener(mControllerListener);
    }
  }

  @Override
  protected void onDraw(Canvas canvas) {
    int saveCount = canvas.save();
    canvas.concat(mZoomableController.getTransform());
    try {
      super.onDraw(canvas);
    } catch (Exception e) {
      DraweeController controller = getController();
      if (controller != null && controller instanceof AbstractDraweeController) {
        Object callerContext = ((AbstractDraweeController<?, ?>) controller).getCallerContext();
        if (callerContext != null) {
          throw new RuntimeException(
              String.format("Exception in onDraw, callerContext=%s", callerContext.toString()), e);
        }
      }
      throw e;
    }
    canvas.restoreToCount(saveCount);
  }

  @Override
  public boolean onTouchEvent(MotionEvent event) {
    int a = event.getActionMasked();
    FLog.v(getLogTag(), "onTouchEvent: %d, view %x, received", a, this.hashCode());
    if (!mIsDialtoneEnabled && mTapGestureDetector.onTouchEvent(event)) {
      FLog.v(
          getLogTag(),
          "onTouchEvent: %d, view %x, handled by tap gesture detector",
          a,
          this.hashCode());
      return true;
    }

    if (!mIsDialtoneEnabled && mZoomableController.onTouchEvent(event)) {
      FLog.v(
          getLogTag(),
          "onTouchEvent: %d, view %x, handled by zoomable controller",
          a,
          this.hashCode());
      if (!mAllowTouchInterceptionWhileZoomed && !mZoomableController.isIdentity()) {
        getParent().requestDisallowInterceptTouchEvent(true);
      }
      return true;
    }
    if (super.onTouchEvent(event)) {
      FLog.v(getLogTag(), "onTouchEvent: %d, view %x, handled by the super", a, this.hashCode());
      return true;
    }
    // None of our components reported that they handled the touch event. Upon returning false
    // from this method, our parent won't send us any more events for this gesture. Unfortunately,
    // some components may have started a delayed action, such as a long-press timer, and since we
    // won't receive an ACTION_UP that would cancel that timer, a false event may be triggered.
    // To prevent that we explicitly send one last cancel event when returning false.
    MotionEvent cancelEvent = MotionEvent.obtain(event);
    cancelEvent.setAction(MotionEvent.ACTION_CANCEL);
    mTapGestureDetector.onTouchEvent(cancelEvent);
    mZoomableController.onTouchEvent(cancelEvent);
    cancelEvent.recycle();
    return false;
  }

  @Override
  public int computeHorizontalScrollRange() {
    return mZoomableController.computeHorizontalScrollRange();
  }

  @Override
  public int computeHorizontalScrollOffset() {
    return mZoomableController.computeHorizontalScrollOffset();
  }

  @Override
  public int computeHorizontalScrollExtent() {
    return mZoomableController.computeHorizontalScrollExtent();
  }

  @Override
  public int computeVerticalScrollRange() {
    return mZoomableController.computeVerticalScrollRange();
  }

  @Override
  public int computeVerticalScrollOffset() {
    return mZoomableController.computeVerticalScrollOffset();
  }

  @Override
  public int computeVerticalScrollExtent() {
    return mZoomableController.computeVerticalScrollExtent();
  }

  @Override
  protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
    FLog.v(getLogTag(), "onLayout: view %x", this.hashCode());
    super.onLayout(changed, left, top, right, bottom);
    updateZoomableControllerBounds();
  }

  private void onFinalImageSet() {
    FLog.v(getLogTag(), "onFinalImageSet: view %x", this.hashCode());
    if (!mZoomableController.isEnabled() && mZoomingEnabled) {
      mZoomableController.setEnabled(true);
      updateZoomableControllerBounds();
    }
  }

  private void onRelease() {
    FLog.v(getLogTag(), "onRelease: view %x", this.hashCode());
    mZoomableController.setEnabled(false);
  }

  protected void onTransformChanged(Matrix transform) {
    FLog.v(getLogTag(), "onTransformChanged: view %x, transform: %s", this.hashCode(), transform);
    maybeSetHugeImageController();
    invalidate();
  }

  protected void updateZoomableControllerBounds() {
    getImageBounds(mImageBounds);
    getLimitBounds(mViewBounds);
    mZoomableController.setImageBounds(mImageBounds);
    mZoomableController.setViewBounds(mViewBounds);
    FLog.v(
        getLogTag(),
        "updateZoomableControllerBounds: view %x, view bounds: %s, image bounds: %s",
        this.hashCode(),
        mViewBounds,
        mImageBounds);
  }

  protected Class<?> getLogTag() {
    return TAG;
  }

  protected ZoomableController createZoomableController() {
    return AnimatedZoomableController.newInstance();
  }
}
