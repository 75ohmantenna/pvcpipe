package org.seventyfiveohmantenna.pvcpipe.domain.settings

enum class SettingType(val valueClass: Class<*>) {
    BOOLEAN(Boolean::class.javaObjectType),
    INT(Int::class.javaObjectType),
    LONG(Long::class.javaObjectType),
    FLOAT(Float::class.javaObjectType),
    STRING(String::class.java),
    STRING_SET(Set::class.java);

    companion object {
        fun of(value: Any): SettingType = when (value) {
            is Boolean -> BOOLEAN
            is Int -> INT
            is Long -> LONG
            is Float -> FLOAT
            is String -> STRING
            is Set<*> -> STRING_SET
            else -> error("Unsupported settings value type")
        }
    }
}

data class SettingKey(val name: String, val type: SettingType, val typeSince: Int = 0)

class SettingsRegistry(
    val versionKey: String,
    val version: Int,
    keys: Iterable<SettingKey>
) {
    private val keys = keys.associateBy(SettingKey::name)

    /** A typed generation must not be coerced like an untyped legacy import. */
    fun hasValidStoredTypes(values: Map<String, Any>): Boolean {
        val storedVersion = values[versionKey] as? Int ?: 0
        return values.all { (name, value) ->
            val key = keys[name]
            key == null || (key.typeSince > 0 && storedVersion < key.typeSince) || key.type.valueClass.isInstance(value)
        }
    }

    fun conformStored(values: MutableMap<String, Any>) {
        conform(values, emptyMap<String, Any>())
    }

    fun conformImport(
        values: MutableMap<String, Any>,
        live: Map<String, *>,
        explicitNumericTypes: Set<String>
    ) {
        // Legacy JSON has no widths. Prefer the live type for those unannotated values,
        // but an explicit width is authoritative when this release has no declaration.
        conform(values, live.filterKeys { it in keys || it !in explicitNumericTypes })
    }

    private fun conform(values: MutableMap<String, Any>, live: Map<String, *>) {
        LegacySettingCoercion.conformImport(
            values,
            keys.mapValues { it.value.type.valueClass },
            versionKey,
            keys.filterValues { it.typeSince != 0 }.mapValues { it.value.typeSince },
            live
        )
    }
}
