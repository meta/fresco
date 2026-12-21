/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.memory

import android.util.SparseIntArray
import com.facebook.common.memory.MemoryTrimmableRegistry
import com.facebook.imagepipeline.memory.BasePool.InvalidSizeException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner

/** Basic tests for GenericByteArrayPool */
@RunWith(RobolectricTestRunner::class)
class GenericByteArrayPoolTest {

  private lateinit var pool: TestPool

  // Java tests could call protected methods from the same package; expose them only here.
  private class TestPool(poolParams: PoolParams) :
      GenericByteArrayPool(mock<MemoryTrimmableRegistry>(), poolParams, mock<PoolStatsTracker>()) {
    public override fun alloc(bucketedSize: Int): ByteArray = super.alloc(bucketedSize)

    public override fun free(value: ByteArray) = super.free(value)

    public override fun getBucketedSize(requestSize: Int): Int = super.getBucketedSize(requestSize)

    public override fun getBucketedSizeForValue(value: ByteArray): Int =
        super.getBucketedSizeForValue(value)

    public override fun getSizeInBytes(bucketedSize: Int): Int = super.getSizeInBytes(bucketedSize)
  }

  @Before
  fun setup() {
    val bucketSizes = SparseIntArray()
    bucketSizes.put(32, 2)
    bucketSizes.put(64, 1)
    bucketSizes.put(128, 1)
    pool = TestPool(PoolParams(bucketSizes))
  }

  // Test out the alloc method
  @Test
  fun testAlloc() {
    assertThat(pool.alloc(1).size).isEqualTo(1)
    assertThat(pool.alloc(33).size).isEqualTo(33)
    assertThat(pool.alloc(32).size).isEqualTo(32)
  }

  @Test
  fun testFree() {
    val value = byteArrayOf(1, 2, 3)
    pool.free(value)
    assertThat(value).isEqualTo(byteArrayOf(1, 2, 3))
  }

  // tests out the getBucketedSize method
  @Test
  fun testGetBucketedSize() {
    assertThat(pool.getBucketedSize(1)).isEqualTo(32)
    assertThat(pool.getBucketedSize(32)).isEqualTo(32)
    assertThat(pool.getBucketedSize(33)).isEqualTo(64)
    assertThat(pool.getBucketedSize(64)).isEqualTo(64)
    assertThat(pool.getBucketedSize(69)).isEqualTo(128)

    // value larger than max bucket
    assertThat(pool.getBucketedSize(129)).isEqualTo(129)

    val invalidSizes = intArrayOf(-1, 0)
    for (size in invalidSizes) {
      assertThatThrownBy { pool.getBucketedSize(size) }
          .isInstanceOf(InvalidSizeException::class.java)
    }
  }

  // tests out the getBucketedSizeForValue method
  @Test
  fun testGetBucketedSizeForValue() {
    assertThat(pool.getBucketedSizeForValue(ByteArray(32))).isEqualTo(32)
    assertThat(pool.getBucketedSizeForValue(ByteArray(64))).isEqualTo(64)
    assertThat(pool.getBucketedSizeForValue(ByteArray(128))).isEqualTo(128)

    // test with non-bucket values
    assertThat(pool.getBucketedSizeForValue(ByteArray(1))).isEqualTo(1)
    assertThat(pool.getBucketedSizeForValue(ByteArray(129))).isEqualTo(129)
    assertThat(pool.getBucketedSizeForValue(ByteArray(31))).isEqualTo(31)
  }

  @Test
  fun testGetSizeInBytes() {
    assertThat(pool.getSizeInBytes(1)).isEqualTo(1)
    assertThat(pool.getSizeInBytes(32)).isEqualTo(32)
    assertThat(pool.getSizeInBytes(33)).isEqualTo(33)
    assertThat(pool.getSizeInBytes(64)).isEqualTo(64)
    assertThat(pool.getSizeInBytes(69)).isEqualTo(69)
  }
}
