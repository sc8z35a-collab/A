package com.nb3.studio

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import com.nb3.studio.storage.StudioRepository
import com.nb3.studio.ui.components.ThumbnailMemoryCache

class NB3Application : Application() {
    lateinit var repository: StudioRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = StudioRepository(this)
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> ThumbnailMemoryCache.evictAll()
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> ThumbnailMemoryCache.trimToHalf()
        }
    }

    companion object {
        fun from(context: Context): NB3Application = context.applicationContext as NB3Application
    }
}
