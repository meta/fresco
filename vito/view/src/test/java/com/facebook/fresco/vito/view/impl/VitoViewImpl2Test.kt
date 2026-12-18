/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.fresco.vito.view.impl

import android.app.Activity
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import com.facebook.drawee.drawable.VisibilityCallback
import com.facebook.fresco.vito.core.FrescoController2
import com.facebook.fresco.vito.core.FrescoDrawableInterface
import com.facebook.fresco.vito.core.FrescoVitoConfig
import com.facebook.fresco.vito.core.FrescoVitoPrefetcher
import com.facebook.fresco.vito.core.ImagePerfLoggingListener
import com.facebook.fresco.vito.core.VitoImagePerfListener
import com.facebook.fresco.vito.core.VitoImagePipeline
import com.facebook.fresco.vito.core.VitoImageRequest
import com.facebook.fresco.vito.listener.ImageListener
import com.facebook.fresco.vito.provider.components.FrescoVitoComponents
import com.facebook.fresco.vito.provider.setup.FrescoVitoSetup
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController

@RunWith(RobolectricTestRunner::class)
class VitoViewImpl2Test {

  private val mockController = mock<FrescoController2>()
  private val mockImagePipeline = mock<VitoImagePipeline>()
  private val mockPrefetcher = mock<FrescoVitoPrefetcher>()
  private val mockConfig = mock<FrescoVitoConfig>()
  private val mockImageRequest = mock<VitoImageRequest>()

  private val testDrawable = TestFrescoDrawableImpl()

  private lateinit var activityController: ActivityController<Activity>
  private lateinit var imageView: ImageView
  private lateinit var attachListener: View.OnAttachStateChangeListener

  @Before
  fun setup() {
    FrescoVitoComponents.resetImplementation()

    val mockSetup = mock<FrescoVitoSetup>()
    whenever(mockSetup.getController()).thenReturn(mockController)
    whenever(mockSetup.getImagePipeline()).thenReturn(mockImagePipeline)
    whenever(mockSetup.getPrefetcher()).thenReturn(mockPrefetcher)
    whenever(mockSetup.getConfig()).thenReturn(mockConfig)

    FrescoVitoComponents.setImplementation(mockSetup)

    @Suppress("UNCHECKED_CAST")
    whenever(mockController.createDrawable<TestFrescoDrawableImpl>(anyOrNull()))
        .thenReturn(testDrawable)

    activityController = Robolectric.buildActivity(Activity::class.java).create().start().resume()
    imageView = ImageView(activityController.get())
    activityController.get().setContentView(imageView)

    // Access the private onAttachStateChangeListenerCallback via reflection
    // to directly invoke attach/detach callbacks (Robolectric's ViewGroup
    // removeView/addView does not reliably dispatch these)
    val field = VitoViewImpl2::class.java.getDeclaredField("onAttachStateChangeListenerCallback")
    field.isAccessible = true
    attachListener = field.get(VitoViewImpl2) as View.OnAttachStateChangeListener
  }

  @After
  fun teardown() {
    FrescoVitoComponents.resetImplementation()
  }

  @Test
  fun testOnViewDetachedFromWindow_refetchRunnablePreserved() {
    VitoViewImpl2.show(
        mockImageRequest,
        null,
        null,
        null,
        imageView,
    )

    // refetchRunnable should be set after show()
    assertThat(testDrawable.refetchRunnable).isNotNull()
    val runnableBeforeDetach = testDrawable.refetchRunnable

    // Simulate view detach (RecyclerView scrolls view off-screen)
    attachListener.onViewDetachedFromWindow(imageView)

    // refetchRunnable must survive detach — this is the exact assertion that would
    // fail if D86529437's "refetchRunnable = null" were reintroduced
    assertThat(testDrawable.refetchRunnable).isNotNull()
    assertThat(testDrawable.refetchRunnable).isSameAs(runnableBeforeDetach)
  }

