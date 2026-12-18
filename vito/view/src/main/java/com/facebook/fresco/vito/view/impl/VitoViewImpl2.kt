/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.fresco.vito.view.impl

import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.View
import android.view.View.OnAttachStateChangeListener
import android.widget.ImageView
import com.facebook.common.internal.Supplier
import com.facebook.common.internal.Suppliers
import com.facebook.drawee.drawable.VisibilityCallback
import com.facebook.fresco.ui.common.OnFadeListener
import com.facebook.fresco.vito.core.FrescoDrawableInterface
import com.facebook.fresco.vito.core.VitoImageRequest
import com.facebook.fresco.vito.core.VitoImageRequestListener
import com.facebook.fresco.vito.listener.ImageListener
import com.facebook.fresco.vito.options.ImageOptions
import com.facebook.fresco.vito.provider.FrescoVitoProvider
import com.facebook.fresco.vito.source.ImageSource
import java.lang.ref.WeakReference

/** Vito View implementation */
object VitoViewImpl2 {
  @JvmField var useVisibilityCallbacks: Supplier<Boolean> = Suppliers.BOOLEAN_TRUE
  @JvmField var useSimpleFetchLogic: Supplier<Boolean> = Suppliers.BOOLEAN_FALSE
  @JvmField var useReleaseInViewDetached: Supplier<Boolean> = Suppliers.BOOLEAN_TRUE
  @JvmField var useReleaseDelayedInViewDetached: Supplier<Boolean> = Suppliers.BOOLEAN_FALSE
  @JvmField var useOnLayoutChange: Supplier<Boolean> = Suppliers.BOOLEAN_FALSE
  @JvmField var doNotFetchImmediately: Supplier<Boolean> = Suppliers.BOOLEAN_FALSE

  /**
   * When ON, the [refetchRunnable] installed by [show] holds the target [View] via a
   * [WeakReference] instead of capturing it strongly. This prevents a memory leak when the drawable
   * is kept alive by a queued delayed-release [android.os.Message] in the main looper while the
   * owning Activity is being destroyed: the refetchRunnable would otherwise pin the entire view
   * tree (and any fragment associated to it via `View.mKeyedTags`) until the message is processed.
   *
   * Default OFF preserves the strong-capture behavior. Hosts that observe the leak (e.g. IG4A)
   * should wire this to a gated [Supplier].
   */
  @JvmField var useWeakReferenceForRefetchTarget: Supplier<Boolean> = Suppliers.BOOLEAN_FALSE

