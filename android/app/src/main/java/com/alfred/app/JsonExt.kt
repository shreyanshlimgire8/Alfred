package com.alfred.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

/** Reified shortcut so call sites can write json.encodeToString(value) without extra imports. */
inline fun <reified T> Json.encodeToString(value: T): String =
    encodeToString(serializer<T>(), value)
