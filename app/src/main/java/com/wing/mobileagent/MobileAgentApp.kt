package com.wing.mobileagent

import android.app.Application
import com.wing.mobileagent.runtime.RuntimeHost

class MobileAgentApp : Application() {
    lateinit var runtime: RuntimeHost
        private set

    override fun onCreate() {
        super.onCreate()
        runtime = RuntimeHost(this)
        // Talk's background check (ledger/plans/relay.md §7.3); it does nothing without an identity and a relay.
        if (runtime.notifySettings.enabled && runtime.features.on(com.wing.mobileagent.config.Features.PEOPLE)) {
            com.wing.mobileagent.notify.TalkJobService.schedule(this)
        }
    }
}