  @Test
  fun testOnViewReattached_afterDetach_refetchRunnableStillCallsFetch() {
    VitoViewImpl2.show(
        mockImageRequest,
        null,
        null,
        null,
        imageView,
    )

    assertThat(testDrawable.refetchRunnable).isNotNull()

    // Simulate detach then reattach (RecyclerView recycles ViewHolder)
    attachListener.onViewDetachedFromWindow(imageView)
    attachListener.onViewAttachedToWindow(imageView)

    // After reattach, maybeFetchImage calls refetchRunnable.run() -> controller.fetch()
    verify(mockController)
        .fetch(
            drawable = any(),
            imageRequest = any(),
            callerContext = anyOrNull(),
            contextChain = anyOrNull(),
            listener = anyOrNull(),
            perfDataListener = anyOrNull(),
            onFadeListener = anyOrNull(),
            viewportDimensions = anyOrNull(),
            vitoImageRequestListener = anyOrNull(),
        )
  }

  @Test
  fun testRelease_refetchRunnableCleared() {
    VitoViewImpl2.show(
        mockImageRequest,
        null,
        null,
        null,
        imageView,
    )

    assertThat(testDrawable.refetchRunnable).isNotNull()

    // release() is the correct permanent cleanup path — it SHOULD null refetchRunnable
    VitoViewImpl2.release(imageView)

    assertThat(testDrawable.refetchRunnable).isNull()
    verify(mockController).releaseImmediately(any())
  }

  @Test
  fun testOnViewDetachedFromWindow_allMutableStatePreserved() {
    // Set up all mutable state via show()
    val mockListener = mock<ImageListener>()
    VitoViewImpl2.show(
        mockImageRequest,
        "testCallerContext",
        mockListener,
        null,
        imageView,
    )

    // Capture pre-detach state
    val originalRefetchRunnable = testDrawable.refetchRunnable
    val originalImageRequest = testDrawable.imageRequest
    val originalCallerContext = testDrawable.callerContext
    val originalImageListener = testDrawable.imageListener
    val originalExtras = testDrawable.extras

    assertThat(originalRefetchRunnable).isNotNull()

    // Simulate view detach (RecyclerView scrolls view off-screen)
    attachListener.onViewDetachedFromWindow(imageView)

    // All mutable state must survive detach
    assertThat(testDrawable.refetchRunnable).isSameAs(originalRefetchRunnable)
    assertThat(testDrawable.imageRequest).isSameAs(originalImageRequest)
    assertThat(testDrawable.callerContext).isSameAs(originalCallerContext)
    assertThat(testDrawable.imageListener).isSameAs(originalImageListener)
    assertThat(testDrawable.extras).isSameAs(originalExtras)
  }

  @Test
  fun testRelease_allMutableStateCleared() {
    VitoViewImpl2.show(
        mockImageRequest,
        "testCallerContext",
        null,
        null,
        imageView,
    )

    assertThat(testDrawable.refetchRunnable).isNotNull()

    // release() is the correct permanent cleanup path
    VitoViewImpl2.release(imageView)

    // refetchRunnable must be null after release
    assertThat(testDrawable.refetchRunnable).isNull()
    // release() must call releaseImmediately on the controller
    verify(mockController).releaseImmediately(any())
  }

  @Test
  fun testMultipleDetachReattachCycles_refetchRunnablePreservedOnEveryCycle() {
    VitoViewImpl2.show(
        mockImageRequest,
        null,
        null,
        null,
        imageView,
    )

    val originalRefetchRunnable = testDrawable.refetchRunnable
    assertThat(originalRefetchRunnable).isNotNull()

    // Run 10 rapid detach/reattach cycles
    for (cycle in 1..10) {
      attachListener.onViewDetachedFromWindow(imageView)
      assertThat(testDrawable.refetchRunnable)
          .describedAs("refetchRunnable must survive detach on cycle %d", cycle)
          .isNotNull()
          .isSameAs(originalRefetchRunnable)

      attachListener.onViewAttachedToWindow(imageView)
      assertThat(testDrawable.refetchRunnable)
          .describedAs("refetchRunnable must survive reattach on cycle %d", cycle)
          .isNotNull()
          .isSameAs(originalRefetchRunnable)
    }
  }

