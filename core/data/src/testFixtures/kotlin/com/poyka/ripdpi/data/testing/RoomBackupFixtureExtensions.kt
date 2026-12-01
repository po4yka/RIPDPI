package com.poyka.ripdpi.data.testing

import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.store.backup.BackupExportUseCase
import com.poyka.ripdpi.data.store.backup.BackupPrivateDataStore
import com.poyka.ripdpi.data.store.backup.BackupRestoreUseCase
import com.poyka.ripdpi.data.store.backup.DefaultBackupPrivateDataStore

fun RoomProfileFixture.backupPrivateDataStore(): BackupPrivateDataStore =
    DefaultBackupPrivateDataStore(profileDatabase, coordinator)

fun RoomProfileFixture.backupExportUseCase(dispatchers: AppCoroutineDispatchers): BackupExportUseCase =
    BackupExportUseCase(profileDatabase, dispatchers)

fun RoomProfileFixture.backupRestoreUseCase(): BackupRestoreUseCase = BackupRestoreUseCase(coordinator)
