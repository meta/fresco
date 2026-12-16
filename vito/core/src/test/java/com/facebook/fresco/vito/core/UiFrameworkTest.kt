/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.fresco.vito.core

import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class UiFrameworkTest {

  @Test
  fun testValues_whenLogged_thenKeepTheirSpelling() {
    // Logged as the `uiFramework` image-load annotation and matched by consumers: a new spelling
    // would split one framework into two in every breakdown.
    assertThat(UiFramework.LITHO).isEqualTo("litho")
    assertThat(UiFramework.PRIMITIVE).isEqualTo("primitive")
    assertThat(UiFramework.RENDERCORE).isEqualTo("rendercore")
    assertThat(UiFramework.COMPOSE).isEqualTo("compose")
    assertThat(UiFramework.VIEW).isEqualTo("view")
    assertThat(UiFramework.TEXTSPAN).isEqualTo("textspan")
    assertThat(UiFramework.BLOKS).isEqualTo("bloks")
    assertThat(UiFramework.REACT_NATIVE).isEqualTo("reactnative")
  }
}
