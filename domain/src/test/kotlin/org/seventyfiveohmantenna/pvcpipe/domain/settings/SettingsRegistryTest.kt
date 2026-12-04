package org.seventyfiveohmantenna.pvcpipe.domain.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRegistryTest {
    private val registry = SettingsRegistry(
        "version",
        10,
        listOf(
            SettingKey("version", SettingType.INT),
            SettingKey("smallLong", SettingType.LONG),
            SettingKey("exactFloat", SettingType.FLOAT),
            SettingKey("inexactFloat", SettingType.FLOAT),
            SettingKey("suggestions", SettingType.STRING_SET, typeSince = 4),
            SettingKey("absent", SettingType.BOOLEAN)
        )
    )

    @Test
    fun checksTypedGenerationsWithoutCoercingUnknownOrHistoricallyTypedValues() {
        assertTrue(registry.hasValidStoredTypes(mapOf<String, Any>("version" to 10, "smallLong" to 1L, "unknown" to 1)))
        assertFalse(registry.hasValidStoredTypes(mapOf<String, Any>("version" to 10L)))
        assertFalse(registry.hasValidStoredTypes(mapOf<String, Any>("version" to 10, "smallLong" to 1)))
        assertFalse(registry.hasValidStoredTypes(mapOf<String, Any>("version" to -1, "smallLong" to 1)))
        assertFalse(registry.hasValidStoredTypes(mapOf<String, Any>("version" to 4, "suggestions" to false)))
        assertTrue(registry.hasValidStoredTypes(mapOf<String, Any>("version" to 3, "suggestions" to false)))
    }

    @Test
    fun coercesOnlyKnownExactValuesAndPreservesAbsence() {
        val values = mutableMapOf<String, Any>(
            "version" to 10L,
            "smallLong" to 0,
            "exactFloat" to 1024,
            "inexactFloat" to 16777217,
            "suggestions" to emptySet<String>(),
            "other" to 0L
        )
        registry.conformStored(values)
        assertEquals(10, values["version"])
        assertEquals(0L, values["smallLong"])
        assertEquals(1024f, values["exactFloat"])
        assertFalse(values.containsKey("inexactFloat"))
        assertEquals(emptySet<String>(), values["suggestions"])
        assertEquals(0L, values["other"])
        assertFalse(values.containsKey("absent"))
    }

    @Test
    fun restoresLiveWidthOnlyWithoutExplicitArchiveWidth() {
        val live = mapOf("legacy" to 8L, "annotated" to 9L, "smallLong" to 5L)
        val values = mutableMapOf<String, Any>(
            "legacy" to 1,
            "annotated" to 2,
            "smallLong" to 3
        )

        registry.conformImport(values, live, setOf("annotated", "smallLong"))

        assertEquals(1L, values["legacy"])
        assertEquals(2, values["annotated"])
        assertEquals(3L, values["smallLong"])
    }

    @Test
    fun preservesOldValueForTheLegacyMigration() {
        val values = mutableMapOf<String, Any>("version" to 3L, "suggestions" to false)
        registry.conformImport(values, mapOf("suggestions" to setOf("remote")), emptySet())
        assertEquals(3, values["version"])
        assertEquals(false, values["suggestions"])
    }
}
