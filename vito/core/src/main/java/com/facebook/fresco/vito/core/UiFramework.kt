/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.fresco.vito.core

/**
 * The UI framework names passed to [FrescoController2.createDrawable] (and the `uiFramework` of the
 * view and span integrations): the framework that draws the image. Loggers annotate image loads
 * with it, and debug tools read it from the drawable.
 *
 * Use these constants rather than string literals, so a name has one spelling everywhere. Other
 * strings are still accepted (a caller may pass its own name), and `null` means not reported.
 */
object UiFramework {
  /** A Litho component (a mount spec such as `FrescoVitoImage2`). */
  const val LITHO: String = "litho"

  /** A Litho Primitive component (such as `VitoImageView` in rendercore-fresco). */
  const val PRIMITIVE: String = "primitive"

  /** A RenderCore render unit. */
  const val RENDERCORE: String = "rendercore"

  /** Jetpack Compose. */
  const val COMPOSE: String = "compose"

  /** An Android `View` (for example through `VitoView.show`, or a view that draws the image). */
  const val VIEW: String = "view"

  /** An image span drawn inside text. */
  const val TEXTSPAN: String = "textspan"

  /** Bloks. */
  const val BLOKS: String = "bloks"

  /** React Native. */
  const val REACT_NATIVE: String = "reactnative"
}
