/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.memory

import com.facebook.common.references.CloseableReference
import com.facebook.common.references.SharedReference
import java.io.Closeable
import org.mockito.ArgumentMatcher
import org.mockito.ArgumentMatchers.argThat

/** Utilities for testing [CloseableReference]. */
object CloseableReferences {

  /**
   * Returns the Mockito matcher sentinel and checks that its argument has the same underlying
   * [SharedReference].
   */
  @JvmStatic
  fun <T : Closeable> eqUnderlying(
      closeableReference: CloseableReference<T>,
  ): CloseableReference<T>? = argThat(CloseableReferenceMatcher(closeableReference))

  private class CloseableReferenceMatcher<T : Closeable>(
      private val closeableReference: CloseableReference<T>,
  ) : ArgumentMatcher<CloseableReference<T>> {
    override fun matches(argument: CloseableReference<T>): Boolean =
        closeableReference.underlyingReferenceTestOnly === argument.underlyingReferenceTestOnly
  }
}