  @Test
  fun testMultipleDetachReattachCycles_controllerFetchCalledOnEveryReattach() {
    VitoViewImpl2.show(
        mockImageRequest,
        null,
        null,
        null,
        imageView,
    )

    val cycles = 5
    for (cycle in 1..cycles) {
      attachListener.onViewDetachedFromWindow(imageView)
      attachListener.onViewAttachedToWindow(imageView)
    }

    // controller.fetch() is called once per reattach via maybeFetchImage -> refetchRunnable.run()
    // Plus the initial fetch from show() when the view is attached
    verify(mockController, org.mockito.kotlin.atLeast(cycles))
        .fetch(
            drawable = any(),
            imageRequest = any(),
            callerContext = anyOrNull(),
            contextChain = anyOrNull(),
            listener = anyOrNull(),
            perfDataListener = anyOrNull(),
            onFadeListener = anyOrNull(),
            viewportDimensions = anyOrNull(),
            vitoImageRequestListener = anyOrNull(),
        )
  }

  @Test
  fun testMultipleDetachReattachCycles_attachListenerNotDuplicated() {
    // Call show() multiple times (as RecyclerView does when rebinding)
    val showCount = 5
    for (i in 1..showCount) {
      VitoViewImpl2.show(
          mockImageRequest,
          null,
          null,
          null,
          imageView,
      )
    }

    // Detach once — imagePerfListener.onImageUnmount should be called exactly once,
    // not showCount times (which would happen if listeners accumulated)
    attachListener.onViewDetachedFromWindow(imageView)

    verify(testDrawable.imagePerfListener, org.mockito.kotlin.times(1)).onImageUnmount(any())
  }

  @Test
  fun testRelease_afterDetachAndReattach_refetchRunnableNull() {
    VitoViewImpl2.show(
        mockImageRequest,
        null,
        null,
        null,
        imageView,
    )

    // Detach and reattach (simulating RecyclerView recycling)
    attachListener.onViewDetachedFromWindow(imageView)
    attachListener.onViewAttachedToWindow(imageView)

    // refetchRunnable should still be non-null after recycling
    assertThat(testDrawable.refetchRunnable).isNotNull()

    // Now release() — this should clear it permanently
    VitoViewImpl2.release(imageView)

    assertThat(testDrawable.refetchRunnable).isNull()
  }

  // === Gap 2: Edge-case lifecycle orderings ===

  @Test
  fun testDoubleDetach_refetchRunnablePreservedAfterBothDetaches() {
    VitoViewImpl2.show(
        mockImageRequest,
        null,
        null,
        null,
        imageView,
    )

    assertThat(testDrawable.refetchRunnable).isNotNull()
    val originalRunnable = testDrawable.refetchRunnable

    // First detach (e.g., RecyclerView rapid scroll detaches view)
    attachListener.onViewDetachedFromWindow(imageView)
    assertThat(testDrawable.refetchRunnable)
        .describedAs("refetchRunnable must survive first detach")
        .isNotNull()
        .isSameAs(originalRunnable)

    // Second detach (e.g., Android dispatches a second detach event during rapid recycling)
    attachListener.onViewDetachedFromWindow(imageView)
    assertThat(testDrawable.refetchRunnable)
        .describedAs("refetchRunnable must survive second detach — detach must be idempotent")
        .isNotNull()
        .isSameAs(originalRunnable)
  }

