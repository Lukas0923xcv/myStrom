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
    }
}
