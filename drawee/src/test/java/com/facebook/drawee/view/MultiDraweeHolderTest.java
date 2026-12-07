/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.drawee.view;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** Tests for {@link MultiDraweeHolder} */
@RunWith(RobolectricTestRunner.class)
public class MultiDraweeHolderTest {

  MultiDraweeHolder mMultiHolder;
  DraweeHolder mHolder1;
  DraweeHolder mHolder2;
  DraweeHolder mHolder3;

  @Before
  public void setUp() {
    mMultiHolder = new MultiDraweeHolder();
    mHolder1 = mock(DraweeHolder.class);
    mHolder2 = mock(DraweeHolder.class);
    mHolder3 = mock(DraweeHolder.class);

    mMultiHolder.add(mHolder1);
    mMultiHolder.add(mHolder2);
    mMultiHolder.add(mHolder3);
  }

  @Test
  public void testAttaching() {
    mMultiHolder.onAttach();
    verify(mHolder1).onAttach();
    verify(mHolder2).onAttach();
    verify(mHolder3).onAttach();
    mMultiHolder.onDetach();
    verify(mHolder1).onDetach();
    verify(mHolder2).onDetach();
    verify(mHolder3).onDetach();
  }

  @Test
  public void testTouchEvent_Handled() {
    MotionEvent event = mock(MotionEvent.class);
    when(mHolder1.onTouchEvent(event)).thenReturn(false);
    when(mHolder2.onTouchEvent(event)).thenReturn(true);
    when(mHolder3.onTouchEvent(event)).thenReturn(true);
    boolean ret = mMultiHolder.onTouchEvent(event);
    assertThat(ret).isEqualTo(true);
    verify(mHolder1).onTouchEvent(event);
    verify(mHolder2).onTouchEvent(event);
    verify(mHolder3, never()).onTouchEvent(event);
  }

  @Test
  public void testTouchEvent_NotHandled() {
    MotionEvent event = mock(MotionEvent.class);
    when(mHolder1.onTouchEvent(event)).thenReturn(false);
    when(mHolder2.onTouchEvent(event)).thenReturn(false);
    when(mHolder3.onTouchEvent(event)).thenReturn(false);
    boolean ret = mMultiHolder.onTouchEvent(event);
    assertThat(ret).isEqualTo(false);
    verify(mHolder1).onTouchEvent(event);
    verify(mHolder2).onTouchEvent(event);
    verify(mHolder3).onTouchEvent(event);
  }

  @Test
  public void testClear_Detached() {
    assertThat(mMultiHolder.mHolders.size()).isEqualTo(3);
    mMultiHolder.clear();
    assertThat(mMultiHolder.mHolders.isEmpty()).isTrue();
  }

  @Test
  public void testClear_Attached() {
    mMultiHolder.onAttach();
    reset(mHolder1, mHolder2, mHolder3);

    assertThat(mMultiHolder.mHolders.size()).isEqualTo(3);
    mMultiHolder.clear();
    assertThat(mMultiHolder.mHolders.isEmpty()).isTrue();

    verify(mHolder1).onDetach();
    verify(mHolder2).onDetach();
    verify(mHolder2).onDetach();
  }

  @Test
  public void testAdd_Detached() {
    mMultiHolder.clear();
    reset(mHolder1, mHolder2, mHolder3);

    assertThat(mMultiHolder.mHolders.size()).isEqualTo(0);
    mMultiHolder.add(mHolder1);
    assertThat(mMultiHolder.mHolders.size()).isEqualTo(1);
    assertThat(mMultiHolder.mHolders.get(0)).isEqualTo(mHolder1);
    mMultiHolder.add(1, mHolder3);
    assertThat(mMultiHolder.mHolders.size()).isEqualTo(2);
    assertThat(mMultiHolder.mHolders.get(0)).isEqualTo(mHolder1);
    assertThat(mMultiHolder.mHolders.get(1)).isEqualTo(mHolder3);
    mMultiHolder.add(1, mHolder2);
    assertThat(mMultiHolder.mHolders.size()).isEqualTo(3);
    assertThat(mMultiHolder.mHolders.get(0)).isEqualTo(mHolder1);
    assertThat(mMultiHolder.mHolders.get(1)).isEqualTo(mHolder2);
    assertThat(mMultiHolder.mHolders.get(2)).isEqualTo(mHolder3);

    verify(mHolder1, never()).onAttach();
    verify(mHolder2, never()).onAttach();
    verify(mHolder3, never()).onAttach();
  }

