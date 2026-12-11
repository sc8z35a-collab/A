package com.nb3.studio

import android.app.Application
import android.content.Context
import com.nb3.studio.storage.StudioRepository

class NB3Application : Application() {
    lateinit var repository: StudioRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = StudioRepository(this)
    }

    companion object {
        fun from(context: Context): NB3Application = context.applicationContext as NB3Application
    }
}
