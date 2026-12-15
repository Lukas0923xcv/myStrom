package com.serverlukas.mystrom.data

import com.serverlukas.mystrom.api.apis.DevicesApi
import com.serverlukas.mystrom.api.models.BulkSwitchOut
import com.serverlukas.mystrom.api.models.DeviceCreate
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.DevicePatch
import com.serverlukas.mystrom.api.models.DiscoveredOut
import com.serverlukas.mystrom.api.models.EnergyTotalsOut
import com.serverlukas.mystrom.api.models.EventPage
import com.serverlukas.mystrom.api.models.GroupIn
import com.serverlukas.mystrom.api.models.GroupOut
import com.serverlukas.mystrom.api.models.HistoryOut
import com.serverlukas.mystrom.api.models.RuleIn
import com.serverlukas.mystrom.api.models.RuleOut
import com.serverlukas.mystrom.api.models.RulePatch
import com.serverlukas.mystrom.api.models.SceneIn
import com.serverlukas.mystrom.api.models.SceneOut
import com.serverlukas.mystrom.api.models.ScheduleIn
import com.serverlukas.mystrom.api.models.ScheduleOut
import com.serverlukas.mystrom.api.models.SchedulePatch
import com.serverlukas.mystrom.api.models.SystemOut
import com.serverlukas.mystrom.api.models.TimerIn
import com.serverlukas.mystrom.api.models.TimerOut
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

enum class SwitchAction { ON, OFF, TOGGLE }

const val FEATURE_TOTALS_ALL = "totals_all"
const val FEATURE_SUN_SCHEDULES = "sun_schedules"
const val FEATURE_STANDBY_RULE = "standby_rule"
const val FEATURE_OFFLINE_RECOVERY = "offline_recovery"

/**
 * Single entry point to the server. Devices, groups and scenes are cached as
 * StateFlows so the overview, the detail screen and the widgets show the same
 * state; SSE updates land here too.
 */
