package org.schabi.newpipe.settings.export

import org.seventyfiveohmantenna.pvcpipe.domain.settings.LegacySettingCoercion

object ImportedPreferenceTypes {
    @JvmStatic
    fun conformImport(
        imported: MutableMap<String, Any>,
        numericTypes: Map<String, Class<*>>,
        versionKey: String,
        migratedTypes: Map<String, Int>,
        live: Map<String, *>
    ) = LegacySettingCoercion.conformImport(imported, numericTypes, versionKey, migratedTypes, live)
}
