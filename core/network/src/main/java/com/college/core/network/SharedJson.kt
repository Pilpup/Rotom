// Shared JSON — single Gson instance to avoid duplicating TypeAdapter reflection caches

package com.college.core.network

import com.google.gson.Gson

object SharedJson {
    val gson: Gson by lazy { Gson() }
}
