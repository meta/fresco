/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.common.references;

import static org.assertj.core.api.Assertions.assertThat;

import android.graphics.Bitmap;
import java.io.Closeable;
import java.io.IOException;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mockito;
import org.robolectric.RobolectricTestRunner;

/** Basic tests for shared references */
@RunWith(RobolectricTestRunner.class)
public class CloseableReferenceTest {

  private Closeable mMockCloseable;
  private CloseableReference<Closeable> mCloseableReference;

  @Before
  public void setup() {
    mMockCloseable = Mockito.mock(Closeable.class);
    mCloseableReference = CloseableReference.of(mMockCloseable);
  }

  @Test
  public void testCreation() {
    assertThat(mCloseableReference.getUnderlyingReferenceTestOnly().getRefCountTestOnly())
        .isEqualTo(1);
  }

  @Test
  public void testClone() {
    CloseableReference<Closeable> copy = mCloseableReference.clone();
    assertThat(mCloseableReference.getUnderlyingReferenceTestOnly().getRefCountTestOnly())
        .isEqualTo(2);
    assertThat(copy.getUnderlyingReferenceTestOnly())
        .isSameAs(mCloseableReference.getUnderlyingReferenceTestOnly());
  }

  @Test
  public void testCloseReference() {
    CloseableReference<Closeable> copy = mCloseableReference.clone();
    assertThat(mCloseableReference.getUnderlyingReferenceTestOnly().getRefCountTestOnly())
        .isEqualTo(2);
    copy.close();
    assertThat(mCloseableReference.getUnderlyingReferenceTestOnly().getRefCountTestOnly())
        .isEqualTo(1);
  }

  @Test
  public void testCloseWhenRefcount0() throws IOException {
    mCloseableReference.close();
    assertThat(mCloseableReference.getUnderlyingReferenceTestOnly().getRefCountTestOnly())
        .isEqualTo(0);
    Mockito.verify(mMockCloseable).close();
  }

  @Test
  public void testOfNoOp_null_returnsNull() {
    assertThat(CloseableReference.ofNoOp(null)).isNull();
  }

  @Test
  public void testOfNoOp_returnsNoOpReference() {
    CloseableReference<Closeable> ref = CloseableReference.ofNoOp(mMockCloseable);
    assertThat(ref).isInstanceOf(NoOpCloseableReference.class);
    assertThat(ref.get()).isSameAs(mMockCloseable);
  }

  @Test
  public void testOfNoOp_close_doesNotReleaseValue() throws IOException {
    CloseableReference<Closeable> ref = CloseableReference.ofNoOp(mMockCloseable);
    ref.close();
    ref.close();
    assertThat(ref.isValid()).isTrue();
    assertThat(ref.get()).isSameAs(mMockCloseable);
    Mockito.verify(mMockCloseable, Mockito.never()).close();
  }

  @Test
  public void testOfNoOp_clone_returnsSameReference() {
    CloseableReference<Closeable> ref = CloseableReference.ofNoOp(mMockCloseable);
    assertThat(ref.clone()).isSameAs(ref);
    assertThat(ref.cloneOrNull()).isSameAs(ref);
    assertThat(ref.getUnderlyingReferenceTestOnly().getRefCountTestOnly()).isEqualTo(1);
  }

  @Test
  public void testOf_nonBitmap_withNoOpBitmapRefType_staysDefault() {
    int previous = CloseableReference.getBitmapCloseableRefType();
    CloseableReference.setDisableCloseableReferencesForBitmaps(CloseableReference.REF_TYPE_NOOP);
    try {
      CloseableReference<Closeable> ref = CloseableReference.of(Mockito.mock(Closeable.class));
      assertThat(ref).isInstanceOf(DefaultCloseableReference.class);
      ref.close();
    } finally {
      CloseableReference.setDisableCloseableReferencesForBitmaps(previous);
    }
  }

  @Test
  public void testOf_bitmap_withNoOpBitmapRefType_returnsNoOp() {
    int previous = CloseableReference.getBitmapCloseableRefType();
    CloseableReference.setDisableCloseableReferencesForBitmaps(CloseableReference.REF_TYPE_NOOP);
    try {
      Bitmap bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
      CloseableReference<Bitmap> ref = CloseableReference.of(bitmap, value -> {});
      assertThat(ref).isInstanceOf(NoOpCloseableReference.class);
    } finally {
      CloseableReference.setDisableCloseableReferencesForBitmaps(previous);
    }
  }
}
