package org.simpmusic.lancast

internal actual suspend fun browseFcast(windowMs: Long): List<MdnsService> = mdnsQuery("_fcast._tcp.local", windowMs)