  private val onAttachStateChangeListenerCallback: OnAttachStateChangeListener =
      object : OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
          if (!useOnLayoutChange.get()) {
            getDrawable(view)?.apply {
              imagePerfListener.onImageMount(this)
              maybeFetchImage(this)
            }
          }
        }

        override fun onViewDetachedFromWindow(view: View) {
          getDrawable(view)?.apply {
            imagePerfListener.onImageUnmount(this)
            if (useReleaseInViewDetached.get()) {
              FrescoVitoProvider.getController().releaseNextFrame(this)
            }
            if (useReleaseDelayedInViewDetached.get()) {
              FrescoVitoProvider.getController().releaseDelayed(this)
            }
          }
        }
      }

  private val onLayoutChangeListener: View.OnLayoutChangeListener =
      View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _,
        ->
        if (useOnLayoutChange.get()) {
          getDrawable(view)?.apply {
            imagePerfListener.onImageMount(this)
            maybeFetchImage(this)
          }
        }
      }

  @JvmStatic
  @JvmOverloads
  fun show(
      imageSource: ImageSource,
      imageOptions: ImageOptions,
      callerContext: Any?,
      imageListener: ImageListener?,
      imageRequestListener: VitoImageRequestListener?,
      target: View,
      onFadeListener: OnFadeListener? = null,
      uiFramework: String = "view",
  ) {
    show(
        FrescoVitoProvider.getImagePipeline()
            .createImageRequest(
                target.resources,
                imageSource,
                imageOptions,
                viewport = Rect(0, 0, target.width, target.height),
                callerContext = callerContext,
            ),
        callerContext,
        imageListener,
        imageRequestListener,
        target,
        onFadeListener,
        uiFramework,
    )
  }

  @JvmStatic
  @JvmOverloads
  fun show(
      imageRequest: VitoImageRequest,
      callerContext: Any?,
      imageListener: ImageListener?,
      imageRequestListener: VitoImageRequestListener?,
      target: View,
      onFadeListener: OnFadeListener? = null,
      uiFramework: String = "view",
  ) {
    val frescoDrawable = ensureDrawableSet(target, uiFramework)
    // The Drawable might be re-purposed before being cleaned up, so we release if necessary.
    releaseUnlessKept(frescoDrawable, imageRequest)
    frescoDrawable.refetchRunnable =
        if (useWeakReferenceForRefetchTarget.get()) {
          // Capture the target via WeakReference so a queued delayed-release Message that pins
          // this Runnable does not pin the entire view tree (and any fragment associated to the
          // root view via View.mKeyedTags). If the view has already been collected, the fetch is
          // a no-op since there is nothing to render to.
          val targetWeakRef = WeakReference(target)
          Runnable {
            val t = targetWeakRef.get() ?: return@Runnable
            releaseUnlessKept(frescoDrawable, imageRequest)
            labelForNewRequest(frescoDrawable, uiFramework)
            FrescoVitoProvider.getController()
                .fetch(
                    drawable = frescoDrawable,
                    imageRequest = imageRequest,
                    callerContext = callerContext,
                    contextChain = null,
                    listener = imageListener,
                    onFadeListener = onFadeListener,
                    viewportDimensions = Rect(0, 0, t.width, t.height),
                    vitoImageRequestListener = imageRequestListener,
                )
          }
        } else {
          Runnable {
            releaseUnlessKept(frescoDrawable, imageRequest)
            labelForNewRequest(frescoDrawable, uiFramework)
            FrescoVitoProvider.getController()
                .fetch(
                    drawable = frescoDrawable,
                    imageRequest = imageRequest,
                    callerContext = callerContext,
                    contextChain = null,
                    listener = imageListener,
                    onFadeListener = onFadeListener,
                    viewportDimensions = Rect(0, 0, target.width, target.height),
                    vitoImageRequestListener = imageRequestListener,
                )
          }
        }
    if (useSimpleFetchLogic.get()) {
      frescoDrawable.imagePerfListener.onImageMount(frescoDrawable)
      maybeFetchImage(frescoDrawable)
    } else {
      // If the view is already attached to the window, immediately fetch the image.
      // Otherwise, the fetch will be submitted later when then View is attached.
      if (target.isAttachedToWindow) {
        frescoDrawable.imagePerfListener.onImageMount(frescoDrawable)
        if (!useOnLayoutChange.get() && !doNotFetchImmediately.get()) {
          maybeFetchImage(frescoDrawable)
        }
      }
    }

    // `addOnAttachStateChangeListener` is not idempotent
    target.removeOnAttachStateChangeListener(onAttachStateChangeListenerCallback)
    target.addOnAttachStateChangeListener(onAttachStateChangeListenerCallback)
    if (useOnLayoutChange.get()) {
      target.removeOnLayoutChangeListener(onLayoutChangeListener)
      target.addOnLayoutChangeListener(onLayoutChangeListener)
    }
  }

  /**
   * Releases [drawable] when it holds a request other than [imageRequest] that the controller won't
   * keep. Called in [show] and again right before the (possibly deferred) fetch, so a request kept
   * at [show] but no longer keepable at fetch time (for example its load failed in between) is
   * released first, as it would have been without a stabilizer.
   */
  private fun releaseUnlessKept(drawable: FrescoDrawableInterface, imageRequest: VitoImageRequest) {
    val current = drawable.imageRequest
    if (
        current != null &&
            current != imageRequest &&
            !FrescoVitoProvider.getController().keepsCurrentRequest(drawable, imageRequest)
    ) {
      FrescoVitoProvider.getController().releaseImmediately(drawable)
    }
  }

  @JvmStatic
  fun release(target: View) {
    getDrawable(target)?.apply {
      imagePerfListener.onImageUnmount(this)
      FrescoVitoProvider.getController().releaseImmediately(this)
      refetchRunnable = null
    }
  }

  private fun maybeFetchImage(drawable: FrescoDrawableInterface) {
    drawable.refetchRunnable?.run()
  }

  /**
   * Ensure that a [FrescoDrawableInterface] is set for the given View target
   *
   * @param target the target to use
   * @return The drawable to use for the given target
   */
  private fun ensureDrawableSet(target: View, uiFramework: String): FrescoDrawableInterface {
    return when (target) {
      is ImageView ->
          when (val current = target.drawable) {
            is FrescoDrawableInterface -> current
            else ->
                createDrawable(uiFramework).also { image ->
                  // Force the Drawable to adjust its bounds to match the hosting ImageView's
                  // bounds, since Fresco has custom scale types that are separate from ImageView's
                  // scale type.
                  // Without this, the Drawable would not respect the given Fresco ScaleType,
                  // effectively resulting in CENTER_INSIDE.
                  target.scaleType = ImageView.ScaleType.FIT_XY
                  target.setImageDrawable(image as Drawable)
                }
          }
      else ->
          when (val current = target.background) {
            is FrescoDrawableInterface -> current
            else -> createDrawable(uiFramework).also { target.setBackground(it as Drawable) }
          }
    }
  }

  /**
   * A drawable already on the view may come from a bare `createDrawable()` call, which leaves its
   * [FrescoDrawableInterface.uiFramework] null. It takes the framework of the call that shows it,
   * but only when a new request is about to start on it (it holds none), so a request it still
   * holds, which is released or kept, keeps the label it was loaded with to its end. A framework it
   * already has is kept.
   */
  private fun labelForNewRequest(drawable: FrescoDrawableInterface, uiFramework: String) {
    if (drawable.uiFramework == null && drawable.imageRequest == null) {
      drawable.uiFramework = uiFramework
    }
  }

  fun getDrawable(view: View): FrescoDrawableInterface? {
    return (if (view is ImageView) view.drawable else view.background) as? FrescoDrawableInterface
  }

  private fun createDrawable(uiFramework: String): FrescoDrawableInterface {
    val frescoDrawable: FrescoDrawableInterface =
        FrescoVitoProvider.getController().createDrawable(uiFramework)
    if (useVisibilityCallbacks.get()) {
      frescoDrawable.setVisibilityCallback(
          object : VisibilityCallback {
            override fun onVisibilityChange(visible: Boolean) {
              if (!visible) {
                if (FrescoVitoProvider.getConfig().releaseImageOnVisibilityGoneImmediately()) {
                  FrescoVitoProvider.getController().releaseImmediately(frescoDrawable)
                } else {
                  FrescoVitoProvider.getController().releaseNextFrame(frescoDrawable)
                }
              } else {
                maybeFetchImage(frescoDrawable)
              }
            }

            override fun onDraw() {
              // NOP
            }
          },
      )
    }
    return frescoDrawable
  }
}
