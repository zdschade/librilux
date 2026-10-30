package com.librilux.app

import android.app.Application
import com.librilux.app.data.backup.BackupScheduler
import com.librilux.app.data.local.LibriluxDatabase

class LibriluxApplication : Application() {
    val database: LibriluxDatabase by lazy {
        LibriluxDatabase.getInstance(this)
    }

    override fun onCreate() {
        super.onCreate()
        BackupScheduler.checkAndRunOverdueBackupIfNeeded(this)
    }
}

