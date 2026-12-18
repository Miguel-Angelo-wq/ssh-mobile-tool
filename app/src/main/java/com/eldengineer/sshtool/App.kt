package com.eldengineer.sshtool

import android.app.Application
import com.eldengineer.sshtool.data.HostStore
import com.eldengineer.sshtool.files.FileManager
import com.eldengineer.sshtool.ssh.Prompts
import com.eldengineer.sshtool.ssh.SessionManager
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security

class App : Application() {

    lateinit var store: HostStore
        private set
    lateinit var prompts: Prompts
        private set
    lateinit var sessions: SessionManager
        private set
    lateinit var files: FileManager
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        // Android ships a stripped-down "BC" provider; sshj needs the full BouncyCastle (Ed25519, etc.).
        Security.removeProvider("BC")
        Security.insertProviderAt(BouncyCastleProvider(), 1)

        store = HostStore(this)
        prompts = Prompts()
        files = FileManager(this)
        files.wipeAllTemp() // no session survives a process restart, so no temp file is still in use
        sessions = SessionManager(this, store, prompts, files)
    }

    companion object {
        lateinit var instance: App
            private set
    }
}
