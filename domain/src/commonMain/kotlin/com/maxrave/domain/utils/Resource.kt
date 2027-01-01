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

package com.maxrave.domain.utils

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

sealed class Resource<T>(
    val data: T? = null,
    val message: String? = null,
) {
    class Success<T>(
        data: T,
    ) : Resource<T>(data)

    class Error<T>(
        message: String,
        data: T? = null,
    ) : Resource<T>(data, message)
}

/**
 * New resource class that is used to wrap the data that is returned from the manager (only local data sources)
 * 3 state
 * Success, Error, Loading
 */
sealed class LocalResource<T>(
    val data: T? = null,
    val message: String? = null,
) {
    class Success<T>(
        data: T,
    ) : LocalResource<T>(data)

    class Error<T>(
        message: String,
        data: T? = null,
    ) : LocalResource<T>(data, message)

    class Loading<T> : LocalResource<T>()
}

sealed class NoResponseResource(
    val message: String? = null,
) {
    class Success : NoResponseResource()

    class Error(
        message: String,
    ) : NoResponseResource(message)

    class Loading : NoResponseResource()
}

suspend fun <T> Flow<LocalResource<T>>.collectResource(
    onSuccess: (T?) -> Unit,
    onError: ((String) -> Unit) = {},
    onLoading: (() -> Unit) = {},
) = this.collect { resource ->
    when (resource) {
        is LocalResource.Success -> onSuccess(resource.data)
        is LocalResource.Error -> onError(resource.message ?: "Error in collectResource")
        is LocalResource.Loading -> onLoading()
    }
}

suspend fun Flow<NoResponseResource>.collectNoResponseResource(
    onSuccess: () -> Unit,
    onError: (String) -> Unit = {},
    onLoading: () -> Unit = {},
) = this.collect { resource ->
    when (resource) {
        is NoResponseResource.Success -> onSuccess()
        is NoResponseResource.Error -> onError(resource.message ?: "Error in collectNoResponseResource")
        is NoResponseResource.Loading -> onLoading()
    }
}

suspend fun <T> Flow<LocalResource<T>>.collectLatestResource(
    onSuccess: (T?) -> Unit,
    onError: (String) -> Unit = {},
    onLoading: () -> Unit = {},
) = this.collectLatest { resource ->
    when (resource) {
        is LocalResource.Success -> onSuccess(resource.data)
        is LocalResource.Error -> onError(resource.message ?: "Error in collectLatestResource")
        is LocalResource.Loading -> onLoading()
    }
}

suspend fun Flow<NoResponseResource>.collectLatestNoResponseResource(
    onSuccess: () -> Unit,
    onError: (String) -> Unit = {},
    onLoading: () -> Unit = {},
) = this.collectLatest { resource ->
    when (resource) {
        is NoResponseResource.Success -> onSuccess()
        is NoResponseResource.Error -> onError(resource.message ?: "Error in collectLatestNoResponseResource")
        is NoResponseResource.Loading -> onLoading()
    }
}

fun wrapMessageResource(
    successMessage: String,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    block: suspend () -> Unit,
): Flow<LocalResource<String>> =
    flow {
        emit(LocalResource.Loading())
        runCatching { block.invoke() }
            .onSuccess {
                emit(LocalResource.Success(successMessage))
            }.onFailure {
                emit(LocalResource.Error<String>(it.message ?: "Error in wrapBooleanResource"))
            }
    }.flowOn(dispatcher)

fun <T> wrapDataResource(
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    block: suspend () -> T,
): Flow<LocalResource<T>> =
    flow {
        emit(LocalResource.Loading())
        runCatching { block.invoke() }
            .onSuccess {
                emit(LocalResource.Success(it))
            }.onFailure {
                emit(LocalResource.Error<T>(it.message ?: "Error in wrapDataResource"))
            }
    }.flowOn(dispatcher)

// For one time emit
fun <T> wrapResultResource(
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    block: suspend () -> Result<T>,
): Flow<LocalResource<T>> =
    flow {
        emit(LocalResource.Loading())
        block
            .invoke()
            .onSuccess {
                emit(LocalResource.Success(it))
            }.onFailure {
                emit(LocalResource.Error<T>(it.message ?: "Error in wrapResultResource"))
            }
    }.flowOn(dispatcher)

suspend fun forceNoReturn(
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    block: suspend () -> Unit,
) = withContext(dispatcher) {
    block.invoke()
}