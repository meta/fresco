/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imageformat

import java.io.InputStream
import java.util.ArrayList
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Tests [ImageFormatChecker] */
@RunWith(RobolectricTestRunner::class)
class ImageFormatCheckerTest constructor() {

  @Before
  fun setUp() {
    ImageFormatChecker.instance.setBinaryXmlEnabled(true)
  }

  @After
  fun tearDown() {
    ImageFormatChecker.instance.setCustomImageFormatCheckers(null)
  }

  @Test
  fun testSimpleWebps() {
    singleImageTypeTest(getNames(2, "webps/%d_webp_plain.webp"), DefaultImageFormats.WEBP_SIMPLE)
  }

  @Test
  fun testLosslessWebps() {
    singleImageTypeTest(getNames(5, "webps/%d_webp_ll.webp"), DefaultImageFormats.WEBP_LOSSLESS)
  }

  @Test
  fun testExtendedWebpsWithAlpha() {
    singleImageTypeTest(
        getNames(5, "webps/%d_webp_ea.webp"),
        DefaultImageFormats.WEBP_EXTENDED_WITH_ALPHA,
    )
  }

  @Test
  fun testExtendedWebpsWithoutAlpha() {
    singleImageTypeTest(getName("webps/1_webp_e.webp"), DefaultImageFormats.WEBP_EXTENDED)
  }

  @Test
  fun testAnimatedWebps() {
    singleImageTypeTest(getName("webps/1_webp_anim.webp"), DefaultImageFormats.WEBP_ANIMATED)
  }

  @Test
  fun testJpegs() {
    singleImageTypeTest(getNames(5, "jpegs/%d.jpeg"), DefaultImageFormats.JPEG)
  }

  @Test
  fun testPngs() {
    singleImageTypeTest(getNames(5, "pngs/%d.png"), DefaultImageFormats.PNG)
  }

  @Test
  fun testGifs() {
    singleImageTypeTest(getNames(5, "gifs/%d.gif"), DefaultImageFormats.GIF)
  }

  @Test
  fun testBmps() {
    singleImageTypeTest(getNames(5, "bmps/%d.bmp"), DefaultImageFormats.BMP)
  }

  @Test
  fun testHeifs() {
    singleImageTypeTest(getName("heifs/1.heif"), DefaultImageFormats.HEIF)
  }

  @Test
  fun testXmlVectorDrawable() {
    singleImageTypeTest(
        getName("xmls/compiled/vector_drawable.xml"),
        DefaultImageFormats.BINARY_XML,
    )
  }

  @Test
  fun testXmlLayerListDrawable() {
    singleImageTypeTest(getName("xmls/compiled/layer_list.xml"), DefaultImageFormats.BINARY_XML)
  }

  @Test
  fun testXmlLevelListDrawable() {
    singleImageTypeTest(getName("xmls/compiled/level_list.xml"), DefaultImageFormats.BINARY_XML)
  }

  @Test
  fun testXmlStateListDrawable() {
    singleImageTypeTest(getName("xmls/compiled/state_list.xml"), DefaultImageFormats.BINARY_XML)
  }

  @Test
  fun headerSize_noCustomCheckers_equalsDefaultCheckerHeaderSize() {
    assertThat(ImageFormatChecker.instance.headerSize)
        .isEqualTo(DefaultImageFormatChecker().headerSize)
  }

  @Test
  fun headerSize_followsLargestCustomChecker() {
    val checker = ImageFormatChecker.instance
    val defaultSize = DefaultImageFormatChecker().headerSize
    try {
      checker.setCustomImageFormatCheckers(listOf(fixedSizeChecker(defaultSize + 10)))
      assertThat(checker.headerSize).isEqualTo(defaultSize + 10)

      checker.setCustomImageFormatCheckers(listOf(fixedSizeChecker(1)))
      assertThat(checker.headerSize).isEqualTo(defaultSize)
    } finally {
      checker.setCustomImageFormatCheckers(null)
    }
    assertThat(checker.headerSize).isEqualTo(defaultSize)
  }

  @Test
  fun setCustomImageFormatCheckers_ignoresLaterChangesToTheCallersList() {
    val checker = ImageFormatChecker.instance
    val defaultSize = DefaultImageFormatChecker().headerSize
    var addedCheckerCalls = 0
    val addedChecker =
        object : ImageFormat.FormatChecker {
          override val headerSize: Int = defaultSize + 10

          override fun determineFormat(headerBytes: ByteArray, headerSize: Int): ImageFormat {
            addedCheckerCalls++
            return ImageFormat.UNKNOWN
          }
        }
    val checkers = mutableListOf(fixedSizeChecker(1))
    try {
      checker.setCustomImageFormatCheckers(checkers)
      checkers.add(addedChecker)

      assertThat(checker.headerSize).isEqualTo(defaultSize)
      assertThat(checker.determineImageFormat(ByteArray(defaultSize).inputStream()))
          .isSameAs(ImageFormat.UNKNOWN)
      assertThat(addedCheckerCalls).isZero()
    } finally {
      checker.setCustomImageFormatCheckers(null)
    }
  }

  @Test
  fun determineImageFormat_checkersSetDuringTheHeaderRead_usesTheConfigurationItStartedWith() {
    val checker = ImageFormatChecker.instance
    val defaultSize = DefaultImageFormatChecker().headerSize
    var laterCheckerCalls = 0
    val laterChecker =
        object : ImageFormat.FormatChecker {
          override val headerSize: Int = defaultSize + 10

          override fun determineFormat(headerBytes: ByteArray, headerSize: Int): ImageFormat {
            laterCheckerCalls++
            return ImageFormat.UNKNOWN
          }
        }
    val stream =
        object : InputStream() {
          private var reconfigured = false

          override fun read(): Int {
            if (!reconfigured) {
              reconfigured = true
              checker.setCustomImageFormatCheckers(listOf(laterChecker))
            }
            return 0
          }
        }
    try {
      val format = checker.determineImageFormat(stream)

      assertThat(format).isSameAs(ImageFormat.UNKNOWN)
      assertThat(laterCheckerCalls).isZero()
    } finally {
      checker.setCustomImageFormatCheckers(null)
    }
  }

  private fun fixedSizeChecker(size: Int): ImageFormat.FormatChecker =
      object : ImageFormat.FormatChecker {
        override val headerSize: Int = size

        override fun determineFormat(headerBytes: ByteArray, headerSize: Int): ImageFormat =
            ImageFormat.UNKNOWN
      }

  private fun singleImageTypeTest(resourceNames: List<String>, expectedImageType: ImageFormat) {
    for (name: String in resourceNames) {
      val resourceStream = getResourceStream(name)
      try {
        assertThat(ImageFormatChecker.getImageFormat(resourceStream))
            .`as`("failed with resource: ${name}")
            .isSameAs(expectedImageType)
      } finally {
        resourceStream.close()
      }
    }
  }

  private fun getResourceStream(name: String): InputStream {
    val `is` = ImageFormatCheckerTest::class.java.getResourceAsStream(name)
    assertThat(`is`).`as`("failed to read resource: ${name}").isNotNull()
    return `is`
  }

  companion object {
    private fun getName(path: String): List<String> = listOf(path)

    private fun getNames(amount: Int, pathFormat: String): List<String> {
      val result: MutableList<String> = ArrayList()
      for (i in 1..amount) {
        result.add(String.format(pathFormat, i))
      }
      return result
    }
  }
}
