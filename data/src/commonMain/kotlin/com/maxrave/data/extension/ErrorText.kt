package com.maxrave.data.extension

// Throwable.localizedMessage on Android and Desktop (ErrorText.android.kt / ErrorText.jvm.kt); iOS has only message.
internal expect val Throwable.errorText: String?
