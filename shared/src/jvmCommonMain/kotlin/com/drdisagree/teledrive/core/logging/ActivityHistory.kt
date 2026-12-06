package com.drdisagree.teledrive.core.logging

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Session activity contains no paths, account identifiers or conversation names. */
object ActivityHistory {
    enum class Kind { MOUNT, UNMOUNT, DRIVE_FAILURE, SESSION_CLOSED, SYNC, LIBRARY_CHANGE }
    data class Event(val kind: Kind, val time: Long, val checked: Int, val copied: Int)
    private val recent = MutableStateFlow(emptyList<Event>())
    val events = recent.asStateFlow()
    fun add(kind: Kind, checked: Int = 0, copied: Int = 0) {
        val event = Event(kind, System.currentTimeMillis(), checked, copied)
        recent.update { (listOf(event) + it).take(120) }
    }
}
