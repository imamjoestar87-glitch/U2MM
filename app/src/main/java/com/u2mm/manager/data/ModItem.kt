
package com.u2mm.manager.data

data class ModItem(
    val id: String,
    val name: String,
    val directoryName: String,
    val enabled: Boolean = false,
    val importedAt: Long = System.currentTimeMillis()
)