  @Test
  public void testAdd_Attached() {
    mMultiHolder.clear();
    mMultiHolder.onAttach();
    reset(mHolder1, mHolder2, mHolder3);

    assertThat(mMultiHolder.mHolders.size()).isEqualTo(0);
    mMultiHolder.add(mHolder1);
    assertThat(mMultiHolder.mHolders.get(0)).isEqualTo(mHolder1);
    mMultiHolder.add(1, mHolder3);
    assertThat(mMultiHolder.mHolders.get(0)).isEqualTo(mHolder1);
    assertThat(mMultiHolder.mHolders.get(1)).isEqualTo(mHolder3);
    mMultiHolder.add(1, mHolder2);
    assertThat(mMultiHolder.mHolders.size()).isEqualTo(3);
    assertThat(mMultiHolder.mHolders.get(0)).isEqualTo(mHolder1);
    assertThat(mMultiHolder.mHolders.get(1)).isEqualTo(mHolder2);
    assertThat(mMultiHolder.mHolders.get(2)).isEqualTo(mHolder3);

    verify(mHolder1).onAttach();
    verify(mHolder2).onAttach();
    verify(mHolder3).onAttach();
  }

  @Test
  public void testRemove_Detached() {
    assertThat(mMultiHolder.mHolders.size()).isEqualTo(3);
    assertThat(mMultiHolder.mHolders.get(0)).isEqualTo(mHolder1);
    assertThat(mMultiHolder.mHolders.get(1)).isEqualTo(mHolder2);
    assertThat(mMultiHolder.mHolders.get(2)).isEqualTo(mHolder3);
    mMultiHolder.remove(1);
    assertThat(mMultiHolder.mHolders.size()).isEqualTo(2);
    assertThat(mMultiHolder.mHolders.get(0)).isEqualTo(mHolder1);
    assertThat(mMultiHolder.mHolders.get(1)).isEqualTo(mHolder3);
    mMultiHolder.remove(1);
    assertThat(mMultiHolder.mHolders.size()).isEqualTo(1);
    assertThat(mMultiHolder.mHolders.get(0)).isEqualTo(mHolder1);
    mMultiHolder.remove(0);
    assertThat(mMultiHolder.mHolders.size()).isEqualTo(0);
  }

  @Test
  public void testRemove_attached() {
    mMultiHolder.onAttach();
    reset(mHolder1, mHolder2, mHolder3);

    assertThat(mMultiHolder.mHolders.size()).isEqualTo(3);
    assertThat(mMultiHolder.mHolders.get(0)).isEqualTo(mHolder1);
    assertThat(mMultiHolder.mHolders.get(1)).isEqualTo(mHolder2);
    assertThat(mMultiHolder.mHolders.get(2)).isEqualTo(mHolder3);
    mMultiHolder.remove(1);
    assertThat(mMultiHolder.mHolders.size()).isEqualTo(2);
    assertThat(mMultiHolder.mHolders.get(0)).isEqualTo(mHolder1);
    assertThat(mMultiHolder.mHolders.get(1)).isEqualTo(mHolder3);
    mMultiHolder.remove(1);
    assertThat(mMultiHolder.mHolders.size()).isEqualTo(1);
    assertThat(mMultiHolder.mHolders.get(0)).isEqualTo(mHolder1);
    mMultiHolder.remove(0);
    assertThat(mMultiHolder.mHolders.size()).isEqualTo(0);

    verify(mHolder1).onDetach();
    verify(mHolder2).onDetach();
    verify(mHolder3).onDetach();
  }

  @Test
  public void testGet() {
    assertThat(mMultiHolder.get(0)).isEqualTo(mHolder1);
    assertThat(mMultiHolder.get(1)).isEqualTo(mHolder2);
    assertThat(mMultiHolder.get(2)).isEqualTo(mHolder3);
  }

  @Test
  public void testDraw() {
    Canvas canvas = mock(Canvas.class);
    Drawable drawable1 = mock(Drawable.class);
    Drawable drawable2 = mock(Drawable.class);
    Drawable drawable3 = mock(Drawable.class);
    when(mHolder1.getTopLevelDrawable()).thenReturn(drawable1);
    when(mHolder2.getTopLevelDrawable()).thenReturn(drawable2);
    when(mHolder3.getTopLevelDrawable()).thenReturn(drawable3);

    mMultiHolder.draw(canvas);

    verify(drawable1).draw(canvas);
    verify(drawable2).draw(canvas);
    verify(drawable3).draw(canvas);
  }

  @Test
  public void testVerifyDrawable() {
    Drawable drawable1 = mock(Drawable.class);
    Drawable drawable2 = mock(Drawable.class);
    when(mHolder1.getTopLevelDrawable()).thenReturn(drawable1);
    assertThat(mMultiHolder.verifyDrawable(drawable1)).isTrue();
    assertThat(mMultiHolder.verifyDrawable(drawable2)).isFalse();
  }
}
