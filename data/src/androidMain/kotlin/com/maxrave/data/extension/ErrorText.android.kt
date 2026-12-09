package com.maxrave.data.extension

internal actual val Throwable.errorText: String?
    get() = localizedMessage
