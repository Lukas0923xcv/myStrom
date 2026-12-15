package com.serverlukas.mystrom.data

import retrofit2.Converter
import retrofit2.Retrofit
import java.lang.reflect.Type

/**
 * Generated enums carry the wire value in `value` but do not override
 * toString(), so Retrofit would send "DAY" instead of "day" in query strings.
 */
class EnumQueryConverterFactory : Converter.Factory() {
    override fun stringConverter(
        type: Type,
        annotations: Array<out Annotation>,
        retrofit: Retrofit,
    ): Converter<*, String>? {
        val cls = type as? Class<*> ?: return null
        if (!cls.isEnum) return null
        val getter = runCatching { cls.getMethod("getValue") }.getOrNull() ?: return null
        return Converter<Any, String> { getter.invoke(it) as String }
    }
}
