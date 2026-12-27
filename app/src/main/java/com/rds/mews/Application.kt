package com.rds.mews

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.rds.mews.core.MewsImageLoaderFactory
import com.rds.mews.core.config.AppLifecycleTracker
import com.rds.mews.core.config.RemoteConfigManager
import com.rds.mews.repositories.KeywordStatsRepository
import com.rds.mews.repositories.MewsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MewsApplication: Application(), ImageLoaderFactory {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(AppLifecycleTracker)
        RemoteConfigManager.init(this)
        MewsRepository.initialize(this, applicationScope)
        KeywordStatsRepository.initialize(this, applicationScope)
        applicationScope.launch(Dispatchers.IO) {
            RemoteConfigManager.refresh(force = false)
        }
    }

    override fun newImageLoader(): ImageLoader {
        return MewsImageLoaderFactory(this).newImageLoader()
    }
}
