package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.core.common.runCatchingCancellable
import com.drdisagree.teledrive.domain.model.DriveOrigin
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

class DeviceBackupTarget(val origin: DriveOrigin, private val registry: AccountSyncRegistry) {
    val changes = registry.state.map { it.destinations[origin] }.distinctUntilChanged()

    suspend fun resolve(): Long? = registry.state.value.destinations[origin]
        ?: runCatchingCancellable { registry.refresh().destinations[origin] }.getOrNull()
}
