package com.serverlukas.mystrom.data

import com.serverlukas.mystrom.api.infrastructure.Serializer
import kotlinx.serialization.json.Json

object MyStromJson {
    /**
     * The generated client encodes nulls. For PATCH requests the server treats
     * a present null as "clear this field", so a rename would wipe the token
     * and icon. Leaving nulls out means "unchanged"; clearing is done with ""
     * or 0, as the API documents.
     */
    val json: Json = Json(from = Serializer.kotlinxSerializationJson) {
        explicitNulls = false
        // A newer server may add enum values (e.g. a new schedule trigger);
        // fields with a default fall back to it instead of failing the whole response.
        coerceInputValues = true
    }
}
