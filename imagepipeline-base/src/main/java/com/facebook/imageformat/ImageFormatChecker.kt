/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imageformat

import com.facebook.common.internal.ByteStreams
import com.facebook.common.internal.Closeables
import com.facebook.common.internal.Throwables
import com.facebook.imageformat.ImageFormat.FormatChecker
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream

/** Detects the format of an encoded image. */
class ImageFormatChecker private constructor() {

  /**
   * The custom checkers and the number of header bytes they and the default checker need, replaced
   * together so that one detection never combines two configurations.
   */
  private class CheckerConfig(val customCheckers: List<FormatChecker>?, val maxHeaderLength: Int)

  private val defaultFormatChecker = DefaultImageFormatChecker()
  // Declared after defaultFormatChecker, which createCheckerConfig reads.
  @Volatile private var checkerConfig = createCheckerConfig(null)
  private var binaryXmlEnabled = false

  /**
   * Number of leading bytes [determineImageFormat] reads: the largest header size of the default
   * checker and any custom checkers. It covers format detection only; reading dimensions or
   * metadata needs more bytes. It can change when custom checkers are set: each
   * [determineImageFormat] call uses one consistent checker list and header size, but a separate
   * read sized by this value (for example, waiting until that many bytes have arrived) is only
   * valid while the configuration stays unchanged.
   */
  val headerSize: Int
    get() = checkerConfig.maxHeaderLength

  fun setCustomImageFormatCheckers(
      customImageFormatCheckers: List<FormatChecker>?,
  ): ImageFormatChecker {
    checkerConfig = createCheckerConfig(customImageFormatCheckers)
    return this
  }

  fun setBinaryXmlEnabled(binaryXmlEnabled: Boolean): ImageFormatChecker {
    this.binaryXmlEnabled = binaryXmlEnabled
    return this
  }

  @Throws(IOException::class)
  fun determineImageFormat(`is`: InputStream): ImageFormat = determineImageFormat(`is`, null)

  /**
   * Checks built-in formats, then [preferredCustomCheckers], then the process-wide custom checkers
   * using a single header read. The preferred checkers apply only to this call.
   */
  @Throws(IOException::class)
  fun determineImageFormat(
      `is`: InputStream,
      preferredCustomCheckers: List<FormatChecker>?,
  ): ImageFormat {
    val config = checkerConfig
    val headerLength =
        preferredCustomCheckers?.fold(config.maxHeaderLength) { length, checker ->
          maxOf(length, checker.headerSize)
        } ?: config.maxHeaderLength
    val imageHeaderBytes = ByteArray(headerLength)
    val bytesRead = readHeaderFromStream(headerLength, `is`, imageHeaderBytes)
    val format =
        defaultFormatChecker.determineFormat(imageHeaderBytes, bytesRead).run {
          // Temporary block until binary XML support is fully enabled
          if (this == DefaultImageFormats.BINARY_XML && !binaryXmlEnabled) {
            ImageFormat.UNKNOWN
          } else {
            this
          }
        }
    if (format !== ImageFormat.UNKNOWN) {
      return format
    }
    preferredCustomCheckers?.forEach { formatChecker ->
      val format = formatChecker.determineFormat(imageHeaderBytes, bytesRead)
      if (format !== ImageFormat.UNKNOWN) {
        return format
      }
    }
    config.customCheckers?.forEach { formatChecker ->
      val format = formatChecker.determineFormat(imageHeaderBytes, bytesRead)
      if (format !== ImageFormat.UNKNOWN) {
        return format
      }
    }
    return ImageFormat.UNKNOWN
  }

  private fun createCheckerConfig(customCheckers: List<FormatChecker>?): CheckerConfig {
    val checkers = customCheckers?.toList()
    var length = defaultFormatChecker.headerSize
    checkers?.forEach { length = Math.max(length, it.headerSize) }
    return CheckerConfig(checkers, length)
  }

  companion object {
    /**
     * Reads up to maxHeaderLength bytes from is InputStream. If mark is supported by is, it is used
     * to restore content of the stream after appropriate amount of data is read. Read bytes are
     * stored in imageHeaderBytes, which should be capable of storing maxHeaderLength bytes.
     *
     * @param maxHeaderLength the maximum header length
     * @param is
     * @param imageHeaderBytes
     * @return number of bytes read from is
     * @throws IOException
     */
    @Throws(IOException::class)
    private fun readHeaderFromStream(
        maxHeaderLength: Int,
        `is`: InputStream,
        imageHeaderBytes: ByteArray,
    ): Int {
      check(imageHeaderBytes.size >= maxHeaderLength)

      // If mark is supported by the stream, use it to let the owner of the stream re-read the same
      // data. Otherwise, just consume some data.
      return if (`is`.markSupported()) {
        try {
          `is`.mark(maxHeaderLength)
          ByteStreams.read(`is`, imageHeaderBytes, 0, maxHeaderLength)
        } finally {
          `is`.reset()
        }
      } else {
        ByteStreams.read(`is`, imageHeaderBytes, 0, maxHeaderLength)
      }
    }

    /**
     * Get the currently used instance of the image format checker
     *
     * @return the image format checker to use
     */
    @get:JvmStatic
    val instance: ImageFormatChecker by
        lazy(LazyThreadSafetyMode.SYNCHRONIZED) { ImageFormatChecker() }

    /**
     * Tries to read up to MAX_HEADER_LENGTH bytes from InputStream is and use read bytes to
     * determine type of the image contained in is. If provided input stream does not support mark,
     * then this method consumes data from is and it is not safe to read further bytes from is after
     * this method returns. Otherwise, if mark is supported, it will be used to preserve original
     * content of is.
     *
     * @param is
     * @return ImageFormat matching content of is InputStream or UNKNOWN if no type is suitable
     * @throws IOException if exception happens during read
     */
    @JvmStatic
    @Throws(IOException::class)
    fun getImageFormat(`is`: InputStream): ImageFormat = instance.determineImageFormat(`is`)

    /*
     * A variant of getImageFormat that wraps IOException with RuntimeException.
     * This relieves clients of implementing dummy rethrow try-catch block.
     */
    @JvmStatic
    fun getImageFormat_WrapIOException(`is`: InputStream): ImageFormat =
        try {
          getImageFormat(`is`)
        } catch (ioe: IOException) {
          throw Throwables.propagate(ioe)
        }

    /**
     * Reads image header from a file indicated by provided filename and determines its format. This
     * method does not throw IOException if one occurs. In this case, [ImageFormat#UNKNOWN] will be
     * returned.
     *
     * @param filename
     * @return ImageFormat for image stored in filename
     */
    @JvmStatic
    fun getImageFormat(filename: String?): ImageFormat {
      if (filename == null) {
        return ImageFormat.Companion.UNKNOWN
      }
      var fileInputStream: FileInputStream? = null
      return try {
        fileInputStream = FileInputStream(filename)
        getImageFormat(fileInputStream)
      } catch (ioe: IOException) {
        ImageFormat.Companion.UNKNOWN
      } finally {
        Closeables.closeQuietly(fileInputStream)
      }
    }
  }
}
