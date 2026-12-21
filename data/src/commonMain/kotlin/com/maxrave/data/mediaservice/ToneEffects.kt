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

package com.maxrave.data.mediaservice

import com.maxrave.domain.data.player.AudioEffects
import com.maxrave.domain.data.player.Distortion
import com.maxrave.domain.data.player.ModulationEffect
import com.maxrave.domain.data.player.OutputMix
import com.maxrave.domain.manager.DataStoreManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * The effects beside delay and reverb, as their settings stand; all three players add those two
 * themselves. An effect that is off, or set so that it would change nothing, is null: the player then
 * leaves it out of the chain instead of running it for nothing.
 */
internal fun DataStoreManager.toneEffects(): Flow<AudioEffects> =
    combine(
        combine(modulationEnabled, modulationType, modulationSpeedHz, modulationDepth, modulationMix) { on, type, speed, depth, mix ->
            if (on) ModulationEffect(type = type, speedHz = speed, depth = depth, mix = mix) else null
        },
        combine(distortionEnabled, distortionAmount) { on, amount -> amount.takeIf { on && it >= Distortion.MIN_AMOUNT } },
        combine(crossfeedEnabled, crossfeedLevel) { on, level -> level.takeIf { on } },
        combine(nightModeEnabled, nightModeLevel) { on, level -> level.takeIf { on } },
        combine(outputMixEnabled, outputMono, outputBalance) { on, mono, balance ->
            OutputMix(mono = mono, balance = balance).takeIf { on && !it.isNeutral }
        },
    ) { modulation, distortion, crossfeed, night, output ->
        AudioEffects.NONE.copy(
            modulation = modulation,
            distortion = distortion,
            crossfeed = crossfeed,
            night = night,
            output = output,
        )
    }
