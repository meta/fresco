/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.memory

import com.facebook.common.memory.MemoryTrimType
import com.facebook.common.memory.MemoryTrimmableRegistry
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner

/** Tests for [SharedByteArray] */
@RunWith(RobolectricTestRunner::class)
class SharedByteArrayTest {

  private lateinit var array: SharedByteArray

  @Before
  fun setup() {
    array =
        SharedByteArray(
            mock<MemoryTrimmableRegistry>(),
            PoolParams(null, 4, 16, 1),
        )
  }

  @Test
  fun testBasic() {
    assertThat(array.mMinByteArraySize).isEqualTo(4)
    assertThat(array.mMaxByteArraySize).isEqualTo(16)
    assertThat(array.mByteArraySoftRef.get()).isNull()
    assertThat(array.mSemaphore.availablePermits()).isEqualTo(1)
  }

  @Test
  fun testGet() {
    val arrayRef = array[1]
    assertThat(arrayRef.get()).isSameAs(array.mByteArraySoftRef.get())
    assertThat(arrayRef.get().size).isEqualTo(4)
    assertThat(array.mSemaphore.availablePermits()).isEqualTo(0)
  }

  @Test
  fun testGetTooBigArray() {
    assertThatThrownBy { array[32] }.isInstanceOf(IllegalArgumentException::class.java)
  }

  @Test
  fun testRelease() {
    array[4].close()
    assertThat(array.mSemaphore.availablePermits()).isEqualTo(1)
  }

  @Test
  fun testGet_Realloc() {
    var arrayRef = array[1]
    val smallArray = arrayRef.get()
    arrayRef.close()

    arrayRef = array[7]
    assertThat(arrayRef.get().size).isEqualTo(8)
    assertThat(arrayRef.get()).isSameAs(array.mByteArraySoftRef.get())
    assertThat(arrayRef.get()).isNotSameAs(smallArray)
  }

  @Test
  fun testTrim() {
    array[7].close()
    assertThat(checkNotNull(array.mByteArraySoftRef.get()).size).isEqualTo(8)

    // now trim, and verify again
    array.trim(MemoryTrimType.OnCloseToDalvikHeapLimit)
    assertThat(array.mByteArraySoftRef.get()).isNull()
    assertThat(array.mSemaphore.availablePermits()).isEqualTo(1)
  }

  @Test
  fun testTrimUnsuccessful() {
    val arrayRef = array[7]
    array.trim(MemoryTrimType.OnCloseToDalvikHeapLimit)
    assertThat(array.mByteArraySoftRef.get()).isSameAs(arrayRef.get())
    assertThat(array.mSemaphore.availablePermits()).isEqualTo(0)
  }

  @Test
  fun testGetBucketedSize() {
    assertThat(array.getBucketedSize(1)).isEqualTo(4)
    assertThat(array.getBucketedSize(2)).isEqualTo(4)
    assertThat(array.getBucketedSize(3)).isEqualTo(4)
    assertThat(array.getBucketedSize(4)).isEqualTo(4)
    assertThat(array.getBucketedSize(5)).isEqualTo(8)
    assertThat(array.getBucketedSize(6)).isEqualTo(8)
    assertThat(array.getBucketedSize(7)).isEqualTo(8)
    assertThat(array.getBucketedSize(8)).isEqualTo(8)
    assertThat(array.getBucketedSize(9)).isEqualTo(16)
  }
}