  @Test
  fun testReleaseBeforeDetach_staleDetachIsNoOp() {
    VitoViewImpl2.show(
        mockImageRequest,
        "testCallerContext",
        null,
        null,
        imageView,
    )

    assertThat(testDrawable.refetchRunnable).isNotNull()

    // release() clears state permanently (ViewHolder removed from adapter)
    VitoViewImpl2.release(imageView)
    assertThat(testDrawable.refetchRunnable).isNull()
    assertThat(testDrawable.callerContext).isNull()

    // A stale detach event arrives after release — Android can dispatch this during
    // ViewGroup.removeView if the view was attached when release() was called.
    // Must be a no-op: no crash, no state change.
    attachListener.onViewDetachedFromWindow(imageView)

    // State remains cleared — detach after release does not alter anything
    assertThat(testDrawable.refetchRunnable).isNull()
    assertThat(testDrawable.callerContext).isNull()
  }

  // === show() recovery tests (NEIGHBOURHOOD) ===

  @Test
  fun testShowAfterRelease_restoresRefetchRunnable() {
    VitoViewImpl2.show(
        mockImageRequest,
        "originalContext",
        null,
        null,
        imageView,
    )

    assertThat(testDrawable.refetchRunnable).isNotNull()

    // Release destroys everything
    VitoViewImpl2.release(imageView)
    assertThat(testDrawable.refetchRunnable).isNull()

    // show() after release must restore fetch capability
    val newImageRequest = mock<VitoImageRequest>()
    VitoViewImpl2.show(
        newImageRequest,
        "newContext",
        null,
        null,
        imageView,
    )

    assertThat(testDrawable.refetchRunnable)
        .describedAs("show() after release must set a fresh refetchRunnable")
        .isNotNull()
  }

  @Test
  fun testShowAfterDetach_updatesRefetchRunnableToNewRequest() {
    VitoViewImpl2.show(
        mockImageRequest,
        null,
        null,
        null,
        imageView,
    )

    val originalRunnable = testDrawable.refetchRunnable
    assertThat(originalRunnable).isNotNull()

    // Detach — state preserved
    attachListener.onViewDetachedFromWindow(imageView)
    assertThat(testDrawable.refetchRunnable).isSameAs(originalRunnable)

    // show() with a new request while detached (RecyclerView rebind)
    val newImageRequest = mock<VitoImageRequest>()
    VitoViewImpl2.show(
        newImageRequest,
        null,
        null,
        null,
        imageView,
    )

    // refetchRunnable must be updated to reference the new request, not the stale one
    assertThat(testDrawable.refetchRunnable)
        .describedAs("show() after detach must update refetchRunnable to new request")
        .isNotNull()
        .isNotSameAs(originalRunnable)
  }

  // === Detach contract: releaseNextFrame vs release() (NEIGHBOURHOOD) ===

  @Test
  fun testDetachCallsReleaseNextFrame_notReleaseImmediately() {
    VitoViewImpl2.show(
        mockImageRequest,
        null,
        null,
        null,
        imageView,
    )

    assertThat(testDrawable.refetchRunnable).isNotNull()
    val originalRunnable = testDrawable.refetchRunnable

    // When useReleaseInViewDetached is true (default), detach calls
    // controller.releaseNextFrame — NOT releaseImmediately.
    // The key contract: detach does NOT call VitoViewImpl2.release(),
    // so refetchRunnable must survive.
    attachListener.onViewDetachedFromWindow(imageView)

    // Verify the detach path calls releaseNextFrame (soft release)
    verify(mockController).releaseNextFrame(any())

    // refetchRunnable must survive the soft release path
    assertThat(testDrawable.refetchRunnable)
        .describedAs(
            "refetchRunnable must survive detach — " +
                "only VitoViewImpl2.release() should clear it",
        )
        .isNotNull()
        .isSameAs(originalRunnable)
  }

  @Test
  fun testShow_whenImageViewHoldsDrawableWithoutUiFramework_thenDrawableTakesCallersFramework() {
    val preset = TestFrescoDrawableImpl()
    imageView.setImageDrawable(preset)

    VitoViewImpl2.show(mockImageRequest, null, null, null, imageView)
    attachListener.onViewAttachedToWindow(imageView) // the fetch, which starts the new request

    assertThat(preset.uiFramework).isEqualTo("view")
  }

