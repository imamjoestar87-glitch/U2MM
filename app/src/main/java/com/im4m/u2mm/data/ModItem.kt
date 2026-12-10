
package com.im4m.u2mm.data

data class ModItem(
    val id: String,
    val name: String,
    val directoryName: String,
    val enabled: Boolean = false,
    val importedAt: Long = System.currentTimeMillis()
)