@Singleton
class MyStromRepository @Inject constructor(
    private val provider: ApiProvider,
    private val cache: DeviceCache,
) {
    /** Tests and tools without Android storage. */
    constructor(provider: ApiProvider) : this(provider, DeviceCache.None)

    // Start with the last known devices; the first successful refresh replaces them.
    private val _devices = MutableStateFlow<List<DeviceOut>?>(cache.load())
    @Volatile private var lastCacheWrite = 0L
    val devices: StateFlow<List<DeviceOut>?> = _devices.asStateFlow()

    private val _groups = MutableStateFlow<List<GroupOut>?>(null)
    val groups: StateFlow<List<GroupOut>?> = _groups.asStateFlow()

    private val _scenes = MutableStateFlow<List<SceneOut>?>(null)
    val scenes: StateFlow<List<SceneOut>?> = _scenes.asStateFlow()

    private val _features = MutableStateFlow<Set<String>>(emptySet())
    /**
     * Optional server features from /system. Empty for servers before 0.2,
     * so the app only offers what the connected server can do.
     */
    val features: StateFlow<Set<String>> = _features.asStateFlow()

    private val _totals = MutableStateFlow<Map<Int, EnergyTotalsOut>>(emptyMap())
    /** kWh today/week/month/year per device, filled by the overview and device screens. */
    val totals: StateFlow<Map<Int, EnergyTotalsOut>> = _totals.asStateFlow()

    private suspend fun api() = provider.apis()

    fun clearCache() {
        cache.clear()
        _features.value = emptySet()
        _totals.value = emptyMap()
        _devices.value = null
        _groups.value = null
        _scenes.value = null
    }

    // -- devices --------------------------------------------------------------

    suspend fun refreshDevices(): List<DeviceOut> =
        apiCall { api().devices.listDevices() }.also {
            _devices.value = it
            persist(it, force = true)
        }

    /** Live updates arrive every poll; writing them to storage once a minute is enough. */
    private fun persist(devices: List<DeviceOut>, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastCacheWrite < 60_000) return
        lastCacheWrite = now
        cache.save(devices)
    }

    fun device(id: Int): DeviceOut? = _devices.value?.firstOrNull { it.id == id }

    fun upsertDevice(device: DeviceOut) {
        _devices.update { list ->
            val current = list ?: emptyList()
            val replaced = current.map { if (it.id == device.id) device else it }
            val merged = if (current.any { it.id == device.id }) replaced else current + device
            merged.sortedWith(compareBy<DeviceOut>({ it.sortOrder }, { it.name.lowercase() }, { it.id }))
        }
        _devices.value?.let { persist(it) }
    }

    suspend fun getDevice(id: Int): DeviceOut = apiCall { api().devices.getDevice(id) }.also(::upsertDevice)

    suspend fun switch(id: Int, action: SwitchAction): DeviceOut {
        val devices: DevicesApi = api().devices
        val result = apiCall {
            when (action) {
                SwitchAction.ON -> devices.switchDeviceOn(id)
                SwitchAction.OFF -> devices.switchDeviceOff(id)
                SwitchAction.TOGGLE -> devices.toggleDevice(id)
            }
        }
        upsertDevice(result)
        return result
    }

    suspend fun addDevice(body: DeviceCreate): DeviceOut =
        apiCall { api().devices.addDevice(body) }.also(::upsertDevice)

    suspend fun updateDevice(id: Int, patch: DevicePatch): DeviceOut =
        apiCall { api().devices.updateDevice(id, patch) }.also(::upsertDevice)

    suspend fun deleteDevice(id: Int) {
        apiCall { api().devices.deleteDevice(id) }
        _devices.update { list -> list?.filterNot { it.id == id } }
        _devices.value?.let { persist(it, force = true) }
    }

    suspend fun discovered(): List<DiscoveredOut> = apiCall { api().system.listDiscovered() }

    suspend fun history(id: Int, range: HistoryRange, date: LocalDate, resolution: HistoryResolution): HistoryOut =
        apiCall { api().devices.getDeviceHistory(id, range.api, date, resolution.api) }

    suspend fun totals(id: Int): EnergyTotalsOut =
        apiCall { api().devices.getDeviceTotals(id) }.also { t -> _totals.update { it + (id to t) } }

    /** One request with servers that offer it, otherwise one per device. Failures are skipped. */
    suspend fun refreshTotals(ids: List<Int>) = coroutineScope {
        if (FEATURE_TOTALS_ALL in _features.value) {
            runCatching { apiCall { api().devices.listTotals() } }
                .onSuccess { list -> _totals.value = list.associateBy { it.deviceId } }
            return@coroutineScope
        }
        ids.map { id -> async { runCatching { totals(id) } } }.awaitAll()
        _totals.update { current -> current.filterKeys { it in ids } }
    }

    /** Loads the feature list once per connection; cheap enough to call on every refresh. */
    suspend fun ensureFeatures(): Set<String> {
        if (_features.value.isEmpty()) runCatching { system() }
        return _features.value
    }

    // -- groups and scenes ----------------------------------------------------

    suspend fun refreshGroups(): List<GroupOut> = apiCall { api().groups.listGroups() }.also { _groups.value = it }

    suspend fun refreshScenes(): List<SceneOut> = apiCall { api().scenes.listScenes() }.also { _scenes.value = it }

    suspend fun saveGroup(id: Int?, body: GroupIn): GroupOut =
        apiCall { if (id == null) api().groups.createGroup(body) else api().groups.updateGroup(id, body) }
            .also { refreshGroups() }

    suspend fun deleteGroup(id: Int) {
        apiCall { api().groups.deleteGroup(id) }
        refreshGroups()
    }

    suspend fun switchGroup(id: Int, on: Boolean): BulkSwitchOut =
        apiCall { if (on) api().groups.switchGroupOn(id) else api().groups.switchGroupOff(id) }

    suspend fun saveScene(id: Int?, body: SceneIn): SceneOut =
        apiCall { if (id == null) api().scenes.createScene(body) else api().scenes.updateScene(id, body) }
            .also { refreshScenes() }

    suspend fun deleteScene(id: Int) {
        apiCall { api().scenes.deleteScene(id) }
        refreshScenes()
    }

    suspend fun activateScene(id: Int): BulkSwitchOut = apiCall { api().scenes.activateScene(id) }

    // -- schedules, timers, rules ---------------------------------------------

    suspend fun schedules(deviceId: Int? = null): List<ScheduleOut> =
        apiCall { api().schedules.listSchedules(deviceId = deviceId) }

    suspend fun schedule(id: Int): ScheduleOut = apiCall { api().schedules.getSchedule(id) }

    suspend fun createSchedule(body: ScheduleIn): ScheduleOut = apiCall { api().schedules.createSchedule(body) }

    suspend fun updateSchedule(id: Int, patch: SchedulePatch): ScheduleOut =
        apiCall { api().schedules.updateSchedule(id, patch) }

    suspend fun deleteSchedule(id: Int) {
        apiCall { api().schedules.deleteSchedule(id) }
    }

    suspend fun timers(deviceId: Int? = null): List<TimerOut> =
        apiCall { api().timers.listTimers(deviceId = deviceId) }

    suspend fun createTimer(body: TimerIn): TimerOut = apiCall { api().timers.createTimer(body) }

    suspend fun cancelTimer(id: Int) {
        apiCall { api().timers.cancelTimer(id) }
    }

    suspend fun rules(deviceId: Int? = null): List<RuleOut> = apiCall { api().rules.listRules(deviceId) }

    suspend fun rule(id: Int): RuleOut = apiCall { api().rules.getRule(id) }

    suspend fun createRule(body: RuleIn): RuleOut = apiCall { api().rules.createRule(body) }

    suspend fun updateRule(id: Int, patch: RulePatch): RuleOut = apiCall { api().rules.updateRule(id, patch) }

    suspend fun deleteRule(id: Int) {
        apiCall { api().rules.deleteRule(id) }
    }

    // -- events and system ----------------------------------------------------

    suspend fun events(beforeId: Int?, deviceId: Int?, type: String?, limit: Int = 50): EventPage =
        apiCall { api().events.listEvents(beforeId = beforeId, limit = limit, deviceId = deviceId, type = type) }

    suspend fun system(): SystemOut =
        apiCall { api().system.getSystem() }.also { _features.value = it.features.orEmpty().toSet() }

    suspend fun testNotification() {
        apiCall { api().system.testNotification() }
    }

    /** Checks a configuration before it is saved: reachability and the API key. */
    suspend fun testConnection(config: ServerConfig): SystemOut =
        apiCall { provider.forConfig(config).system.getSystem() }
}
