package com.poyka.ripdpi.ui.screens.settings.options

internal data class StrategyPackPin(
    val id: String,
    val version: String,
) {
    val label: String get() = listOf(id, version).filter { it.isNotBlank() }.joinToString(" · ")

    fun encode(): String = if (id.isBlank()) "" else "$id\n$version"

    companion object {
        fun decode(value: String): StrategyPackPin =
            StrategyPackPin(value.substringBefore('\n'), value.substringAfter('\n', ""))
    }
}
