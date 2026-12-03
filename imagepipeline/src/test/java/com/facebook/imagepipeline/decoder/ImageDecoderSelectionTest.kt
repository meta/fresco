/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.decoder

import com.facebook.common.internal.Supplier
import com.facebook.common.memory.PooledByteBuffer
import com.facebook.common.references.CloseableReference
import com.facebook.imageformat.DefaultImageFormats
import com.facebook.imageformat.ImageFormat
import com.facebook.imagepipeline.common.ImageDecodeOptions
import com.facebook.imagepipeline.image.EncodedImage
import com.facebook.imagepipeline.testing.TrivialPooledByteBuffer
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ImageDecoderSelectionTest {

  private val registeredDecoder = mock<ImageDecoder>()
  private val requestDecoder = mock<ImageDecoder>()
  private val defaultDecoder = mock<ImageDecoder>()
  private val encodedImages = mutableListOf<EncodedImage>()

  @get:Rule val temporaryFolder = TemporaryFolder()

  @After
  fun tearDown() {
    encodedImages.forEach { it.close() }
  }

  @Test
  fun getRegisteredImageDecoder_requestDecoderSet_returnsRequestDecoder() {
    val options = ImageDecodeOptions.newBuilder().setCustomImageDecoder(requestDecoder).build()

    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            encodedImage(JPEG_BYTES),
            options,
            mapOf(DefaultImageFormats.JPEG to registeredDecoder),
        )

    assertThat(decoder).isSameAs(requestDecoder)
  }

  @Test
  fun getRegisteredImageDecoder_requestDecoderSet_skipsFormatDetection() {
    val image = encodedImage(JPEG_BYTES)
    val options = ImageDecodeOptions.newBuilder().setCustomImageDecoder(requestDecoder).build()

    ImageDecoderSelection.getRegisteredImageDecoder(
        image,
        options,
        mapOf(DefaultImageFormats.JPEG to registeredDecoder),
    )

    assertThat(image.storedImageFormat).isSameAs(ImageFormat.UNKNOWN)
  }

  @Test
  fun getRegisteredImageDecoder_closedImage_returnsNullWithoutThrowing() {
    val image = encodedImage(JPEG_BYTES)
    image.close()

    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            image,
            null,
            mapOf(DefaultImageFormats.JPEG to registeredDecoder),
        )

    assertThat(decoder).isNull()
    assertThat(image.storedImageFormat).isSameAs(ImageFormat.UNKNOWN)
  }

  @Test
  fun getRegisteredImageDecoder_formatRegistered_returnsRegisteredDecoder() {
    val image = encodedImage(JPEG_BYTES)

    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            image,
            ImageDecodeOptions.defaults(),
            mapOf(DefaultImageFormats.JPEG to registeredDecoder),
        )

    assertThat(decoder).isSameAs(registeredDecoder)
    assertThat(image.storedImageFormat).isEqualTo(DefaultImageFormats.JPEG)
  }

  @Test
  fun getRegisteredImageDecoder_formatNotRegistered_returnsNull() {
    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            encodedImage(JPEG_BYTES),
            ImageDecodeOptions.defaults(),
            mapOf(DefaultImageFormats.PNG to registeredDecoder),
        )

    assertThat(decoder).isNull()
  }

  @Test
  fun getRegisteredImageDecoder_noCustomDecoders_returnsNull() {
    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            encodedImage(JPEG_BYTES),
            ImageDecodeOptions.defaults(),
            null,
        )

    assertThat(decoder).isNull()
  }

  @Test
  fun getRegisteredImageDecoder_nullOptions_usesRegisteredDecoder() {
    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            encodedImage(JPEG_BYTES),
            null,
            mapOf(DefaultImageFormats.JPEG to registeredDecoder),
        )

    assertThat(decoder).isSameAs(registeredDecoder)
  }

  @Test
  fun getRegisteredImageDecoder_unknownBytes_returnsNullAndKeepsUnknown() {
    val image = encodedImage(UNKNOWN_BYTES)

    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            image,
            ImageDecodeOptions.defaults(),
            mapOf(DefaultImageFormats.JPEG to registeredDecoder),
        )

    assertThat(decoder).isNull()
    assertThat(image.storedImageFormat).isEqualTo(ImageFormat.UNKNOWN)
  }

  @Test
  fun getRegisteredImageDecoder_formatUnknownWithMetadataParsed_detectsAndStoresFormat() {
    val image = encodedImage(JPEG_BYTES)
    image.width = 1
    image.height = 1
    image.imageFormat = ImageFormat.UNKNOWN

    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            image,
            ImageDecodeOptions.defaults(),
            mapOf(DefaultImageFormats.JPEG to registeredDecoder),
        )

    assertThat(decoder).isSameAs(registeredDecoder)
    assertThat(image.storedImageFormat).isEqualTo(DefaultImageFormats.JPEG)
  }

  @Test
  fun getRegisteredImageDecoder_formatAlreadySet_isNotDetectedAgain() {
    val customFormat = ImageFormat("CUSTOM", "custom")
    val image = encodedImage(JPEG_BYTES)
    image.width = 1
    image.height = 1
    image.imageFormat = customFormat

    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            image,
            ImageDecodeOptions.defaults(),
            mapOf(customFormat to registeredDecoder, DefaultImageFormats.JPEG to defaultDecoder),
        )

    assertThat(decoder).isSameAs(registeredDecoder)
    assertThat(image.storedImageFormat).isSameAs(customFormat)
  }

  @Test
  fun getRegisteredImageDecoder_freshImage_detectsFormatWithoutParsingMetadata() {
    val image = encodedImage(JPEG_BYTES)

    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            image,
            ImageDecodeOptions.defaults(),
            mapOf(DefaultImageFormats.JPEG to registeredDecoder),
        )

    assertThat(decoder).isSameAs(registeredDecoder)
    assertThat(image.storedImageFormat).isSameAs(DefaultImageFormats.JPEG)
    assertThat(EncodedImage.isMetaDataAvailable(image)).isFalse()
  }

  @Test
  fun getRegisteredImageDecoder_freshImageNothingRegistered_doesNotParseMetadata() {
    val image = encodedImage(JPEG_BYTES)

    val decoder = ImageDecoderSelection.getRegisteredImageDecoder(image, null, emptyMap())

    assertThat(decoder).isNull()
    assertThat(image.storedImageFormat).isSameAs(DefaultImageFormats.JPEG)
    assertThat(EncodedImage.isMetaDataAvailable(image)).isFalse()
  }

  @Test
  fun getRegisteredImageDecoder_formatSetMetadataNotParsed_usesSetFormatWithoutParsing() {
    val customFormat = ImageFormat("CUSTOM", "custom")
    val image = encodedImage(JPEG_BYTES)
    image.imageFormat = customFormat

    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            image,
            ImageDecodeOptions.defaults(),
            mapOf(customFormat to registeredDecoder, DefaultImageFormats.JPEG to defaultDecoder),
        )

    assertThat(decoder).isSameAs(registeredDecoder)
    assertThat(image.storedImageFormat).isSameAs(customFormat)
    assertThat(EncodedImage.isMetaDataAvailable(image)).isFalse()
  }

  @Test
  fun getImageDecoder_formatRegistered_returnsRegisteredDecoder() {
    val decoder =
        ImageDecoderSelection.getImageDecoder(
            encodedImage(JPEG_BYTES),
            ImageDecodeOptions.defaults(),
            mapOf(DefaultImageFormats.JPEG to registeredDecoder),
            defaultDecoder,
        )

    assertThat(decoder).isSameAs(registeredDecoder)
  }

  @Test
  fun getImageDecoder_formatNotRegistered_returnsDefaultDecoder() {
    val decoder =
        ImageDecoderSelection.getImageDecoder(
            encodedImage(JPEG_BYTES),
            ImageDecodeOptions.defaults(),
            null,
            defaultDecoder,
        )

    assertThat(decoder).isSameAs(defaultDecoder)
  }

  @Test
  fun getRegisteredImageDecoder_fileBackedImage_closesStreamAfterDetection() {
    val stream = TrackedFileInputStream(file(JPEG_BYTES))

    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            fileBackedEncodedImage(stream),
            null,
            mapOf(DefaultImageFormats.JPEG to registeredDecoder),
        )

    assertThat(decoder).isSameAs(registeredDecoder)
    assertThat(stream.closed).isTrue()
  }

  @Test
  fun getRegisteredImageDecoder_detectionThrows_closesStream() {
    val stream = TrackedFileInputStream(file(JPEG_BYTES), failReads = true)

    assertThatThrownBy {
          ImageDecoderSelection.getRegisteredImageDecoder(
              fileBackedEncodedImage(stream),
              null,
              mapOf(DefaultImageFormats.JPEG to registeredDecoder),
          )
        }
        .isInstanceOf(RuntimeException::class.java)
        .hasCauseInstanceOf(IOException::class.java)
    assertThat(stream.closed).isTrue()
  }

  @Test
  fun getRegisteredImageDecoder_readAndCloseThrow_propagatesReadError() {
    val stream = TrackedFileInputStream(file(JPEG_BYTES), failReads = true, failClose = true)

    assertThatThrownBy {
          ImageDecoderSelection.getRegisteredImageDecoder(
              fileBackedEncodedImage(stream),
              null,
              mapOf(DefaultImageFormats.JPEG to registeredDecoder),
          )
        }
        .isInstanceOf(RuntimeException::class.java)
        .hasMessageContaining("read failed")
    assertThat(stream.closed).isTrue()
  }

  @Test
  fun getRegisteredImageDecoder_closeThrowsAfterDetection_stillSelectsDecoder() {
    val image = fileBackedEncodedImage(TrackedFileInputStream(file(JPEG_BYTES), failClose = true))

    val decoder =
        ImageDecoderSelection.getRegisteredImageDecoder(
            image,
            null,
            mapOf(DefaultImageFormats.JPEG to registeredDecoder),
        )

    assertThat(decoder).isSameAs(registeredDecoder)
    assertThat(image.storedImageFormat).isEqualTo(DefaultImageFormats.JPEG)
  }

  private fun file(bytes: ByteArray): File = temporaryFolder.newFile().apply { writeBytes(bytes) }

  private fun fileBackedEncodedImage(stream: FileInputStream): EncodedImage = EncodedImage(
      object : Supplier<FileInputStream> {
        override fun get(): FileInputStream = stream
      },
  )
      .also { encodedImages.add(it) }

  private class TrackedFileInputStream(
      file: File,
      private val failReads: Boolean = false,
      private val failClose: Boolean = false,
  ) : FileInputStream(file) {
    var closed = false

    override fun read(): Int = if (failReads) throw IOException("read failed") else super.read()

    override fun read(b: ByteArray): Int =
        if (failReads) throw IOException("read failed") else super.read(b)

    override fun read(b: ByteArray, off: Int, len: Int): Int =
        if (failReads) throw IOException("read failed") else super.read(b, off, len)

    override fun close() {
      closed = true
      super.close()
      if (failClose) {
        throw IOException("close failed")
      }
    }
  }

  private fun encodedImage(bytes: ByteArray): EncodedImage =
      CloseableReference.of<PooledByteBuffer>(TrivialPooledByteBuffer(bytes))
          .use { EncodedImage(it) }
          .also { encodedImages.add(it) }

  private companion object {
    val JPEG_BYTES: ByteArray = requireNotNull(
        ImageDecoderSelectionTest::class.java.getResourceAsStream("images/image.jpg"),
    ) {
      "Could not find test resource: images/image.jpg"
    }
        .use { it.readBytes() }
    val UNKNOWN_BYTES: ByteArray = ByteArray(64) { 0x11 }
  }
}
