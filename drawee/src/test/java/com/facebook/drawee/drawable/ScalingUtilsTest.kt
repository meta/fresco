/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.drawee.drawable

import android.graphics.Matrix
import android.graphics.Rect
import org.assertj.core.api.Assertions.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Tests for scale type calculations. */
@RunWith(RobolectricTestRunner::class)
class ScalingUtilsTest {

  private val expectedMatrix = Matrix()
  private val actualMatrix = Matrix()
  private val parentBounds = Rect(10, 15, 410, 315)

  @Before fun setUp() {}

  @Test
  fun testFitXY() {
    test(1.60f, 2.00f, 10f, 15f, 250, 150, ScalingUtils.ScaleType.FIT_XY)
    test(0.50f, 1.50f, 10f, 15f, 800, 200, ScalingUtils.ScaleType.FIT_XY)
    test(0.50f, 0.75f, 10f, 15f, 800, 400, ScalingUtils.ScaleType.FIT_XY)
    test(2.00f, 2.00f, 10f, 15f, 200, 150, ScalingUtils.ScaleType.FIT_XY)
    test(1.00f, 1.00f, 10f, 15f, 400, 300, ScalingUtils.ScaleType.FIT_XY)
    test(0.50f, 0.50f, 10f, 15f, 800, 600, ScalingUtils.ScaleType.FIT_XY)
    test(2.00f, 1.50f, 10f, 15f, 200, 200, ScalingUtils.ScaleType.FIT_XY)
    test(2.00f, 0.75f, 10f, 15f, 200, 400, ScalingUtils.ScaleType.FIT_XY)
    test(0.80f, 0.75f, 10f, 15f, 500, 400, ScalingUtils.ScaleType.FIT_XY)
  }

  @Test
  fun testFitStart() {
    test(1.60f, 1.60f, 10f, 15f, 250, 150, ScalingUtils.ScaleType.FIT_START)
    test(0.50f, 0.50f, 10f, 15f, 800, 200, ScalingUtils.ScaleType.FIT_START)
    test(0.50f, 0.50f, 10f, 15f, 800, 400, ScalingUtils.ScaleType.FIT_START)
    test(2.00f, 2.00f, 10f, 15f, 200, 150, ScalingUtils.ScaleType.FIT_START)
    test(1.00f, 1.00f, 10f, 15f, 400, 300, ScalingUtils.ScaleType.FIT_START)
    test(0.50f, 0.50f, 10f, 15f, 800, 600, ScalingUtils.ScaleType.FIT_START)
    test(1.50f, 1.50f, 10f, 15f, 200, 200, ScalingUtils.ScaleType.FIT_START)
    test(0.75f, 0.75f, 10f, 15f, 200, 400, ScalingUtils.ScaleType.FIT_START)
    test(0.75f, 0.75f, 10f, 15f, 500, 400, ScalingUtils.ScaleType.FIT_START)
  }

  @Test
  fun testFitCenter() {
    test(1.60f, 1.60f, 10f, 45f, 250, 150, ScalingUtils.ScaleType.FIT_CENTER)
    test(0.50f, 0.50f, 10f, 115f, 800, 200, ScalingUtils.ScaleType.FIT_CENTER)
    test(0.50f, 0.50f, 10f, 65f, 800, 400, ScalingUtils.ScaleType.FIT_CENTER)
    test(2.00f, 2.00f, 10f, 15f, 200, 150, ScalingUtils.ScaleType.FIT_CENTER)
    test(1.00f, 1.00f, 10f, 15f, 400, 300, ScalingUtils.ScaleType.FIT_CENTER)
    test(0.50f, 0.50f, 10f, 15f, 800, 600, ScalingUtils.ScaleType.FIT_CENTER)
    test(1.50f, 1.50f, 60f, 15f, 200, 200, ScalingUtils.ScaleType.FIT_CENTER)
    test(0.75f, 0.75f, 135f, 15f, 200, 400, ScalingUtils.ScaleType.FIT_CENTER)
    test(0.75f, 0.75f, 23f, 15f, 500, 400, ScalingUtils.ScaleType.FIT_CENTER)
  }

