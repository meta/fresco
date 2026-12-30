/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.drawee.drawable

import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.SystemClock
import androidx.annotation.VisibleForTesting

/** Drawable that automatically rotates underlying drawable. */
class AutoRotateDrawable
@JvmOverloads
constructor(
    drawable: Drawable, // Specified duration in milliseconds for one complete rotation.
    private val interval: Int, // Specified rotation direction
    private var clockwise: Boolean = true,
) :
    ForwardingDrawable(checkNotNull(drawable) { "Drawable cannot be null" }),
    Runnable,
    CloneableDrawable {

  // Current angle by which the drawable is rotated.
  @Suppress("NoHungarianNotation") @JvmField @VisibleForTesting var mRotationAngle: Float = 0f

  // Whether we have our next frame scheduled for update
  private var isScheduled = false

  /**
   * Creates a new AutoRotateDrawable with given underlying drawable and interval.
   *
   * @param drawable underlying drawable to apply the rotation to
   * @param mInterval duration in milliseconds of one complete rotation
   * @param mClockwise defines whether the rotation is clockwise or not
   */

  /** Resets to the initial state. */
  fun reset() {
    mRotationAngle = 0f
    isScheduled = false
    unscheduleSelf(this)
    invalidateSelf()
  }

  /** Define whether the rotation is clockwise or not. By default is the rotation clockwise. */
  fun setClockwise(clockwise: Boolean) {
    this.clockwise = clockwise
  }

  override fun draw(canvas: Canvas) {
    val saveCount = canvas.save()

    val bounds = bounds
    val width = bounds.right - bounds.left
    val height = bounds.bottom - bounds.top

    var angle = mRotationAngle
    if (!clockwise) {
      angle = DEGREES_IN_FULL_ROTATION - mRotationAngle
    }
    canvas.rotate(angle, (bounds.left + width / 2).toFloat(), (bounds.top + height / 2).toFloat())
    super.draw(canvas)
    canvas.restoreToCount(saveCount)

    scheduleNextFrame()
  }

  override fun run() {
    isScheduled = false
    mRotationAngle += increment.toFloat()
    invalidateSelf()
  }

  override fun cloneDrawable(): AutoRotateDrawable? {
    val delegateCopy = DrawableUtils.cloneDrawable(drawable)
    return if (delegateCopy == null) {
      null
    } else {
      AutoRotateDrawable(delegateCopy, interval, clockwise)
    }
  }

  /**
   * Schedule the next frame for drawing.
   *
   * Ideally, we'd like to call this from the callback (i.e. `run()`), but if we do there's no place
   * where we can call scheduleNextFrame() for the first time. As a tradeoff, we call this from
   * draw(), which means scheduleNextFrame() could technically be called multiple times for the same
   * frame, so we must handle that gracefully.
   */
  private fun scheduleNextFrame() {
    if (!isScheduled) {
      isScheduled = true
      scheduleSelf(this, SystemClock.uptimeMillis() + FRAME_INTERVAL_MS)
    }
  }

  private val increment: Int
    get() = ((FRAME_INTERVAL_MS.toFloat()) / interval * DEGREES_IN_FULL_ROTATION).toInt()

  companion object {
    private const val DEGREES_IN_FULL_ROTATION = 360
    private const val FRAME_INTERVAL_MS = 20
  }
}
