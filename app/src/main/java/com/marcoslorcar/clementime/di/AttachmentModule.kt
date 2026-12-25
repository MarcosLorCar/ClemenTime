package com.marcoslorcar.clementime.di

import android.content.Context
import com.marcoslorcar.clementime.utils.AttachmentInspector
import com.marcoslorcar.clementime.utils.DefaultAttachmentInspector
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AttachmentModule {

    @Provides
    @Singleton
    fun provideAttachmentInspector(
        @ApplicationContext context: Context
    ): AttachmentInspector = DefaultAttachmentInspector(context = context)
}
