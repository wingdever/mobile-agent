package com.wing.mobileagent

import android.app.Application
import com.wing.mobileagent.runtime.RuntimeHost

class MobileAgentApp : Application() {
    lateinit var runtime: RuntimeHost
        private set

    override fun onCreate() {
        super.onCreate()
        runtime = RuntimeHost(this)
    }
}
