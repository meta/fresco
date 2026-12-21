/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.producers

import com.facebook.imagepipeline.network.NetworkResponseData
import java.io.ByteArrayInputStream
import java.io.InputStream
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class NetworkFetcherCallbackTest {

  @Test
  fun testDefaultOnResponseBridgesStreamToLegacy() {
    val capturedStream = arrayOfNulls<InputStream>(1)
    val capturedLength = IntArray(1)

    val callback =
        object : NetworkFetcher.Callback {
          override fun onResponse(response: InputStream, responseContentLength: Int) {
            capturedStream[0] = response
            capturedLength[0] = responseContentLength
          }

          override fun onFailure(throwable: Throwable?) {}

          override fun onCancellation() {}
        }

    val stream = ByteArrayInputStream(byteArrayOf(1, 2, 3))
    callback.onResponse(NetworkResponseData.Stream(stream, 3))

    assertThat(capturedStream[0]).isEqualTo(stream)
    assertThat(capturedLength[0]).isEqualTo(3)
  }

  @Test
  fun testDefaultOnResponseBridgesBytesToLegacy() {
    val capturedStream = arrayOfNulls<InputStream>(1)
    val capturedLength = IntArray(1)

    val callback =
        object : NetworkFetcher.Callback {
          override fun onResponse(response: InputStream, responseContentLength: Int) {
            capturedStream[0] = response
            capturedLength[0] = responseContentLength
          }

          override fun onFailure(throwable: Throwable?) {}

          override fun onCancellation() {}
        }

    val data = byteArrayOf(10, 20, 30, 40, 50)
    callback.onResponse(NetworkResponseData.Bytes(data, 3))

    assertThat(capturedLength[0]).isEqualTo(3)
    val read = ByteArray(3)
    checkNotNull(capturedStream[0]).read(read)
    assertThat(read).isEqualTo(byteArrayOf(10, 20, 30))
  }
}
