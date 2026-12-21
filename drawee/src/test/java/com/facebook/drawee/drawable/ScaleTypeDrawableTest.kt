/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.drawee.drawable

import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import com.facebook.common.internal.Suppliers
import com.facebook.drawee.drawable.ScalingUtils.StatefulScaleType
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.reset
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when` as whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScaleTypeDrawableTest {

  private val underlyingDrawable = mock(Drawable::class.java)
  private val focusPoint = PointF(0.1f, 0.4f)
  private val callback = mock(Drawable.Callback::class.java)
  private val viewBounds = Rect(10, 10, 410, 310)
  private lateinit var scaleTypeDrawable: ScaleTypeDrawable

  @Before
  fun setUp() {
    ScaleTypeDrawable.fixStatefulScaleTypeExactSizeBounds = Suppliers.BOOLEAN_FALSE
    scaleTypeDrawable = ScaleTypeDrawable(underlyingDrawable, ScalingUtils.ScaleType.CENTER)
    scaleTypeDrawable.callback = callback
  }

  @After
  fun tearDown() {
    ScaleTypeDrawable.fixStatefulScaleTypeExactSizeBounds = Suppliers.BOOLEAN_FALSE
  }

  @Test
  fun testIntrinsicDimensions() {
    whenever(underlyingDrawable.intrinsicWidth).thenReturn(100)
    whenever(underlyingDrawable.intrinsicHeight).thenReturn(200)
    assertThat(scaleTypeDrawable.intrinsicWidth).isEqualTo(100)
    assertThat(scaleTypeDrawable.intrinsicHeight).isEqualTo(200)
  }

  @Test
  fun testBasics() {
    // initial state
    assertThat(scaleTypeDrawable.current).isEqualTo(underlyingDrawable)
    assertThat(scaleTypeDrawable.scaleType).isEqualTo(ScalingUtils.ScaleType.CENTER)
    assertThat(scaleTypeDrawable.focusPoint).isNull()

    scaleTypeDrawable.scaleType = ScalingUtils.ScaleType.FIT_XY
    assertThat(scaleTypeDrawable.scaleType).isEqualTo(ScalingUtils.ScaleType.FIT_XY)

    scaleTypeDrawable.scaleType = ScalingUtils.ScaleType.FOCUS_CROP
    assertThat(scaleTypeDrawable.scaleType).isEqualTo(ScalingUtils.ScaleType.FOCUS_CROP)

    scaleTypeDrawable.focusPoint = focusPoint
    AndroidGraphicsTestUtils.assertEquals(focusPoint, scaleTypeDrawable.focusPoint!!, 0f)
  }

  @Test
  fun testConfigureBounds_NoIntrinsicDimensions() {
    testConfigureBounds_NoIntrinsicDimensions(ScalingUtils.ScaleType.FIT_XY, viewBounds)
    testConfigureBounds_NoIntrinsicDimensions(ScalingUtils.ScaleType.FIT_START, viewBounds)
    testConfigureBounds_NoIntrinsicDimensions(ScalingUtils.ScaleType.FIT_CENTER, viewBounds)
    testConfigureBounds_NoIntrinsicDimensions(ScalingUtils.ScaleType.FIT_END, viewBounds)
    testConfigureBounds_NoIntrinsicDimensions(ScalingUtils.ScaleType.CENTER, viewBounds)
    testConfigureBounds_NoIntrinsicDimensions(ScalingUtils.ScaleType.CENTER_INSIDE, viewBounds)
    testConfigureBounds_NoIntrinsicDimensions(ScalingUtils.ScaleType.CENTER_CROP, viewBounds)
    testConfigureBounds_NoIntrinsicDimensions(ScalingUtils.ScaleType.FOCUS_CROP, viewBounds)
  }

  private fun testConfigureBounds_NoIntrinsicDimensions(
      scaleType: ScalingUtils.ScaleType,
      viewBounds: Rect,
  ) {
    scaleTypeDrawable.scaleType = scaleType
    scaleTypeDrawable.bounds = viewBounds
    reset(underlyingDrawable)
    whenever(underlyingDrawable.intrinsicWidth).thenReturn(-1)
    whenever(underlyingDrawable.intrinsicHeight).thenReturn(-1)
    scaleTypeDrawable.configureBounds()
    verify(underlyingDrawable).intrinsicWidth
    verify(underlyingDrawable).intrinsicHeight
    verify(underlyingDrawable).bounds = viewBounds
    assertThat(scaleTypeDrawable.mDrawMatrix).isNull()
    verifyNoMoreInteractions(underlyingDrawable)
  }

  @Test
  fun testConfigureBounds_SameAsView() {
    testConfigureBounds_SameAsView(ScalingUtils.ScaleType.FIT_XY, viewBounds)
    testConfigureBounds_SameAsView(ScalingUtils.ScaleType.FIT_START, viewBounds)
    testConfigureBounds_SameAsView(ScalingUtils.ScaleType.FIT_CENTER, viewBounds)
    testConfigureBounds_SameAsView(ScalingUtils.ScaleType.FIT_END, viewBounds)
    testConfigureBounds_SameAsView(ScalingUtils.ScaleType.CENTER, viewBounds)
    testConfigureBounds_SameAsView(ScalingUtils.ScaleType.CENTER_INSIDE, viewBounds)
    testConfigureBounds_SameAsView(ScalingUtils.ScaleType.CENTER_CROP, viewBounds)
    testConfigureBounds_SameAsView(ScalingUtils.ScaleType.FOCUS_CROP, viewBounds)
  }

  private fun testConfigureBounds_SameAsView(scaleType: ScalingUtils.ScaleType, viewBounds: Rect) {
    scaleTypeDrawable.scaleType = scaleType
    scaleTypeDrawable.bounds = viewBounds
    reset(underlyingDrawable)
    whenever(underlyingDrawable.intrinsicWidth).thenReturn(viewBounds.width())
    whenever(underlyingDrawable.intrinsicHeight).thenReturn(viewBounds.height())
    scaleTypeDrawable.configureBounds()
    verify(underlyingDrawable).intrinsicWidth
    verify(underlyingDrawable).intrinsicHeight
    verify(underlyingDrawable).bounds = viewBounds
    assertThat(scaleTypeDrawable.mDrawMatrix).isNull()
    verifyNoMoreInteractions(underlyingDrawable)
  }

  @Test
  fun testConfigureBounds_SameAsView_StatefulScaleTypeUsesFastPathWhenFixDisabled() {
    val scaleType = TestStatefulScaleType()
    whenever(underlyingDrawable.intrinsicWidth).thenReturn(viewBounds.width())
    whenever(underlyingDrawable.intrinsicHeight).thenReturn(viewBounds.height())

    scaleTypeDrawable.scaleType = scaleType
    scaleTypeDrawable.bounds = viewBounds

    assertThat(scaleType.parentBounds.isEmpty).isTrue
    assertThat(scaleType.transformCallCount).isEqualTo(1)
    assertThat(scaleTypeDrawable.mDrawMatrix).isNull()
  }

  @Test
  fun testConfigureBounds_SameAsView_StatefulScaleTypeReceivesBoundsWhenFixEnabled() {
    val scaleType = TestStatefulScaleType()
    whenever(underlyingDrawable.intrinsicWidth).thenReturn(viewBounds.width())
    whenever(underlyingDrawable.intrinsicHeight).thenReturn(viewBounds.height())
    ScaleTypeDrawable.fixStatefulScaleTypeExactSizeBounds = Suppliers.BOOLEAN_TRUE

    scaleTypeDrawable.scaleType = scaleType
    assertThat(scaleType.parentBounds.isEmpty).isTrue

    scaleTypeDrawable.bounds = viewBounds

    assertThat(scaleType.parentBounds).isEqualTo(viewBounds)
    assertThat(scaleType.transformCallCount).isEqualTo(2)
    assertThat(scaleTypeDrawable.mDrawMatrix).isNotNull
  }

  @Test
  fun testConfigureBounds_FIT_XY() {
    scaleTypeDrawable.scaleType = ScalingUtils.ScaleType.FIT_XY
    scaleTypeDrawable.bounds = viewBounds
    reset(underlyingDrawable)
    whenever(underlyingDrawable.intrinsicWidth).thenReturn(40)
    whenever(underlyingDrawable.intrinsicHeight).thenReturn(30)
    scaleTypeDrawable.configureBounds()
    verify(underlyingDrawable).intrinsicWidth
    verify(underlyingDrawable).intrinsicHeight
    verify(underlyingDrawable).bounds = viewBounds
    assertThat(scaleTypeDrawable.mDrawMatrix).isNull()
    verifyNoMoreInteractions(underlyingDrawable)
  }

  /**
   * Underlying drawable's aspect ratio is bigger than view's, so it has to be slided horizontally
   * after scaling.
   */
  @Test
  fun testConfigureBounds_CENTER_CROP_H() {
    val bounds = Rect(10, 10, 410, 310)
    val width = 400
    val height = 200
    val expectedMatrix = Matrix()
    expectedMatrix.setScale(1.5f, 1.5f)
    expectedMatrix.postTranslate(-89f, 10f)
    testConfigureBounds(
        bounds,
        width,
        height,
        ScalingUtils.ScaleType.CENTER_CROP,
        null,
        expectedMatrix,
    )
  }

  /**
   * Underlying drawable's aspect ratio is smaller than view's, so it has to be slided vertically
   * after scaling.
   */
  @Test
  fun testConfigureBounds_CENTER_CROP_V() {
    val bounds = Rect(10, 10, 410, 310)
    val width = 200
    val height = 300
    val expectedMatrix = Matrix()
    expectedMatrix.setScale(2.0f, 2.0f)
    expectedMatrix.postTranslate(10f, -139f)
    testConfigureBounds(
        bounds,
        width,
        height,
        ScalingUtils.ScaleType.CENTER_CROP,
        null,
        expectedMatrix,
    )
  }

  /**
   * Underlying drawable's aspect ratio is bigger than view's, so it has to be slided horizontally
   * after scaling. Focus point is too much left, so it cannot be completely centered. Left-most
   * part of the image is displayed.
   */
  @Test
  fun testConfigureBounds_FOCUS_CROP_HL() {
    val bounds = Rect(10, 10, 410, 310)
    val width = 400
    val height = 200
    val focusPoint = PointF(0.1f, 0.5f)
    val expectedMatrix = Matrix()
    expectedMatrix.setScale(1.5f, 1.5f)
    expectedMatrix.postTranslate(10f, 10f)
    testConfigureBounds(
        bounds,
        width,
        height,
        ScalingUtils.ScaleType.FOCUS_CROP,
        focusPoint,
        expectedMatrix,
    )
  }

  /**
   * Underlying drawable's aspect ratio is bigger than view's, so it has to be slided horizontally
   * after scaling. Focus point is at 40% and it can be completely centered.
   */
  @Test
  fun testConfigureBounds_FOCUS_CROP_HC() {
    val bounds = Rect(10, 10, 410, 310)
    val width = 400
    val height = 200
    val focusPoint = PointF(0.40f, 0.5f)
    val expectedMatrix = Matrix()
    expectedMatrix.setScale(1.5f, 1.5f)
    expectedMatrix.postTranslate(-29f, 10f)
    testConfigureBounds(
        bounds,
        width,
        height,
        ScalingUtils.ScaleType.FOCUS_CROP,
        focusPoint,
        expectedMatrix,
    )
  }

  /**
   * Underlying drawable's aspect ratio is bigger than view's, so it has to be slided horizontally
   * after scaling. Focus point is too much right, so it cannot be completely centered. Right-most
   * part of the image is displayed.
   */
  @Test
  fun testConfigureBounds_FOCUS_CROP_HR() {
    val bounds = Rect(10, 10, 410, 310)
    val width = 400
    val height = 200
    val focusPoint = PointF(0.9f, 0.5f)
    val expectedMatrix = Matrix()
    expectedMatrix.setScale(1.5f, 1.5f)
    expectedMatrix.postTranslate(-189f, 10f)
    testConfigureBounds(
        bounds,
        width,
        height,
        ScalingUtils.ScaleType.FOCUS_CROP,
        focusPoint,
        expectedMatrix,
    )
  }

  /**
   * Underlying drawable's aspect ratio is smaller than view's, so it has to be slided vertically
   * after scaling. Focus point is too much top, so it cannot be completely centered. Top-most part
   * of the image is displayed.
   */
  @Test
  fun testConfigureBounds_FOCUS_CROP_VT() {
    val bounds = Rect(10, 10, 410, 310)
    val width = 200
    val height = 300
    val focusPoint = PointF(0.5f, 0.1f)
    val expectedMatrix = Matrix()
    expectedMatrix.setScale(2.0f, 2.0f)
    expectedMatrix.postTranslate(10f, 10f)
    testConfigureBounds(
        bounds,
        width,
        height,
        ScalingUtils.ScaleType.FOCUS_CROP,
        focusPoint,
        expectedMatrix,
    )
  }

  /**
   * Underlying drawable's aspect ratio is smaller than view's, so it has to be slided vertically
   * after scaling. Focus point is at 40% and it can be completely centered.
   */
  @Test
  fun testConfigureBounds_FOCUS_CROP_VC() {
    val bounds = Rect(10, 10, 410, 310)
    val width = 200
    val height = 300
    val focusPoint = PointF(0.5f, 0.4f)
    val expectedMatrix = Matrix()
    expectedMatrix.setScale(2.0f, 2.0f)
    expectedMatrix.postTranslate(10f, -79f)
    testConfigureBounds(
        bounds,
        width,
        height,
        ScalingUtils.ScaleType.FOCUS_CROP,
        focusPoint,
        expectedMatrix,
    )
    // expected bounds of the actual image after the scaling has been performed (without cropping)
    testActualImageBounds(RectF(10f, -79f, 410f, 521f))
  }

  /**
   * Underlying drawable's aspect ratio is smaller than view's, so it has to be slided vertically
   * after scaling. Focus point is too much bottom, so it cannot be completely centered. Bottom-most
   * part of the image is displayed.
   */
  @Test
  fun testConfigureBounds_FOCUS_CROP_VB() {
    val bounds = Rect(10, 10, 410, 310)
    val width = 200
    val height = 300
    val focusPoint = PointF(0.5f, 0.9f)
    val expectedMatrix = Matrix()
    expectedMatrix.setScale(2.0f, 2.0f)
    expectedMatrix.postTranslate(10f, -289f)
    testConfigureBounds(
        bounds,
        width,
        height,
        ScalingUtils.ScaleType.FOCUS_CROP,
        focusPoint,
        expectedMatrix,
    )
  }

  @Test
  fun testConfigureBoundsNoOpWhenScaleTypeNotChanged() {
    val bounds = Rect(10, 10, 410, 310)
    val width = 200
    val height = 300
    val focusPoint = PointF(0.5f, 0.9f)
    val expectedMatrix = Matrix()
    expectedMatrix.setScale(2.0f, 2.0f)
    expectedMatrix.postTranslate(10f, -289f)
    testConfigureBounds(
        bounds,
        width,
        height,
        ScalingUtils.ScaleType.FOCUS_CROP,
        focusPoint,
        expectedMatrix,
    )

    scaleTypeDrawable.scaleType = ScalingUtils.ScaleType.FOCUS_CROP
    verifyNoMoreInteractions(underlyingDrawable)
  }

  private fun testConfigureBounds(
      viewBounds: Rect,
      underlyingWidth: Int,
      underlyingHeight: Int,
      scaleType: ScalingUtils.ScaleType,
      focusPoint: PointF?,
      expectedMatrix: Matrix,
  ) {
    scaleTypeDrawable.scaleType = scaleType
    if (focusPoint != null) {
      scaleTypeDrawable.focusPoint = focusPoint
    }
    scaleTypeDrawable.bounds = viewBounds
    reset(underlyingDrawable)
    whenever(underlyingDrawable.intrinsicWidth).thenReturn(underlyingWidth)
    whenever(underlyingDrawable.intrinsicHeight).thenReturn(underlyingHeight)
    scaleTypeDrawable.configureBounds()
    verify(underlyingDrawable).intrinsicWidth
    verify(underlyingDrawable).intrinsicHeight
    verify(underlyingDrawable).setBounds(0, 0, underlyingWidth, underlyingHeight)
    AndroidGraphicsTestUtils.assertEquals(expectedMatrix, scaleTypeDrawable.mDrawMatrix!!)
    verifyNoMoreInteractions(underlyingDrawable)
  }

  private fun testActualImageBounds(expectedActualImageBounds: RectF) {
    // TODO(5469563): enable this once we have a decent implementation of ShadowMatrix
    // RectF actualImageBounds = new RectF();
    // mScaleTypeDrawable.getTransformedBounds(actualImageBounds);
    // Assert.assertEquals(expectedActualImageBounds, actualImageBounds);
  }

  private class TestStatefulScaleType : ScalingUtils.ScaleType, StatefulScaleType {
    val parentBounds: Rect = Rect()
    var transformCallCount: Int = 0

    override fun getTransform(
        outTransform: Matrix,
        parentBounds: Rect,
        childWidth: Int,
        childHeight: Int,
        focusX: Float,
        focusY: Float,
    ): Matrix {
      transformCallCount++
      this.parentBounds.set(parentBounds)
      return ScalingUtils.ScaleType.FIT_XY.getTransform(
          outTransform,
          parentBounds,
          childWidth,
          childHeight,
          focusX,
          focusY,
      )
    }

    override fun getDescription(): String = "test_stateful"

    override fun getState(): Any = "state"
  }
}
