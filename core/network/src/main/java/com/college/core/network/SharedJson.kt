package com.college.core.network

import com.google.gson.Gson

/** Process-wide shared Gson instance to avoid duplicating TypeAdapter reflection caches. */
object SharedJson {
    val gson: Gson by lazy { Gson() }
}