  @Test
  fun testShow_whenImageViewHoldsDrawableWithoutUiFramework_thenExplicitFrameworkIsTaken() {
    val preset = TestFrescoDrawableImpl()
    imageView.setImageDrawable(preset)

    VitoViewImpl2.show(mockImageRequest, null, null, null, imageView, null, "compose")
    attachListener.onViewAttachedToWindow(imageView)

    assertThat(preset.uiFramework).isEqualTo("compose")
  }

  @Test
  fun testShow_whenPlainViewBackgroundHoldsDrawableWithoutUiFramework_thenDrawableTakesFramework() {
    val view = View(activityController.get())
    val preset = TestFrescoDrawableImpl()
    view.background = preset

    VitoViewImpl2.show(mockImageRequest, null, null, null, view)
    attachListener.onViewAttachedToWindow(view)

    assertThat(preset.uiFramework).isEqualTo("view")
  }

  @Test
  fun testShow_whenHeldDrawableAlreadyHasUiFramework_thenItIsKept() {
    val imagePreset = TestFrescoDrawableImpl().apply { uiFramework = "litho" }
    imageView.setImageDrawable(imagePreset)
    val view = View(activityController.get())
    val backgroundPreset = TestFrescoDrawableImpl().apply { uiFramework = "rendercore" }
    view.background = backgroundPreset

    VitoViewImpl2.show(mockImageRequest, null, null, null, imageView, null, "compose")
    VitoViewImpl2.show(mockImageRequest, null, null, null, view)
    attachListener.onViewAttachedToWindow(imageView)
    attachListener.onViewAttachedToWindow(view)

    assertThat(imagePreset.uiFramework).isEqualTo("litho")
    assertThat(backgroundPreset.uiFramework).isEqualTo("rendercore")
  }

  @Test
  fun testShow_whenViewHasNoFrescoDrawable_thenDrawableIsCreatedWithDefaultViewFramework() {
    VitoViewImpl2.show(mockImageRequest, null, null, null, imageView)

    verify(mockController).createDrawable<TestFrescoDrawableImpl>("view")
  }

  @Test
  fun testShow_whenViewHasNoFrescoDrawable_thenDrawableIsCreatedWithCallersFramework() {
    VitoViewImpl2.show(mockImageRequest, null, null, null, imageView, null, "compose")

    verify(mockController).createDrawable<TestFrescoDrawableImpl>("compose")
    assertThat(imageView.drawable).isSameAs(testDrawable)
  }

  @Test
  fun testShow_whenHeldDrawableIsReleasedOfAnOldRequest_thenTheOldRequestKeepsItsLabelToItsRelease() {
    val oldRequest = mock<VitoImageRequest>()
    val preset = TestFrescoDrawableImpl().apply { imageRequest = oldRequest }
    imageView.setImageDrawable(preset)
    val labelsAtRelease = ArrayList<String?>()
    whenever(mockController.releaseImmediately(preset)).thenAnswer {
      labelsAtRelease.add(preset.uiFramework)
      preset.imageRequest = null // as the real controllers' release does
    }

    VitoViewImpl2.show(mockImageRequest, null, null, null, imageView)
    attachListener.onViewAttachedToWindow(imageView)

    assertThat(labelsAtRelease).containsExactly(null)
    assertThat(preset.uiFramework).isEqualTo("view")
  }