  @Test
  fun testFitEnd() {
    test(1.60f, 1.60f, 10f, 75f, 250, 150, ScalingUtils.ScaleType.FIT_END)
    test(0.50f, 0.50f, 10f, 215f, 800, 200, ScalingUtils.ScaleType.FIT_END)
    test(0.50f, 0.50f, 10f, 115f, 800, 400, ScalingUtils.ScaleType.FIT_END)
    test(2.00f, 2.00f, 10f, 15f, 200, 150, ScalingUtils.ScaleType.FIT_END)
    test(1.00f, 1.00f, 10f, 15f, 400, 300, ScalingUtils.ScaleType.FIT_END)
    test(0.50f, 0.50f, 10f, 15f, 800, 600, ScalingUtils.ScaleType.FIT_END)
    test(1.50f, 1.50f, 110f, 15f, 200, 200, ScalingUtils.ScaleType.FIT_END)
    test(0.75f, 0.75f, 260f, 15f, 200, 400, ScalingUtils.ScaleType.FIT_END)
    test(0.75f, 0.75f, 35f, 15f, 500, 400, ScalingUtils.ScaleType.FIT_END)
  }

  @Test
  fun testCenter() {
    test(1.00f, 1.00f, 85f, 90f, 250, 150, ScalingUtils.ScaleType.CENTER)
    test(1.00f, 1.00f, -189f, 65f, 800, 200, ScalingUtils.ScaleType.CENTER)
    test(1.00f, 1.00f, -189f, -34f, 800, 400, ScalingUtils.ScaleType.CENTER)
    test(1.00f, 1.00f, 110f, 90f, 200, 150, ScalingUtils.ScaleType.CENTER)
    test(1.00f, 1.00f, 10f, 15f, 400, 300, ScalingUtils.ScaleType.CENTER)
    test(1.00f, 1.00f, -189f, -134f, 800, 600, ScalingUtils.ScaleType.CENTER)
    test(1.00f, 1.00f, 110f, 65f, 200, 200, ScalingUtils.ScaleType.CENTER)
    test(1.00f, 1.00f, 110f, -34f, 200, 400, ScalingUtils.ScaleType.CENTER)
    test(1.00f, 1.00f, -39f, -34f, 500, 400, ScalingUtils.ScaleType.CENTER)
  }

  @Test
  fun testCenterInside() {
    test(1.00f, 1.00f, 85f, 90f, 250, 150, ScalingUtils.ScaleType.CENTER_INSIDE)
    test(0.50f, 0.50f, 10f, 115f, 800, 200, ScalingUtils.ScaleType.CENTER_INSIDE)
    test(0.50f, 0.50f, 10f, 65f, 800, 400, ScalingUtils.ScaleType.CENTER_INSIDE)
    test(1.00f, 1.00f, 110f, 90f, 200, 150, ScalingUtils.ScaleType.CENTER_INSIDE)
    test(1.00f, 1.00f, 10f, 15f, 400, 300, ScalingUtils.ScaleType.CENTER_INSIDE)
    test(0.50f, 0.50f, 10f, 15f, 800, 600, ScalingUtils.ScaleType.CENTER_INSIDE)
    test(1.00f, 1.00f, 110f, 65f, 200, 200, ScalingUtils.ScaleType.CENTER_INSIDE)
    test(0.75f, 0.75f, 135f, 15f, 200, 400, ScalingUtils.ScaleType.CENTER_INSIDE)
    test(0.75f, 0.75f, 23f, 15f, 500, 400, ScalingUtils.ScaleType.CENTER_INSIDE)
  }

