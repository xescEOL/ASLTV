package com.xesc.asltv.utils

import android.util.Log
import com.xesc.asltv.BuildConfig
import org.schabi.newpipe.extractor.utils.Logger

/**
 * Redirigeix els logs de NewPipe Extractor cap a logcat.
 */
object AndroidExtractorLogger : Logger {
    private fun tag(value: String): String = "NewPipe/$value"

    override fun debug(tag: String, msg: String) {
        if (BuildConfig.DEBUG) Log.d(tag(tag), msg)
    }

    override fun debug(tag: String, msg: String, throwable: Throwable) {
        if (BuildConfig.DEBUG) Log.d(tag(tag), msg, throwable)
    }

    override fun warn(tag: String, msg: String) {
        Log.w(tag(tag), msg)
    }

    override fun warn(tag: String, msg: String, throwable: Throwable) {
        Log.w(tag(tag), msg, throwable)
    }

    override fun error(tag: String, msg: String) {
        Log.e(tag(tag), msg)
    }

    override fun error(tag: String, msg: String, throwable: Throwable) {
        Log.e(tag(tag), msg, throwable)
    }
}
