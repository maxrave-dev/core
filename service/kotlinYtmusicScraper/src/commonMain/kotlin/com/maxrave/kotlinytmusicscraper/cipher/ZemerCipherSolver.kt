/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Portions adapted from MetrolistGroup/innertubex (https://github.com/MetrolistGroup/innertubex), GPL-3.0.
 *   Their copyright stays with the original authors.
 * Modifications Copyright (C) 2023-present maxrave-dev and contributors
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

package com.maxrave.kotlinytmusicscraper.cipher

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException

internal fun faradayCipherPlayerUrl(playerUrl: String): String? =
    RemotePlayerConfigParser.extractPlayerHash(playerUrl)?.let { hash ->
        "https://www.youtube.com/s/player/$hash/player_ias.vflset/en_GB/base.js"
    }

internal class ZemerCipherSolver private constructor(
    private val engine: QuickJsEngine,
) {
    companion object {
        private const val PLAYER_IIFE_TRAILER = "})(_yt_player);"
        private const val N_PROBE_INPUT = "KdrqFlzJXl9EcCwlmEy"
        private val VALID_N_RESULT = Regex("^[A-Za-z0-9_-]+$")

        suspend fun create(
            playerCode: String,
            config: RemotePlayerConfigParser.HardcodedPlayerConfig,
            jsThread: CoroutineDispatcher,
        ): ZemerCipherSolver {
            val engine = QuickJsEngine(jsThread)
            try {
                engine.initialize()
                engine.setupYoutubeGlobals()
                engine.execute("globalThis._yt_player = globalThis._yt_player || {};")
                engine.execute(buildModifiedPlayerScript(playerCode, config))

                val probe = engine.callFunction("_nTransformFunc", N_PROBE_INPUT)
                check(
                    probe != null &&
                        probe != N_PROBE_INPUT &&
                        probe.length >= 5 &&
                        VALID_N_RESULT.matches(probe),
                ) { "Faraday n-transform probe failed" }
                return ZemerCipherSolver(engine)
            } catch (e: CancellationException) {
                engine.dispose()
                throw e
            } catch (e: Exception) {
                engine.dispose()
                throw e
            }
        }

        internal fun buildModifiedPlayerScript(
            playerCode: String,
            config: RemotePlayerConfigParser.HardcodedPlayerConfig,
        ): String {
            val sigExpression = requireNotNull(config.sigJsExpression).replace("INPUT", "sig")
            val nExpression = requireNotNull(config.nJsExpression).replace("INPUT", "n")
            val exports =
                "; window._cipherSigFunc=function(sig){try{return $sigExpression;}catch(e){return null;}};" +
                    "window._nTransformFunc=function(n){try{return $nExpression;}catch(e){return n;}}; "

            return if (PLAYER_IIFE_TRAILER in playerCode) {
                playerCode.replace(PLAYER_IIFE_TRAILER, "$exports $PLAYER_IIFE_TRAILER")
            } else {
                "$playerCode\n$exports"
            }
        }
    }

    suspend fun solveSignature(input: String): String? = call("_cipherSigFunc", input)?.takeUnless { it.isBlank() }

    suspend fun solveN(input: String): String? = call("_nTransformFunc", input)?.takeUnless { it.isBlank() || it == input }

    private suspend fun call(
        functionName: String,
        input: String,
    ): String? =
        try {
            engine.callFunction(functionName, input)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    suspend fun dispose() = engine.dispose()
}
