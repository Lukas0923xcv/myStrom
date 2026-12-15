package com.serverlukas.mystrom.data

import com.serverlukas.mystrom.api.models.ErrorResponse
import retrofit2.Response
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** Everything the UI needs to tell apart; each maps to one German message. */
sealed interface AppError {
    data object NotConfigured : AppError
    data object ServerUnreachable : AppError
    data object Unauthorized : AppError
    data class RateLimited(val retryAfterSeconds: Int?) : AppError
    data object DeviceUnreachable : AppError
    data object DeviceAuthFailed : AppError
    data object DeviceExists : AppError
    data object UnsupportedDevice : AppError
    data object NtfyNotConfigured : AppError
    data class Validation(val message: String?) : AppError
    data class Server(val status: Int, val code: String?, val message: String?) : AppError
}

class ApiException(val error: AppError) : Exception(error.toString())

private val errorJson = MyStromJson.json

suspend fun <T> apiCall(block: suspend () -> Response<T>): T {
    val response = try {
        block()
    } catch (e: CancellationException) {
        // A cancelled request (screen left, filter changed) is not a failure.
        throw e
    } catch (e: IOException) {
        throw ApiException(AppError.ServerUnreachable)
    } catch (e: ApiException) {
        throw e
    } catch (e: Exception) {
        // Malformed URL and similar: the server address in the settings is not usable.
        throw ApiException(AppError.ServerUnreachable)
    }
    if (response.isSuccessful) {
        @Suppress("UNCHECKED_CAST")
        return (response.body() ?: Unit) as T
    }
    throw ApiException(errorFrom(response))
}

fun errorFrom(response: Response<*>): AppError {
    val body = runCatching {
        response.errorBody()?.string()?.let { errorJson.decodeFromString(ErrorResponse.serializer(), it).error }
    }.getOrNull()
    val code = body?.code
    return when {
        response.code() == 401 -> AppError.Unauthorized
        response.code() == 429 -> AppError.RateLimited(response.headers()["Retry-After"]?.toIntOrNull())
        code == "device_unreachable" -> AppError.DeviceUnreachable
        code == "device_auth_failed" -> AppError.DeviceAuthFailed
        code == "device_exists" -> AppError.DeviceExists
        code == "unsupported_device" -> AppError.UnsupportedDevice
        code == "ntfy_not_configured" -> AppError.NtfyNotConfigured
        response.code() == 422 -> AppError.Validation(body?.message)
        // Cloudflare answers 502/530 itself when the tunnel or the server is down.
        body == null && response.code() in 500..599 -> AppError.ServerUnreachable
        else -> AppError.Server(response.code(), code, body?.message)
    }
}

/** True for coroutine cancellation, which callers should ignore rather than show. */
fun Throwable.isCancellation(): Boolean = this is CancellationException

fun Throwable.toAppError(): AppError = when (this) {
    is ApiException -> error
    is IOException -> AppError.ServerUnreachable
    else -> AppError.Server(0, null, message)
}

/** The server already ran or cancelled the timer; for the user it is gone either way. */
fun AppError.isTimerAlreadyFinished(): Boolean = this is AppError.Server && status == 409 && code == "timer_not_pending"
