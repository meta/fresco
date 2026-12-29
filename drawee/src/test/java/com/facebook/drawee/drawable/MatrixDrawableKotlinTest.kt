/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.drawee.drawable

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.drawable.Drawable
import org.assertj.core.api.Assertions.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.reset
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when` as whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MatrixDrawableKotlinTest {

  private lateinit var underlying: Drawable
  private lateinit var canvas: Canvas
  private lateinit var matrix: Matrix
  private lateinit var subject: MatrixDrawable
  private val parentBounds = Rect(0, 0, 400, 300)

  @Before
  fun setUp() {
    underlying = mock(Drawable::class.java)
    canvas = mock(Canvas::class.java)
    matrix = Matrix()
    matrix.setScale(2f, 3f)
    subject = MatrixDrawable(underlying, matrix)
    reset(underlying)
  }

  private fun stubIntrinsic(width: Int, height: Int) {
    whenever(underlying.intrinsicWidth).thenReturn(width)
    whenever(underlying.intrinsicHeight).thenReturn(height)
  }

  private fun assertTransformEquals(expected: Matrix) {
    val actual = Matrix()
    subject.getTransform(actual)
    AndroidGraphicsTestUtils.assertEquals(expected, actual)
  }

  @Test
  fun constructorMatrix_withTranslate_flowsIntoTransform() {
    val translate = Matrix()
    translate.setTranslate(11f, 13f)
    val translated = MatrixDrawable(underlying, translate)
    reset(underlying)
    whenever(underlying.intrinsicWidth).thenReturn(100)
    whenever(underlying.intrinsicHeight).thenReturn(200)
    translated.bounds = parentBounds
    verify(underlying).setBounds(0, 0, 100, 200)
    val actual = Matrix()
    translated.getTransform(actual)
    AndroidGraphicsTestUtils.assertEquals(translate, actual)
  }

  @Test
  fun configureBounds_withValidIntrinsic_setsUnderlyingToIntrinsicSize() {
    stubIntrinsic(100, 200)
    subject.bounds = parentBounds
    verify(underlying).setBounds(0, 0, 100, 200)
    assertTransformEquals(matrix)
  }

  @Test
  fun configureBounds_withNoIntrinsicDimensions_usesParentBounds() {
    stubIntrinsic(-1, -1)
    subject.bounds = parentBounds
    verify(underlying, times(2)).bounds = parentBounds
    assertTransformEquals(Matrix())
  }

  @Test
  fun boundsChange_withNoIntrinsic_updatesUnderlyingToNewBounds() {
    stubIntrinsic(-1, -1)
    subject.bounds = parentBounds
    reset(underlying)
    stubIntrinsic(-1, -1)
    val newBounds = Rect(0, 0, 50, 60)
    subject.bounds = newBounds
    verify(underlying, times(2)).bounds = newBounds
    assertThat(subject.bounds).isEqualTo(newBounds)
  }

  @Test
  fun setMatrix_withValidIntrinsic_updatesTransformToNewMatrix() {
    stubIntrinsic(100, 200)
    subject.bounds = parentBounds
    val newMatrix = Matrix()
    newMatrix.setTranslate(5f, 7f)
    subject.matrix = newMatrix
    assertThat(subject.matrix).isEqualTo(newMatrix)
    assertTransformEquals(newMatrix)
  }

  @Test
  fun setCurrent_withNewDelegate_returnsPreviousDelegate() {
    stubIntrinsic(100, 200)
    subject.bounds = parentBounds
    val newDelegate = mock(Drawable::class.java)
    whenever(newDelegate.intrinsicWidth).thenReturn(10)
    whenever(newDelegate.intrinsicHeight).thenReturn(20)
    val previous = subject.setCurrent(newDelegate)
    assertThat(previous).isEqualTo(underlying)
    assertThat(subject.current).isEqualTo(newDelegate)
    verify(newDelegate).setBounds(0, 0, 10, 20)
  }

  @Test
  fun setCurrent_withNull_clearsDelegateWithoutCrash() {
    stubIntrinsic(100, 200)
    subject.bounds = parentBounds
    val previous = subject.setCurrent(null)
    assertThat(previous).isEqualTo(underlying)
    assertThat(subject.current).isNull()
  }

  @Test
  fun draw_withValidIntrinsic_concatsMatrixAndDrawsDelegate() {
    stubIntrinsic(100, 200)
    subject.bounds = parentBounds
    whenever(canvas.save()).thenReturn(7)
    subject.draw(canvas)
    verify(canvas).save()
    verify(canvas).clipRect(parentBounds)
    verify(canvas).concat(matrix)
    verify(underlying).draw(canvas)
    verify(canvas).restoreToCount(7)
    assertTransformEquals(matrix)
  }

  @Test
  fun draw_withNoIntrinsic_skipsMatrixOpsAndDrawsDelegate() {
    stubIntrinsic(-1, -1)
    subject.bounds = parentBounds
    subject.draw(canvas)
    verify(canvas, never()).save()
    verify(canvas, never()).concat(matrix)
    verify(underlying).draw(canvas)
    assertTransformEquals(Matrix())
  }

  @Test
  fun draw_afterIntrinsicChange_reconfiguresUnderlyingBounds() {
    stubIntrinsic(100, 200)
    subject.bounds = parentBounds
    whenever(canvas.save()).thenReturn(1)
    subject.draw(canvas)
    whenever(underlying.intrinsicWidth).thenReturn(50)
    whenever(underlying.intrinsicHeight).thenReturn(60)
    subject.draw(canvas)
    verify(underlying).setBounds(0, 0, 50, 60)
    assertTransformEquals(matrix)
  }
}
