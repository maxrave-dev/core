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

package com.maxrave.domain.data.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether any SimpMusic window is on screen: not minimized, not hidden to the tray.
 *
 * Only the Desktop frame governor writes it. Android never does and it stays true there, because the
 * platform already stops drawing a stopped Activity. Read by the work that exists only for what the
 * user sees — the player handler's 50 ms position ticks and the decoding of video frames — so a
 * Desktop app left running in the background stops spending CPU on pictures nobody is looking at.
 * Audio keeps playing either way.
 */
object AppOnScreen {
    private val _onScreen = MutableStateFlow(true)
    val onScreen: StateFlow<Boolean> = _onScreen.asStateFlow()

    fun set(onScreen: Boolean) {
        _onScreen.value = onScreen
    }
}