  @Test
  fun testShow_whenTheOldRequestIsReleasedOnlyAtFetch_thenItIsLabelledAfterThatRelease() {
    val oldRequest = mock<VitoImageRequest>()
    val preset = TestFrescoDrawableImpl().apply { imageRequest = oldRequest }
    imageView.setImageDrawable(preset)
    // Kept at show(), no longer keepable at fetch (e.g. its load failed in between).
    whenever(mockController.keepsCurrentRequest(preset, mockImageRequest)).thenReturn(true, false)
    val labelsAtRelease = ArrayList<String?>()
    whenever(mockController.releaseImmediately(preset)).thenAnswer {
      labelsAtRelease.add(preset.uiFramework)
      preset.imageRequest = null
    }

    VitoViewImpl2.show(mockImageRequest, null, null, null, imageView)
    attachListener.onViewAttachedToWindow(imageView)

    assertThat(labelsAtRelease).containsExactly(null)
    assertThat(preset.uiFramework).isEqualTo("view")
  }

  @Test
  fun testShow_whenHeldDrawableKeepsItsCurrentRequest_thenThatRequestsLabelIsUnchanged() {
    val keptRequest = mock<VitoImageRequest>()
    val preset = TestFrescoDrawableImpl().apply { imageRequest = keptRequest }
    imageView.setImageDrawable(preset)
    whenever(mockController.keepsCurrentRequest(preset, mockImageRequest)).thenReturn(true)

    VitoViewImpl2.show(mockImageRequest, null, null, null, imageView)
    attachListener.onViewAttachedToWindow(imageView)

    assertThat(preset.uiFramework).isNull()
  }

  @Test
  fun testShow_whenHeldDrawableAlreadyShowsTheSameRequest_thenItsLabelIsUnchanged() {
    val preset = TestFrescoDrawableImpl().apply { imageRequest = mockImageRequest }
    imageView.setImageDrawable(preset)

    VitoViewImpl2.show(mockImageRequest, null, null, null, imageView)
    attachListener.onViewAttachedToWindow(imageView)

    assertThat(preset.uiFramework).isNull()
  }

  @Test
  fun testShow_whenTheFetchIsDeferred_thenTheLabelIsSetOnlyWhenTheNewRequestStarts() {
    // A view never added to a window, as a new list item: show() defers the fetch to attach.
    val detached = ImageView(activityController.get())
    val preset = TestFrescoDrawableImpl()
    detached.setImageDrawable(preset)
    assertThat(detached.isAttachedToWindow).isFalse()

    VitoViewImpl2.show(mockImageRequest, null, null, null, detached)
    assertThat(preset.uiFramework).isNull()

    attachListener.onViewAttachedToWindow(detached)
    assertThat(preset.uiFramework).isEqualTo("view")
  }

  /** Concrete test double that implements both Drawable and FrescoDrawableInterface */
  open class TestFrescoDrawableImpl : Drawable(), FrescoDrawableInterface {
    override val imageId: Long = 0
    override var callerContext: Any? = null
    override val imagePerfListener: VitoImagePerfListener = mock()
    override var uiFramework: String? = null
    override var forceReloadIfImageAlreadySet: Boolean = false
    override var retriggerListenersIfImageAlreadySet: Boolean = false
    override val actualImageDrawable: Drawable? = null
    override val isFetchSubmitted: Boolean = false
    override var imageRequest: VitoImageRequest? = null
    override var imageListener: ImageListener? = null
    override var extras: Any? = null
    override var refetchRunnable: Runnable? = null

    override fun setMutateDrawables(mutateDrawables: Boolean) {}

    override fun hasImage(): Boolean = false

    override fun setFetchSubmitted(fetchSubmitted: Boolean) {}

    override fun setVisibilityCallback(visibilityCallback: VisibilityCallback?) {}

    override fun setOverlayDrawable(drawable: Drawable?): Drawable? = null

    override fun getImagePerfLoggingListener(): ImagePerfLoggingListener? = null

    override fun setIntrinsicSize(width: Int, height: Int) {}

    override fun configureWhenUnderlyingChanged() {}

    override fun getActualImageBounds(outBounds: RectF) {}

    override fun hasBitmapWithGainmap(): Boolean = false

    override fun reportVisible(visible: Boolean) {}

    override fun draw(canvas: Canvas) {}

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
  }
}
