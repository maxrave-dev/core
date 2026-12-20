package com.maxrave.data.mediaservice

internal actual class CastBackgroundHold actual constructor() {
    actual fun begin(onExpire: () -> Unit) = Unit

    actual fun end() = Unit
}
