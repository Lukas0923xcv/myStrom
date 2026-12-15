package com.serverlukas.mystrom.data

import com.serverlukas.mystrom.BuildConfig
import com.serverlukas.mystrom.api.apis.DevicesApi
import com.serverlukas.mystrom.api.apis.EventsApi
import com.serverlukas.mystrom.api.apis.GroupsApi
import com.serverlukas.mystrom.api.apis.RulesApi
import com.serverlukas.mystrom.api.apis.ScenesApi
import com.serverlukas.mystrom.api.apis.SchedulesApi
import com.serverlukas.mystrom.api.apis.SystemApi
import com.serverlukas.mystrom.api.apis.TimersApi
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.converter.scalars.ScalarsConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

class Apis(
    val config: ServerConfig,
    val http: OkHttpClient,
    retrofit: Retrofit,
) {
    val devices: DevicesApi = retrofit.create(DevicesApi::class.java)
    val groups: GroupsApi = retrofit.create(GroupsApi::class.java)
    val scenes: ScenesApi = retrofit.create(ScenesApi::class.java)
    val schedules: SchedulesApi = retrofit.create(SchedulesApi::class.java)
    val timers: TimersApi = retrofit.create(TimersApi::class.java)
    val rules: RulesApi = retrofit.create(RulesApi::class.java)
    val events: EventsApi = retrofit.create(EventsApi::class.java)
    val system: SystemApi = retrofit.create(SystemApi::class.java)

    /** Long-lived client for Server-Sent Events: no call timeout, read timeout above the 15 s keepalive. */
    val streamHttp: OkHttpClient = http.newBuilder()
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()
}

@Singleton
class ApiProvider @Inject constructor(private val settings: SettingsRepository) {
    @Volatile
    private var cached: Apis? = null

    suspend fun apis(): Apis {
        val config = settings.current() ?: throw ApiException(AppError.NotConfigured)
        return forConfig(config)
    }

    @Synchronized
    fun forConfig(config: ServerConfig): Apis {
        cached?.let { if (it.config == config) return it }
        val http = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            // The API never redirects. Following one could send the key to
            // another host or downgrade https to http.
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("Authorization", "Bearer ${config.apiKey}")
                        .build(),
                )
            }
            .apply {
                if (BuildConfig.DEBUG) {
                    addInterceptor(
                        HttpLoggingInterceptor().apply {
                            level = HttpLoggingInterceptor.Level.BASIC
                            redactHeader("Authorization")
                        },
                    )
                }
            }
            .build()
        val retrofit = Retrofit.Builder()
            .baseUrl(config.baseUrl)
            .client(http)
            .addConverterFactory(EnumQueryConverterFactory())
            .addConverterFactory(ScalarsConverterFactory.create())
            .addConverterFactory(MyStromJson.json.asConverterFactory("application/json".toMediaType()))
            .build()
        return Apis(config, http, retrofit).also { cached = it }
    }
}
