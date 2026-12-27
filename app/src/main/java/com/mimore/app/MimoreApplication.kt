package com.mimore.app

import android.app.Application
import com.mimore.app.deeplink.ManifestDeepLinkScanner
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class MimoreApplication : Application() {

    @Inject
    lateinit var manifestDeepLinkScanner: ManifestDeepLinkScanner

    override fun onCreate() {
        super.onCreate()
        manifestDeepLinkScanner.startBackgroundScanAndWatch()
    }
}
