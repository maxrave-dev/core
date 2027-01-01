/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)

package org.simpmusic.lyrics.parser

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UnsafeNumber
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream

internal actual fun inflateZlib(packed: ByteArray): ByteArray? =
    memScoped {
        if (packed.isEmpty()) return@memScoped null
        val stream = alloc<z_stream>()
        // windowBits 15: a zlib header and trailer, as InflaterInputStream reads on Android and Desktop.
        if (inflateInit2_(stream.ptr, 15, ZLIB_VERSION, sizeOf<z_stream>().toInt()) != Z_OK) return@memScoped null
        val chunks = ArrayList<ByteArray>()
        var total = 0
        val chunk = ByteArray(64 * 1024)
        try {
            packed.usePinned { input ->
                stream.next_in = input.addressOf(0).reinterpret<UByteVar>()
                stream.avail_in = packed.size.convert()
                var status = Z_OK
                while (status == Z_OK) {
                    status =
                        chunk.usePinned { output ->
                            stream.next_out = output.addressOf(0).reinterpret<UByteVar>()
                            stream.avail_out = chunk.size.convert()
                            inflate(stream.ptr, Z_NO_FLUSH)
                        }
                    val produced = chunk.size - stream.avail_out.toInt()
                    if (produced > 0) chunks.add(chunk.copyOf(produced))
                    total += produced
                    if (total > MAX_INFLATED_BYTES) return@memScoped null
                }
                if (status != Z_STREAM_END) return@memScoped null
            }
        } finally {
            inflateEnd(stream.ptr)
        }
        val plain = ByteArray(total)
        var offset = 0
        chunks.forEach { part ->
            part.copyInto(plain, offset)
            offset += part.size
        }
        plain
    }
