package com.toongod.mobile

import android.app.Application
import android.content.pm.ApplicationInfo
import android.webkit.WebView
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.toongod.mobile.data.db.AppDatabase
import com.toongod.mobile.data.network.NetworkClient
import com.toongod.mobile.data.prefs.AppPrefs
import com.toongod.mobile.data.repository.ToonGodRepository
import com.toongod.mobile.reader.ImageStripDownloader
import com.toongod.mobile.reader.TileBitmapCache

/**
 * Application container providing shared preferences, Room persistence,
 * cookie-synced networking, Coil cover loader, and reader caches.
 */
class ToonGodMobileApp : Application(), ImageLoaderFactory {

    lateinit var prefs: AppPrefs
        private set
    lateinit var database: AppDatabase
        private set
    lateinit var networkClient: NetworkClient
        private set
    lateinit var repository: ToonGodRepository
        private set
    lateinit var stripDownloader: ImageStripDownloader
        private set
    lateinit var tileCache: TileBitmapCache
        private set

    override fun onCreate() {
        super.onCreate()
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        prefs = AppPrefs(this)
        database = AppDatabase.getInstance(this)
        networkClient = NetworkClient(this, prefs)
        repository = ToonGodRepository(prefs, networkClient, database.appDao())
        stripDownloader = ImageStripDownloader(this, networkClient)
        tileCache = TileBitmapCache()
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient { networkClient.okHttpClient }
            .crossfade(150)
            .build()
    }
}
