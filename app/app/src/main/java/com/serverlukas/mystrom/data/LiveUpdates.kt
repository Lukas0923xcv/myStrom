package com.serverlukas.mystrom.data

import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.EventOut
import com.serverlukas.mystrom.di.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

enum class LiveStatus { IDLE, CONNECTING, CONNECTED, DISCONNECTED }

/**
 * Keeps one SSE connection to /api/v1/stream while the app is in the
 * foreground (started and stopped by MyStromApp). Device snapshots go into
 * the repository, so every screen updates without polling.
 */
@Singleton
class LiveUpdates @Inject constructor(
    private val settings: SettingsRepository,
    private val provider: ApiProvider,
    private val repository: MyStromRepository,
    @AppScope private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow(LiveStatus.IDLE)
    val status: StateFlow<LiveStatus> = _status.asStateFlow()

    private val _lastError = MutableStateFlow<AppError?>(null)
    val lastError: StateFlow<AppError?> = _lastError.asStateFlow()

    private val _deviceUpdates = MutableSharedFlow<DeviceOut>(extraBufferCapacity = 64)
    val deviceUpdates: SharedFlow<DeviceOut> = _deviceUpdates.asSharedFlow()

    private val _events = MutableSharedFlow<EventOut>(extraBufferCapacity = 64)
    val events: SharedFlow<EventOut> = _events.asSharedFlow()

    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            settings.config.collectLatest { config ->
                if (config == null) {
                    _status.value = LiveStatus.IDLE
                    return@collectLatest
                }
                run(provider.forConfig(config))
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        _status.value = LiveStatus.IDLE
    }

    /** Reconnect right away, e.g. after pull-to-refresh or a settings change. */
    fun restart() {
        stop()
        start()
    }

    private suspend fun run(apis: Apis) {
        var attempt = 0
        while (true) {
            _status.value = LiveStatus.CONNECTING
            val error = connectOnce(apis) { attempt = 0 }
            _status.value = LiveStatus.DISCONNECTED
            _lastError.value = error
            // A wrong key will not fix itself; retry slowly instead of hammering
            // the server and running into its failed-auth block.
            val wait = when (error) {
                AppError.Unauthorized, is AppError.RateLimited -> 60_000L
                else -> BACKOFF_MS[minOf(attempt, BACKOFF_MS.lastIndex)]
            }
            attempt++
            delay(wait)
        }
    }

    private suspend fun connectOnce(apis: Apis, onOpen: () -> Unit): AppError? =
        suspendCancellableCoroutine { cont ->
            val done = AtomicBoolean(false)
            fun finish(error: AppError?) {
                if (done.compareAndSet(false, true)) cont.resume(error)
            }
            val request = Request.Builder()
                .url(apis.config.baseUrl + "api/v1/stream")
                .header("Accept", "text/event-stream")
                .build()
            val source = EventSources.createFactory(apis.streamHttp).newEventSource(
                request,
                object : EventSourceListener() {
                    override fun onOpen(eventSource: EventSource, response: Response) {
                        _status.value = LiveStatus.CONNECTED
                        _lastError.value = null
                        onOpen()
                    }

                    override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                        handle(type, data)
                    }

                    override fun onClosed(eventSource: EventSource) = finish(AppError.ServerUnreachable)

                    override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                        val error = when (response?.code) {
                            null -> AppError.ServerUnreachable
                            401 -> AppError.Unauthorized
                            429 -> AppError.RateLimited(response.header("Retry-After")?.toIntOrNull())
                            else -> AppError.ServerUnreachable
                        }
                        finish(error)
                    }
                },
            )
            cont.invokeOnCancellation { source.cancel() }
        }

    private fun handle(type: String?, data: String) {
        runCatching {
            when (type) {
                "device_state" -> {
                    val device = MyStromJson.json.decodeFromString(DeviceOut.serializer(), data)
                    repository.upsertDevice(device)
                    _deviceUpdates.tryEmit(device)
                }
                "event" -> _events.tryEmit(MyStromJson.json.decodeFromString(EventOut.serializer(), data))
            }
        }
    }

    private companion object {
        val BACKOFF_MS = longArrayOf(1_000, 2_000, 5_000, 10_000, 30_000)
    }
}
