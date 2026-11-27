package com.drdisagree.teledrive.desktop.di

import androidx.lifecycle.SavedStateHandle
import com.drdisagree.teledrive.core.files.LocalFileAccess
import com.drdisagree.teledrive.core.files.PlainLocalFileAccess
import com.drdisagree.teledrive.core.media.MediaAlbumSource
import com.drdisagree.teledrive.core.media.NoMediaAlbums
import org.junit.Assert.assertSame
import org.junit.Test
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.dsl.koinApplication
import org.koin.test.verify.verify

class DesktopModulesTest {

    @OptIn(KoinExperimentalAPI::class)
    @Test
    fun everyConstructorDependencyResolves() {
        desktopModule.verify(extraTypes = listOf(SavedStateHandle::class))
    }

    /**
     * These two are consumed by modules defined elsewhere (the transfer engine), so `verify` on this
     * module alone never noticed them missing and the app closed on start with
     * `NoDefinitionFoundException`.
     */
    @Test
    fun transferEngineTypesAreProvided() {
        val koin = koinApplication { modules(desktopModule) }.koin
        assertSame(PlainLocalFileAccess, koin.get<LocalFileAccess>())
        assertSame(NoMediaAlbums, koin.get<MediaAlbumSource>())
    }
}
