/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.systrace

/**
 * This is intended as a hook into `android.os.Trace`, but allows you to provide your own
 * functionality. Use it as
 *
 * `FrescoSystrace.beginSection("tag"); ... FrescoSystrace.endSection(); ` As a default, it simply
 * calls `android.os.Trace` (see [DefaultFrescoSystrace]). You may supply your own with
 * [FrescoSystrace.provide].
 */
object FrescoSystrace {

  @JvmField
  /** Convenience implementation of ArgsBuilder to use when we aren't tracing. */
  val NO_OP_ARGS_BUILDER: ArgsBuilder = NoOpArgsBuilder()

  @JvmStatic
  fun provide(instance: Systrace?) {
    _instance = instance
  }

  @JvmStatic fun beginSection(name: String) = instance.beginSection(name)

  @JvmStatic
  fun beginSectionWithArgs(name: String): ArgsBuilder = instance.beginSectionWithArgs(name)

  /**
   * Begins a section named [prefix] followed by [id], which are only joined while tracing. Kotlin
   * callers should use [traceSection] instead.
   *
   * @return true if the section was started, in which case the caller must call [endSection]
   */
  @JvmStatic
  fun beginSectionIfTracing(prefix: String, id: String?): Boolean {
    if (!isTracing()) {
      return false
    }
    beginSection(prefix + id)
    return true
  }

  @JvmStatic
  fun endSection() {
    instance.endSection()
  }

  /** Traces [block]. Use this for constant names: [name] is evaluated even when not tracing. */
  inline fun <T> traceSection(name: String, block: () -> T): T {
    val traced = beginSectionIfTracing(name)
    try {
      return block()
    } finally {
      endSectionIf(traced)
    }
  }

  /** Traces [block] as [prefix] followed by [id], which are only joined while tracing. */
  inline fun <T> traceSection(prefix: String, id: String?, block: () -> T): T {
    val traced = beginSectionIfTracing(prefix, id)
    try {
      return block()
    } finally {
      endSectionIf(traced)
    }
  }

  /** Traces [block] as [prefix] followed by [id], which are only joined while tracing. */
  inline fun <T> traceSection(prefix: String, id: Long, block: () -> T): T {
    val traced = beginSectionIfTracing(prefix, id)
    try {
      return block()
    } finally {
      endSectionIf(traced)
    }
  }

  /**
   * Traces [block] with a name that is only built while tracing. Prefer the overloads that take an
   * id when the name has a single value: they add less code to the caller.
   */
  inline fun <T> traceSection(name: () -> String, block: () -> T): T {
    val traced = isTracing()
    if (traced) {
      beginSection(name())
    }
    try {
      return block()
    } finally {
      endSectionIf(traced)
    }
  }

  // The functions below are not inline, to keep the code that traceSection adds to callers small.

  @PublishedApi
  @JvmStatic
  internal fun beginSectionIfTracing(name: String): Boolean {
    if (!isTracing()) {
      return false
    }
    beginSection(name)
    return true
  }

  @PublishedApi
  @JvmStatic
  internal fun beginSectionIfTracing(prefix: String, id: Long): Boolean {
    if (!isTracing()) {
      return false
    }
    beginSection(prefix + id)
    return true
  }

  @PublishedApi
  @JvmStatic
  internal fun endSectionIf(traced: Boolean) {
    if (traced) {
      endSection()
    }
  }

  @JvmStatic fun isTracing(): Boolean = instance.isTracing()

  @Volatile private var _instance: Systrace? = null
  private val instance: Systrace
    get() {
      return _instance
          ?: synchronized(FrescoSystrace::class.java) {
            _instance ?: DefaultFrescoSystrace().also { _instance = it }
          }
    }

  interface Systrace {
    fun beginSection(name: String)

    fun beginSectionWithArgs(name: String): ArgsBuilder

    fun endSection()

    fun isTracing(): Boolean
  }

  /** Object that accumulates arguments. */
  interface ArgsBuilder {
    /**
     * Write the full message to the Systrace buffer.
     *
     * You must call this to log the trace message.
     */
    fun flush()

    /**
     * Logs an argument whose value is any object. It will be stringified with [ ][String.valueOf].
     */
    fun arg(key: String, value: Any): ArgsBuilder

    /** Logs an argument whose value is an int. It will be stringified with [ ][String.valueOf]. */
    fun arg(key: String, value: Int): ArgsBuilder

    /** Logs an argument whose value is a long. It will be stringified with [ ][String.valueOf]. */
    fun arg(key: String, value: Long): ArgsBuilder

    /**
     * Logs an argument whose value is a double. It will be stringified with [ ][String.valueOf].
     */
    fun arg(key: String, value: Double): ArgsBuilder
  }

  private class NoOpArgsBuilder : ArgsBuilder {
    override fun flush() = Unit

    override fun arg(key: String, value: Any): ArgsBuilder = this

    override fun arg(key: String, value: Int): ArgsBuilder = this

    override fun arg(key: String, value: Long): ArgsBuilder = this

    override fun arg(key: String, value: Double): ArgsBuilder = this
  }
}