  @Test
  fun testCenterCrop() {
    test(2.00f, 2.00f, -39f, 15f, 250, 150, ScalingUtils.ScaleType.CENTER_CROP)
    test(1.50f, 1.50f, -389f, 15f, 800, 200, ScalingUtils.ScaleType.CENTER_CROP)
    test(0.75f, 0.75f, -89f, 15f, 800, 400, ScalingUtils.ScaleType.CENTER_CROP)
    test(2.00f, 2.00f, 10f, 15f, 200, 150, ScalingUtils.ScaleType.CENTER_CROP)
    test(1.00f, 1.00f, 10f, 15f, 400, 300, ScalingUtils.ScaleType.CENTER_CROP)
    test(0.50f, 0.50f, 10f, 15f, 800, 600, ScalingUtils.ScaleType.CENTER_CROP)
    test(2.00f, 2.00f, 10f, -34f, 200, 200, ScalingUtils.ScaleType.CENTER_CROP)
    test(2.00f, 2.00f, 10f, -234f, 200, 400, ScalingUtils.ScaleType.CENTER_CROP)
    test(0.80f, 0.80f, 10f, 5f, 500, 400, ScalingUtils.ScaleType.CENTER_CROP)
  }

  @Test
  fun testFocusCrop_DefaultFocus() {
    test(2.00f, 2.00f, -39f, 15f, 250, 150, 0.50f, 0.50f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(1.50f, 1.50f, -389f, 15f, 800, 200, 0.50f, 0.50f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(0.75f, 0.75f, -89f, 15f, 800, 400, 0.50f, 0.50f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(2.00f, 2.00f, 10f, 15f, 200, 150, 0.50f, 0.50f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(1.00f, 1.00f, 10f, 15f, 400, 300, 0.50f, 0.50f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(0.50f, 0.50f, 10f, 15f, 800, 600, 0.50f, 0.50f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(2.00f, 2.00f, 10f, -34f, 200, 200, 0.50f, 0.50f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(2.00f, 2.00f, 10f, -234f, 200, 400, 0.50f, 0.50f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(0.80f, 0.80f, 10f, 5f, 500, 400, 0.50f, 0.50f, ScalingUtils.ScaleType.FOCUS_CROP)
  }

  @Test
  fun testFocusCrop_FocusCentered() {
    test(2.00f, 2.00f, -14f, 15f, 250, 150, 0.45f, 0.55f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(1.50f, 1.50f, -329f, 15f, 800, 200, 0.45f, 0.55f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(0.75f, 0.75f, -59f, 15f, 800, 400, 0.45f, 0.55f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(2.00f, 2.00f, 10f, 15f, 200, 150, 0.45f, 0.55f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(1.00f, 1.00f, 10f, 15f, 400, 300, 0.45f, 0.55f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(0.50f, 0.50f, 10f, 15f, 800, 600, 0.45f, 0.55f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(2.00f, 2.00f, 10f, -54f, 200, 200, 0.45f, 0.55f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(2.00f, 2.00f, 10f, -274f, 200, 400, 0.45f, 0.55f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(0.80f, 0.80f, 10f, 2f, 500, 400, 0.45f, 0.51f, ScalingUtils.ScaleType.FOCUS_CROP)
  }

  @Test
  fun testFocusCrop_FocusTopLeft() {
    test(2.00f, 2.00f, 10f, 15f, 250, 150, 0.00f, 0.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(1.50f, 1.50f, 10f, 15f, 800, 200, 0.00f, 0.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(0.75f, 0.75f, 10f, 15f, 800, 400, 0.00f, 0.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(2.00f, 2.00f, 10f, 15f, 200, 150, 0.00f, 0.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(1.00f, 1.00f, 10f, 15f, 400, 300, 0.00f, 0.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(0.50f, 0.50f, 10f, 15f, 800, 600, 0.00f, 0.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(2.00f, 2.00f, 10f, 15f, 200, 200, 0.00f, 0.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(2.00f, 2.00f, 10f, 15f, 200, 400, 0.00f, 0.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(0.80f, 0.80f, 10f, 15f, 500, 400, 0.00f, 0.00f, ScalingUtils.ScaleType.FOCUS_CROP)
  }

  @Test
  fun testFocusCrop_FocusBottomRight() {
    test(2.00f, 2.00f, -89f, 15f, 250, 150, 1.00f, 1.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(1.50f, 1.50f, -789f, 15f, 800, 200, 1.00f, 1.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(0.75f, 0.75f, -189f, 15f, 800, 400, 1.00f, 1.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(2.00f, 2.00f, 10f, 15f, 200, 150, 1.00f, 1.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(1.00f, 1.00f, 10f, 15f, 400, 300, 1.00f, 1.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(0.50f, 0.50f, 10f, 15f, 800, 600, 1.00f, 1.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(2.00f, 2.00f, 10f, -84f, 200, 200, 1.00f, 1.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(2.00f, 2.00f, 10f, -484f, 200, 400, 1.00f, 1.00f, ScalingUtils.ScaleType.FOCUS_CROP)
    test(0.80f, 0.80f, 10f, -4f, 500, 400, 1.00f, 1.00f, ScalingUtils.ScaleType.FOCUS_CROP)
  }

  @Test
  fun testFitBottomStart() {
    test(1.60f, 1.60f, 10f, 75f, 250, 150, ScalingUtils.ScaleType.FIT_BOTTOM_START)
    test(0.50f, 0.50f, 10f, 215f, 800, 200, ScalingUtils.ScaleType.FIT_BOTTOM_START)
    test(0.50f, 0.50f, 10f, 115f, 800, 400, ScalingUtils.ScaleType.FIT_BOTTOM_START)
    test(2.00f, 2.00f, 10f, 15f, 200, 150, ScalingUtils.ScaleType.FIT_BOTTOM_START)
    test(1.00f, 1.00f, 10f, 15f, 400, 300, ScalingUtils.ScaleType.FIT_BOTTOM_START)
    test(0.50f, 0.50f, 10f, 15f, 800, 600, ScalingUtils.ScaleType.FIT_BOTTOM_START)
    test(1.50f, 1.50f, 10f, 15f, 200, 200, ScalingUtils.ScaleType.FIT_BOTTOM_START)
    test(0.75f, 0.75f, 10f, 15f, 200, 400, ScalingUtils.ScaleType.FIT_BOTTOM_START)
    test(0.75f, 0.75f, 10f, 15f, 500, 400, ScalingUtils.ScaleType.FIT_BOTTOM_START)
  }

  private fun test( // expected
      scaleX: Float,
      scaleY: Float,
      translateX: Float,
      translateY: Float, // params
      childWidth: Int,
      childHeight: Int,
      scaleType: ScalingUtils.ScaleType,
  ) {
    test(scaleX, scaleY, translateX, translateY, childWidth, childHeight, 0.5f, 0.5f, scaleType)
  }

  private fun test( // expected
      scaleX: Float,
      scaleY: Float,
      translateX: Float,
      translateY: Float, // params
      childWidth: Int,
      childHeight: Int,
      focusX: Float,
      focusY: Float,
      scaleType: ScalingUtils.ScaleType,
  ) {
    expectedMatrix.reset()
    if (scaleType === ScalingUtils.ScaleType.CENTER) {
      assertThat(scaleX).isEqualTo(1.0f)
      assertThat(scaleY).isEqualTo(1.0f)
      expectedMatrix.setTranslate(translateX, translateY)
    } else {
      createTransform(expectedMatrix, scaleX, scaleY, translateX, translateY)
    }

    actualMatrix.reset()
    scaleType.getTransform(actualMatrix, parentBounds, childWidth, childHeight, focusX, focusY)

    AndroidGraphicsTestUtils.assertEquals(expectedMatrix, actualMatrix)
  }

  companion object {
    private fun createTransform(
        transform: Matrix,
        scaleX: Float,
        scaleY: Float,
        translateX: Float,
        translateY: Float,
    ): Matrix {
      transform.setScale(scaleX, scaleY)
      transform.postTranslate(translateX, translateY)
      return transform
    }
  }
}
