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

package com.maxrave.domain.data.model.agent

/** Why the AI gave no answer, by what the user can do about it. */
enum class AgentProblem {
    /** There is no key yet, or the provider needs a model ID. */
    NOT_CONFIGURED,

    /** The provider did not take the key, the model or the request: Settings can help, trying again cannot. */
    REJECTED,

    /** The key has no requests or no money left for now. */
    LIMIT,
    NO_CONNECTION,
    FAILED,
}

/** [message] is what the provider said, where it said something. */
class AgentFailure(
    val problem: AgentProblem,
    message: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause)
