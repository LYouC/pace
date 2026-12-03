package com.pace.app

import android.app.Application

class PaceApplication : Application() {
    internal val container by lazy { AppContainer() }
}
