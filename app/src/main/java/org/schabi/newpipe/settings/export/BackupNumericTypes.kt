package org.schabi.newpipe.settings.export

import java.io.IOException
import java.math.BigInteger

/** Marks numeric widths separately from the values in the legacy JSON entry. */
internal object BackupNumericTypes {
    const val ENTRY = "preferences.numeric-types"

    fun snapshot(values: Map<String, Any>): ByteArray? {
        val types = buildMap {
            values.forEach { (key, value) ->
                when (value) {
                    is Int -> put(key, "int")
                    is Long -> put(key, "long")
                    is Float -> put(key, "float")
                }
            }
        }
        return if (types.isEmpty()) null else RestorePreferences.encode(types)
    }

    fun read(bytes: ByteArray): Map<String, String> = RestorePreferences.decode(bytes).mapValues { (_, type) ->
        when (type) {
            "int" -> "int"
            "long" -> "long"
            "float" -> "float"
            else -> throw IOException("Unknown backup numeric type")
        }
    }

    fun apply(types: Map<String, String>, source: Map<String, *>, decoded: MutableMap<String, Any>) {
        types.forEach { (key, type) ->
            val value = source[key]
            decoded[key] = when (type) {
                "int" -> {
                    val number = integer(value)
                    if (number !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
                        throw IOException("Backup numeric type exceeds Int range")
                    }
                    number.toInt()
                }

                "long" -> integer(value)

                "float" -> decimal(value)

                else -> throw IOException("Unknown backup numeric type")
            }
        }
    }

    private fun integer(value: Any?): Long = when (value) {
        is Int -> value.toLong()

        is Long -> value

        is BigInteger -> try {
            value.longValueExact()
        } catch (error: ArithmeticException) {
            throw IOException("Backup numeric type exceeds Long range", error)
        }

        else -> throw IOException("Backup numeric type requires a matching integer value")
    }

    private fun decimal(value: Any?): Float {
        val number = value as? Double ?: throw IOException("Backup numeric type requires a matching decimal value")
        val result = number.toFloat()
        if (!result.isFinite() || (result == 0f && number != 0.0)) {
            throw IOException("Backup numeric type exceeds Float range")
        }
        return result
    }
}
