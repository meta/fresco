/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.fresco.vito.view.impl

import android.app.Activity
import android.widget.ImageView
import com.facebook.fresco.vito.core.FrescoController2
import com.facebook.fresco.vito.core.FrescoVitoConfig
import com.facebook.fresco.vito.core.FrescoVitoPrefetcher
import com.facebook.fresco.vito.core.VitoImagePipeline
import com.facebook.fresco.vito.core.VitoImageRequest
import com.facebook.fresco.vito.provider.components.FrescoVitoComponents
import com.facebook.fresco.vito.provider.setup.FrescoVitoSetup
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * [VitoViewImpl2.show] releases a drawable for an unequal request exactly when
 * [FrescoController2.keepsCurrentRequest] is false. The controller tests check that answer against
 * what their `fetch` does, so a request `VitoView` doesn't release is one the controller keeps.
 */
@RunWith(RobolectricTestRunner::class)
class VitoViewImpl2RequestStabilizerTest {

  private val mockController = mock<FrescoController2>()
  private val testDrawable = VitoViewImpl2Test.TestFrescoDrawableImpl()
  private val currentRequest = mock<VitoImageRequest>()
  private val nextRequest = mock<VitoImageRequest>()
  private lateinit var imageView: ImageView

  @Before
  fun setup() {
    FrescoVitoComponents.resetImplementation()
    val mockSetup = mock<FrescoVitoSetup>()
    whenever(mockSetup.getController()).thenReturn(mockController)
    whenever(mockSetup.getImagePipeline()).thenReturn(mock<VitoImagePipeline>())
    whenever(mockSetup.getPrefetcher()).thenReturn(mock<FrescoVitoPrefetcher>())
    whenever(mockSetup.getConfig()).thenReturn(mock<FrescoVitoConfig>())
    FrescoVitoComponents.setImplementation(mockSetup)
    whenever(mockController.createDrawable<VitoViewImpl2Test.TestFrescoDrawableImpl>(anyOrNull()))
        .thenReturn(testDrawable)

    val activity = Robolectric.buildActivity(Activity::class.java).create().start().resume().get()
    imageView = ImageView(activity)
    activity.setContentView(imageView)
    VitoViewImpl2.show(currentRequest, null, null, null, imageView)
    testDrawable.imageRequest = currentRequest
  }

  @After
  fun teardown() {
    FrescoVitoComponents.resetImplementation()
  }

  @Test
  fun testShow_whenTheControllerKeeps_thenDrawableIsNotReleased() {
    whenever(mockController.keepsCurrentRequest(testDrawable, nextRequest)).thenReturn(true)

    VitoViewImpl2.show(nextRequest, null, null, null, imageView)

    verify(mockController, never()).releaseImmediately(any())
  }

  @Test
  fun testShow_whenTheControllerDoesNotKeep_thenDrawableIsReleased() {
    whenever(mockController.keepsCurrentRequest(testDrawable, nextRequest)).thenReturn(false)

    VitoViewImpl2.show(nextRequest, null, null, null, imageView)

    verify(mockController).releaseImmediately(testDrawable)
  }

  @Test
  fun testDeferredFetch_whenTheKeepIsNoLongerPossible_thenReleasesBeforeFetching() {
    // A detached view defers the fetch until it is attached.
    val detachedView = ImageView(imageView.context)
    VitoViewImpl2.show(currentRequest, null, null, null, detachedView)
    testDrawable.imageRequest = currentRequest
    whenever(mockController.keepsCurrentRequest(testDrawable, nextRequest)).thenReturn(true)

    VitoViewImpl2.show(nextRequest, null, null, null, detachedView)
    verify(mockController, never()).releaseImmediately(any())

    // The kept load fails before the deferred fetch runs.
    whenever(mockController.keepsCurrentRequest(testDrawable, nextRequest)).thenReturn(false)
    testDrawable.refetchRunnable?.run()

    val order = inOrder(mockController)
    order.verify(mockController).releaseImmediately(testDrawable)
    order
        .verify(mockController)
        .fetch(
            drawable = eq(testDrawable),
            imageRequest = eq(nextRequest),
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
  fun testDeferredFetch_whenStillKept_thenDoesNotRelease() {
    val detachedView = ImageView(imageView.context)
    VitoViewImpl2.show(currentRequest, null, null, null, detachedView)
    testDrawable.imageRequest = currentRequest
    whenever(mockController.keepsCurrentRequest(testDrawable, nextRequest)).thenReturn(true)

    VitoViewImpl2.show(nextRequest, null, null, null, detachedView)
    testDrawable.refetchRunnable?.run()

    verify(mockController, never()).releaseImmediately(any())
  }

  @Test
  fun testShow_whenSameRequest_thenTheControllerIsNotAsked() {
    VitoViewImpl2.show(currentRequest, null, null, null, imageView)

    verify(mockController, never()).keepsCurrentRequest(any(), any())
    verify(mockController, never()).releaseImmediately(any())
  }
}
